package com.example.lorameshapp.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import com.example.lorameshapp.data.LastCard
import com.example.lorameshapp.data.UserPrefs
import com.example.lorameshapp.data.db.CardEntity
import com.example.lorameshapp.data.db.ContactEntity
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.db.MessageStatus
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

sealed class SendEvent {
    data class Sent(val msgIdHex: String, val targetCardId: String, val targetId: String) : SendEvent()
    data class Stored(val msgIdHex: String, val targetId: String, val hops: Int) : SendEvent()
    data class Ack(val msgIdHex: String, val fromId: String, val hopCount: Int, val name: String) : SendEvent()
    data class Timeout(val msgIdHex: String) : SendEvent()
    data class Error(val message: String) : SendEvent()
    data class ConnectionError(val message: String) : SendEvent()
}

// Uygulamada TEK bir bağlantı yöneticisi var: hem arayüz (ViewModel) hem arka plan
// servisi (MeshBleService) aynı nesneyi kullanır. Böylece servis bağlıyken arayüz de
// aynı bağlantı durumunu görür.
class BleConnectionManager private constructor(
    private val context: Context,
    private val repository: MeshRepository
) {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // Write (Telefon -> Kart)
        val TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // Notify (Kart -> Telefon)
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val MAX_TEXT_LEN = 47          // kartın kabul ettiği en uzun metin (ASCII)
        private const val MAX_LOG_LINES = 500
        private const val HANDSHAKE_TIMEOUT_MS = 15_000L   // bağlandıktan sonra ID gelmezse vazgeç

        @Volatile
        private var INSTANCE: BleConnectionManager? = null

        fun get(context: Context): BleConnectionManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BleConnectionManager(
                    context.applicationContext,
                    MeshRepository.get(context)
                ).also { INSTANCE = it }
            }
        }

        // Türkçe harfleri sadeleştirir, ASCII dışını atar. maxLen = Int.MAX_VALUE ile
        // kesmeden çağırılırsa arayüz gerçek uzunluğu görebilir.
        // Konumu karta yazılacak biçime çevirir: "41.015137" ya da bilinmiyorsa "-"
        fun locToken(v: Double?): String = v?.let { String.format(Locale.US, "%.6f", it) } ?: "-"

        fun parseLocToken(t: String?): Double? = if (t == null || t == "-") null else t.toDoubleOrNull()

        fun normalizeText(input: String, maxLen: Int = MAX_TEXT_LEN): String {
            val replaced = input
                .replace('ç', 'c').replace('Ç', 'C')
                .replace('ğ', 'g').replace('Ğ', 'G')
                .replace('ı', 'i').replace('İ', 'I')
                .replace('ö', 'o').replace('Ö', 'O')
                .replace('ş', 's').replace('Ş', 'S')
                .replace('ü', 'u').replace('Ü', 'U')
                .replace('\r', ' ').replace('\n', ' ')
            val filtered = replaced.filter { it.code in 32..126 }
            return filtered.trim().take(maxLen).trim()
        }
    }

    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var bluetoothGatt: BluetoothGatt? = null
    private var rxCharacteristic: BluetoothGattCharacteristic? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lineChannel = Channel<String>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (line in lineChannel) {
                try {
                    parseLine(line)
                } catch (e: Exception) {
                    addLog("parseLine hata: ${e.message}")
                }
            }
        }
    }

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _logLines = MutableStateFlow<List<String>>(emptyList())
    val logLines: StateFlow<List<String>> = _logLines.asStateFlow()

    private val _sendEvents = MutableSharedFlow<SendEvent>()
    val sendEvents: SharedFlow<SendEvent> = _sendEvents.asSharedFlow()

    // Kart her komuta (HELLO ya da SEND) sırayla TAM BİR cevap verir:
    //   HELLO -> ID ya da ERR,   SEND -> SENT ya da ERR
    // Bu yüzden yazılan her komutu sıraya koyuyoruz; ID/SENT/ERR gelince en baştakiyle
    // eşleşir. Eskiden sadece SEND'ler sıradaydı ve HELLO'ya gelen bir ERR, bekleyen
    // bir mesajı yanlışlıkla FAILED yapıyordu.
    private sealed class Pending {
        object Hello : Pending()
        data class Send(val localId: Long) : Pending()
        class Other(val cmd: String) : Pending()      // SETLOC / SETRANGE / PREV -> OK ya da ERR
    }
    private val pendingResponses = ConcurrentLinkedQueue<Pending>()

    // GATT yazma işlemleri için sıralı yazma kuyruğu
    private data class WriteTask(
        val payload: ByteArray,
        val pending: Pending,
        var retries: Int = 0
    )
    private val gattWriteQueue = ArrayDeque<WriteTask>()
    private var currentWriteTask: WriteTask? = null
    @Volatile private var isWritingGatt = false

    private val receiveBuffer = StringBuilder()
    @Volatile private var connectedCardId: String? = null
    private var handshakeJob: Job? = null

    var isUserDisconnected = false
        private set

    var isConnectionError = false
        private set

    var lastConnectedAddress: String? = null
        private set

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt != bluetoothGatt) {
                // Önceki bir bağlantının geç gelen olayı: yenisini bozmasın
                gatt.close()
                return
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                addLog("BLE Bağlantı hatası status: $status")
                connectedCardId = null
                closeGatt()
                _connectionState.value = ConnectionState.Disconnected
                scope.launch {
                    repository.markSendingAsFailed()
                }
                return
            }

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _connectionState.value = ConnectionState.Connecting
                addLog("BLE Bağlandı. MTU (247) isteniyor...")
                gatt.requestMtu(247)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedCardId = null
                addLog("BLE Bağlantısı koptu.")
                closeGatt()
                _connectionState.value = ConnectionState.Disconnected
                scope.launch {
                    repository.markSendingAsFailed()
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            addLog("MTU ayarlandı: $mtu. Servisler taranıyor...")
            gatt.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                addLog("Servis taraması başarısız: $status")
                failHandshake(permanent = false)
                return
            }

            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                // Bu cihaz bizim kartımız değil: tekrar tekrar denemenin anlamı yok
                addLog("NUS Servisi bulunamadı!")
                failHandshake(permanent = true)
                return
            }

            rxCharacteristic = service.getCharacteristic(RX_CHAR_UUID)
            val txChar = service.getCharacteristic(TX_CHAR_UUID)

            val descriptor = txChar?.getDescriptor(CCCD_UUID)
            if (rxCharacteristic == null || txChar == null || descriptor == null) {
                addLog("NUS karakteristikleri eksik!")
                failHandshake(permanent = true)
                return
            }
            gatt.setCharacteristicNotification(txChar, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid != CCCD_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                addLog("TX Bildirimi açıldı. HELLO gönderiliyor...")
                sendHello()
            } else {
                addLog("Bildirim açılamadı: $status")
                failHandshake(permanent = false)
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val task = currentWriteTask
            currentWriteTask = null

            if (status != BluetoothGatt.GATT_SUCCESS) {
                addLog("GATT write error status: $status")
                if (task != null) writeFailed(task, "GATT write failed status $status")
            }
            isWritingGatt = false
            processNextGattWrite()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == TX_CHAR_UUID) {
                handleIncomingBytes(value)
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == TX_CHAR_UUID) {
                handleIncomingBytes(characteristic.value ?: return)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        val device = bluetoothAdapter?.getRemoteDevice(address) ?: return
        isUserDisconnected = false
        isConnectionError = false
        lastConnectedAddress = address
        scope.launch {
            repository.userPrefs.saveLastAddress(address)
            repository.userPrefs.saveUserDisconnected(false)
        }
        disconnectGattOnly()
        _connectionState.value = ConnectionState.Connecting
        addLog("Cihaza bağlanılıyor ($address)...")

        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)

        // Bağlantı/servis/HELLO adımlarından biri sessizce takılırsa "Bağlanıyor"da kalmayalım
        handshakeJob?.cancel()
        handshakeJob = scope.launch {
            delay(HANDSHAKE_TIMEOUT_MS)
            if (_connectionState.value !is ConnectionState.Connected) {
                addLog("Bağlantı zaman aşımı: kart cevap vermedi")
                failHandshake(permanent = false)
            }
        }
    }

    // Kurulum yarıda kaldı. permanent = true ise (yanlış cihaz, kart reddetti)
    // servis otomatik yeniden denemez.
    private fun failHandshake(permanent: Boolean) {
        if (permanent) isConnectionError = true
        handshakeJob?.cancel()
        connectedCardId = null
        disconnectGattOnly()
        _connectionState.value = ConnectionState.Disconnected
    }

    fun disconnect() {
        handshakeJob?.cancel()
        connectedCardId = null
        isUserDisconnected = true
        isConnectionError = false
        scope.launch {
            repository.userPrefs.saveUserDisconnected(true)
        }
        disconnectGattOnly()
        _connectionState.value = ConnectionState.Disconnected
        scope.launch {
            repository.markSendingAsFailed()
        }
    }

    @SuppressLint("MissingPermission")
    private fun disconnectGattOnly() {
        bluetoothGatt?.disconnect()
        closeGatt()
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        bluetoothGatt?.close()
        bluetoothGatt = null
        rxCharacteristic = null
        pendingResponses.clear()
        synchronized(gattWriteQueue) {
            gattWriteQueue.clear()
        }
        currentWriteTask = null
        isWritingGatt = false
    }

    fun sendHello() {
        scope.launch {
            val userData = repository.userDataFlow.firstOrNull()
            val userId = userData?.userId ?: "00000000"
            val nickname = UserPrefs.sanitizeNickname(userData?.nickname ?: "Anonim")
            writeLine("HELLO $userId $nickname", Pending.Hello)
        }
    }

    fun sendMessage(peerCardId: String, peerUserId: String, rawText: String) {
        val cleanText = normalizeText(rawText)
        if (cleanText.isEmpty()) return

        scope.launch {
            val connected = _connectionState.value is ConnectionState.Connected
            val localId = repository.insertMessage(
                MessageEntity(
                    peerUserId = peerUserId.uppercase(),
                    peerCardId = peerCardId.uppercase(),
                    fromMe = true,
                    text = cleanText,
                    status = if (connected) MessageStatus.SENDING else MessageStatus.FAILED,
                    isRead = true
                )
            )
            if (!connected) {
                _sendEvents.emit(SendEvent.Error("Bağlı değil"))
                return@launch
            }
            writeSend(localId, peerCardId, peerUserId, cleanText)
        }
    }

    // Başarısız mesajı yeniden dener: yeni mesaj eklemez, aynı satırı SENDING yapar.
    fun resendMessage(msg: MessageEntity) {
        if (!msg.fromMe) return
        if (_connectionState.value !is ConnectionState.Connected) {
            scope.launch { _sendEvents.emit(SendEvent.Error("Bağlı değil")) }
            return
        }
        scope.launch {
            repository.updateMessageStatus(msg.localId, MessageStatus.SENDING)
            // Kişi bu arada başka karta geçmiş olabilir (ACK ile öğrendik): güncel kartı kullan
            val current = repository.getContact(msg.peerUserId)?.cardId?.takeIf { it.isNotBlank() }
            writeSend(msg.localId, current ?: msg.peerCardId, msg.peerUserId, msg.text)
        }
    }

    // SEND satırına alıcının kartının konumu da eklenir: kart paketi bu "pusulayla" yönlendirir.
    // Konum bilinmiyorsa "-" gider ve kart taşkınla yollar.
    private suspend fun writeSend(localId: Long, peerCardId: String, peerUserId: String, text: String) {
        val card = peerCardId.uppercase()
        val contact = repository.getContact(peerUserId.uppercase())
        val loc = contact?.takeIf { it.cardId == card }
        val lat = loc?.cardLat ?: repository.getCardById(card)?.lat
        val lon = loc?.cardLon ?: repository.getCardById(card)?.lon
        writeLine(
            "SEND $card ${peerUserId.uppercase()} ${locToken(lat)} ${locToken(lon)} $text",
            Pending.Send(localId)
        )
    }

    // Bağlı kartın konumunu yazar (null = sil). Kart cevabı "OK SETLOC" ile gelir.
    fun setCardLocation(lat: Double?, lon: Double?) {
        if (_connectionState.value !is ConnectionState.Connected) return
        val line = if (lat == null || lon == null) "SETLOC -" else "SETLOC ${locToken(lat)} ${locToken(lon)}"
        writeLine(line, Pending.Other("SETLOC"))
    }

    // Sanal menzil (metre, 0 = kapalı): masa testinde çok atlamalı ağ kurmak için
    fun setVirtualRange(meters: Int) {
        if (_connectionState.value !is ConnectionState.Connected) return
        writeLine("SETRANGE ${meters.coerceIn(0, 1_000_000)}", Pending.Other("SETRANGE"))
    }

    private fun writeLine(line: String, pending: Pending) {
        val payload = "$line\n".toByteArray(Charsets.UTF_8)
        synchronized(gattWriteQueue) {
            // Cevap sırası yazma sırasıyla aynı olsun diye ikisi birlikte eklenir
            pendingResponses.add(pending)
            gattWriteQueue.add(WriteTask(payload, pending))
        }
        processNextGattWrite()
    }

    // Komut karta hiç ulaşmadı: cevabını bekleme
    private fun writeFailed(task: WriteTask, reason: String) {
        pendingResponses.remove(task.pending)
        val p = task.pending
        if (p is Pending.Send) {
            scope.launch {
                repository.updateMessageStatus(p.localId, MessageStatus.FAILED)
                _sendEvents.emit(SendEvent.Error(reason))
            }
        }
    }

    // Gelen ID/SENT/ERR için bekleyen komutu sıradan çıkarır
    private inline fun <reified T : Pending> popPending(): T? {
        val head = pendingResponses.peek()
        if (head is T && pendingResponses.remove(head)) return head
        // Sıra bozulduysa (beklenmedik satır) ilk uygun olanı al
        val match = pendingResponses.firstOrNull { it is T } as T? ?: return null
        pendingResponses.remove(match)
        return match
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    private fun processNextGattWrite() {
        if (isWritingGatt) return
        val gatt = bluetoothGatt
        val rx = rxCharacteristic
        if (gatt == null || rx == null) {
            isWritingGatt = false
            return
        }

        val task = synchronized(gattWriteQueue) {
            gattWriteQueue.poll()
        } ?: run {
            isWritingGatt = false
            currentWriteTask = null
            return
        }

        currentWriteTask = task
        isWritingGatt = true
        val success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(rx, task.payload, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            rx.value = task.payload
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(rx)
        }

        if (!success) {
            isWritingGatt = false
            currentWriteTask = null
            if (task.retries < 3) {
                task.retries++
                synchronized(gattWriteQueue) {
                    gattWriteQueue.addFirst(task)
                }
                scope.launch {
                    delay(100)
                    processNextGattWrite()
                }
            } else {
                writeFailed(task, "GATT write failed")
                processNextGattWrite()
            }
        }
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val str = String(bytes, Charsets.UTF_8)
        receiveBuffer.append(str)

        var newlineIndex = receiveBuffer.indexOf('\n')
        while (newlineIndex != -1) {
            val line = receiveBuffer.substring(0, newlineIndex).trim()
            receiveBuffer.delete(0, newlineIndex + 1)
            if (line.isNotEmpty()) {
                lineChannel.trySend(line)
            }
            newlineIndex = receiveBuffer.indexOf('\n')
        }
    }

    private suspend fun parseLine(line: String) {
        addLog("Kart -> Telefon: $line")

        val parts = line.split(Regex("\\s+"))
        if (parts.isEmpty()) return

        when (parts[0]) {
            // ID <KART_12HEX> <KISI_8HEX> <ENLEM> <BOYLAM> <MENZIL>
            "ID" -> {
                popPending<Pending.Hello>()
                if (parts.size >= 2) {
                    val cardId = parts[1].uppercase()
                    val lat = parseLocToken(parts.getOrNull(3))
                    val lon = parseLocToken(parts.getOrNull(4))
                    val range = parts.getOrNull(5)?.toIntOrNull() ?: 0
                    val firstHello = connectedCardId == null
                    connectedCardId = cardId
                    handshakeJob?.cancel()
                    _connectionState.value = ConnectionState.Connected(cardId, lat, lon, range)
                    addLog("Kart bağlantısı doğrulandı: ESP-${cardId.takeLast(4)} ($cardId)")
                    repository.setCardLocation(cardId, lat, lon)

                    // Başka bir karttan geldiysek eski kart(lar)a "artık buradayım" dedir:
                    // eski kart bekleyen mesajlarımı ve sonraki mesajları buraya yönlendirsin.
                    // Haber verilecek kartlar listede tutulur; kart "MOVED" ile onaylayınca silinir.
                    // Böylece bildirim kaybolsa da (ya da araya üçüncü bir kart girse de)
                    // bir sonraki bağlantıda yeniden denenir: A -> B -> C zincirinde A da B de öğrenir.
                    if (firstHello) {
                        val prefs = repository.userPrefs
                        val prev = prefs.lastCardFlow.firstOrNull()
                        val owed = prefs.owedCardsFlow.firstOrNull().orEmpty().toMutableList()
                        if (prev != null && prev.cardId != cardId && owed.none { it.cardId == prev.cardId }) {
                            owed.add(0, prev)
                        }
                        // Bu karta geri döndüysem ona haber gerekmez (HELLO yönlendirmeyi zaten kaldırır)
                        owed.removeAll { it.cardId == cardId }
                        prefs.saveOwedCards(owed)
                        prefs.saveLastCard(LastCard(cardId, lat, lon))
                        for (c in owed.take(UserPrefs.OWED_MAX)) {
                            addLog("Önceki kart ESP-${c.cardId.takeLast(4)}: taşınma bildiriliyor")
                            writeLine(
                                "PREV ${c.cardId} ${locToken(c.lat)} ${locToken(c.lon)}",
                                Pending.Other("PREV")
                            )
                        }
                    }
                }
            }

            // OK <KOMUT> ...  (SETLOC / SETRANGE / PREV kabul edildi)
            "OK" -> {
                popPending<Pending.Other>()
                val state = _connectionState.value as? ConnectionState.Connected
                when (parts.getOrNull(1)) {
                    "SETLOC" -> {
                        val lat = parseLocToken(parts.getOrNull(2))
                        val lon = parseLocToken(parts.getOrNull(3))
                        if (state != null) {
                            _connectionState.value = state.copy(lat = lat, lon = lon)
                            repository.setCardLocation(state.meshId, lat, lon)
                            repository.userPrefs.saveLastCard(LastCard(state.meshId, lat, lon))
                        }
                        addLog("Kart konumu kaydedildi: ${locToken(lat)}, ${locToken(lon)}")
                    }
                    "SETRANGE" -> {
                        val range = parts.getOrNull(2)?.toIntOrNull() ?: 0
                        if (state != null) _connectionState.value = state.copy(rangeM = range)
                        addLog("Sanal menzil: $range m")
                    }
                    "PREV" -> {
                        // Sadece "yola çıktı": asıl sonuç MOVED / MOVEFAIL ile gelir
                        addLog("Eski karta taşınma bildirimi yola çıktı (ESP-${parts.getOrNull(2)?.takeLast(4)})")
                    }
                }
            }

            // MOVED <KART_12HEX>: eski kart taşındığımı kaydetti, artık ona haber gerekmez
            "MOVED" -> {
                val card = parts.getOrNull(1)?.uppercase() ?: return
                val prefs = repository.userPrefs
                val owed = prefs.owedCardsFlow.firstOrNull().orEmpty().filterNot { it.cardId == card }
                prefs.saveOwedCards(owed)
                addLog("Eski kart ESP-${card.takeLast(4)} taşınmayı onayladı")
            }

            // MOVEFAIL <KART_12HEX>: eski karttan cevap gelmedi; listede kalır, sonra yeniden denenir
            "MOVEFAIL" -> {
                val card = parts.getOrNull(1)?.uppercase() ?: return
                addLog("Eski kart ESP-${card.takeLast(4)} cevap vermedi: sonraki bağlantıda yeniden denenecek")
            }

            // SENT <MSGID_4HEX> <KART_12HEX> <KISI_8HEX>
            "SENT" -> {
                if (parts.size >= 4) {
                    val msgIdHex = parts[1]
                    val cardId = parts[2].uppercase()
                    val targetUserId = parts[3].uppercase()
                    val msgId = msgIdHex.toIntOrNull(16) ?: 0

                    val pending = popPending<Pending.Send>()
                    if (pending != null) {
                        repository.updateMessageSent(pending.localId, msgId)
                        _sendEvents.emit(SendEvent.Sent(msgIdHex, cardId, targetUserId))
                    }
                }
            }

            // STORED <MSGID_4HEX> <KISI_8HEX> <ATLAMA> <KART_12HEX> <ENLEM> <BOYLAM>
            "STORED" -> {
                if (parts.size >= 4) {
                    val msgIdHex = parts[1]
                    val targetUserId = parts[2].uppercase()
                    val hops = parts[3].toIntOrNull() ?: 0
                    val msgId = msgIdHex.toIntOrNull(16) ?: 0

                    val latestMsg = repository.getLatestMessageByMsgIdAndUser(msgId, targetUserId)
                    if (latestMsg != null && latestMsg.status != MessageStatus.DELIVERED) {
                        repository.updateMessageStatusAndHops(latestMsg.localId, MessageStatus.STORED, hops)
                    }
                    // Mesajı saklayan kart = kişinin şu anki kartı (taşındıysa yeni kart)
                    updateContactCard(targetUserId, parts.getOrNull(4), parts.getOrNull(5), parts.getOrNull(6), hops, null)
                    _sendEvents.emit(SendEvent.Stored(msgIdHex, targetUserId, hops))
                }
            }

            // ACK <MSGID_4HEX> <KISI_8HEX> <ATLAMA> <KART_12HEX> <ENLEM> <BOYLAM> <ad> (split limit = 8)
            "ACK" -> {
                val ackParts = line.split(" ", limit = 8)
                if (ackParts.size >= 4) {
                    val msgIdHex = ackParts[1]
                    val fromUserId = ackParts[2].uppercase()
                    val hops = ackParts[3].toIntOrNull() ?: 0
                    val msgId = msgIdHex.toIntOrNull(16) ?: 0
                    val name = ackParts.getOrNull(7)?.trim().orEmpty()

                    val latestMsg = repository.getLatestMessageByMsgIdAndUser(msgId, fromUserId)
                    if (latestMsg != null && latestMsg.status != MessageStatus.DELIVERED) {
                        repository.updateMessageStatusAndHops(latestMsg.localId, MessageStatus.DELIVERED, hops)
                    }

                    // Teslim eden kart = kişinin GÜNCEL kartı. Kişi taşınmışsa burada öğreniriz
                    // ve sonraki mesajlar eski karta uğramadan doğrudan yeni karta gider.
                    updateContactCard(
                        fromUserId, ackParts.getOrNull(4), ackParts.getOrNull(5), ackParts.getOrNull(6),
                        hops, name.ifBlank { null }, fallbackCard = latestMsg?.peerCardId
                    )

                    _sendEvents.emit(SendEvent.Ack(msgIdHex, fromUserId, hops, name.ifBlank { shortName(fromUserId) }))
                }
            }

            // TIMEOUT <MSGID_4HEX>
            "TIMEOUT" -> {
                if (parts.size >= 2) {
                    val msgIdHex = parts[1]
                    val msgId = msgIdHex.toIntOrNull(16) ?: 0

                    val latestSent = repository.getLatestSentMessageByMsgId(msgId)
                    if (latestSent != null) {
                        repository.updateMessageStatusOnly(latestSent.localId, MessageStatus.FAILED)
                    }
                    _sendEvents.emit(SendEvent.Timeout(msgIdHex))
                }
            }

            // MSG <MSGID_4HEX> <KIMDEN_8HEX> <KART_12HEX> <ATLAMA> <SON_AKTARAN|-> <ENLEM> <BOYLAM> <ad>|<metin>
            "MSG" -> {
                val msgParts = line.split(" ", limit = 9)
                if (msgParts.size >= 9) {
                    val msgIdHex = msgParts[1]
                    val senderUserId = msgParts[2].uppercase()
                    val cardId = msgParts[3].uppercase()
                    val hops = msgParts[4].toIntOrNull() ?: 0
                    val relayStr = msgParts[5]
                    val relayCardId = if (relayStr == "-") null else relayStr.uppercase()
                    val senderLat = parseLocToken(msgParts[6])
                    val senderLon = parseLocToken(msgParts[7])

                    val rest = msgParts[8]
                    val splitIdx = rest.indexOf('|')
                    val senderName = if (splitIdx != -1) rest.substring(0, splitIdx).trim() else shortName(senderUserId)
                    val text = if (splitIdx != -1) rest.substring(splitIdx + 1).trim() else rest

                    val msgId = msgIdHex.toIntOrNull(16) ?: 0
                    val since = System.currentTimeMillis() - 10 * 60 * 1000
                    val recentCount = repository.countRecentIncoming(senderUserId, msgId, since)
                    if (recentCount > 0) {
                        return
                    }

                    // Gönderenin kartı ve konumu her mesajla gelir: rehber kendiliğinden güncel kalır
                    repository.saveCard(
                        CardEntity(
                            cardId = cardId,
                            shortName = "ESP-${cardId.takeLast(4)}",
                            lastSeen = System.currentTimeMillis(),
                            lat = senderLat,
                            lon = senderLon
                        )
                    )

                    val existingContact = repository.getContact(senderUserId)
                    repository.saveContact(
                        ContactEntity(
                            userId = senderUserId,
                            name = if (senderName.isNotBlank() && senderName != senderUserId) senderName else (existingContact?.name ?: shortName(senderUserId)),
                            cardId = cardId,
                            lastHops = hops,
                            lastSeen = System.currentTimeMillis(),
                            cardLat = senderLat,
                            cardLon = senderLon
                        )
                    )

                    val chatVisible = repository.appInForeground.value && repository.activeChatPeer.value == senderUserId

                    repository.insertMessage(
                        MessageEntity(
                            msgId = msgId,
                            peerUserId = senderUserId,
                            peerCardId = cardId,
                            fromMe = false,
                            text = text,
                            status = MessageStatus.DELIVERED,
                            hops = hops,
                            relayCardId = relayCardId,
                            isRead = chatVisible
                        )
                    )

                    // Sistem Bildirimi Göster (if not active chat)
                    if (!chatVisible) {
                        NotificationHelper.showIncomingMessageNotification(
                            context = context,
                            peerUserId = senderUserId,
                            senderName = if (senderName.isNotBlank()) senderName else shortName(senderUserId),
                            text = text
                        )
                    }
                }
            }

            // ERR <açıklama>
            "ERR" -> {
                val errText = parts.drop(1).joinToString(" ")
                addLog("ERR alındı: $errText")

                when (val pending = pendingResponses.poll()) {
                    is Pending.Hello -> {
                        if (connectedCardId == null) {
                            // İlk HELLO reddedildi: bağlantı kurulamaz
                            addLog("HELLO hatası: $errText")
                            _sendEvents.emit(SendEvent.ConnectionError(errText))
                            failHandshake(permanent = true)
                        } else {
                            // Bağlıyken (ör. ad değişince) gönderilen HELLO reddedildi:
                            // eski kimlikle bağlı kalırız, mesajlara dokunma
                            addLog("HELLO (ad güncelleme) reddedildi: $errText")
                        }
                    }
                    is Pending.Send -> {
                        repository.updateMessageStatus(pending.localId, MessageStatus.FAILED)
                        _sendEvents.emit(SendEvent.Error(errText))
                    }
                    is Pending.Other -> {
                        addLog("${pending.cmd} reddedildi: $errText")
                        _sendEvents.emit(SendEvent.Error("${pending.cmd}: $errText"))
                    }
                    null -> addLog("Beklenmeyen ERR (bekleyen komut yok)")
                }
            }
        }
    }

    // ACK/STORED'dan gelen "kişi şu kartta" bilgisini rehbere yazar
    private suspend fun updateContactCard(
        userId: String, cardTok: String?, latTok: String?, lonTok: String?,
        hops: Int, name: String?, fallbackCard: String? = null
    ) {
        val existing = repository.getContact(userId)
        val reported = cardTok?.uppercase()?.takeIf { it.length == 12 }
        val cardId = reported ?: existing?.cardId ?: fallbackCard ?: connectedCardId ?: ""
        if (reported != null && existing != null && existing.cardId.isNotBlank() && existing.cardId != reported) {
            addLog("${existing.name} taşınmış: ESP-${existing.cardId.takeLast(4)} -> ESP-${reported.takeLast(4)}")
        }
        repository.saveContact(
            ContactEntity(
                userId = userId,
                name = name ?: existing?.name ?: shortName(userId),
                cardId = cardId,
                lastHops = hops,
                lastSeen = System.currentTimeMillis(),
                cardLat = if (reported != null) parseLocToken(latTok) else existing?.cardLat,
                cardLon = if (reported != null) parseLocToken(lonTok) else existing?.cardLon
            )
        )
    }

    private fun addLog(text: String) {
        _logLines.update { lines -> (lines + text).takeLast(MAX_LOG_LINES) }
    }
}
