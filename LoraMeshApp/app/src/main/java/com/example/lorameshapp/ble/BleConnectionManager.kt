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
import com.example.lorameshapp.data.db.IntroEntity
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.db.MessageStatus
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.util.AdminCrypto
import com.example.lorameshapp.util.DirHit
import com.example.lorameshapp.util.Directory
import com.example.lorameshapp.util.NotificationHelper
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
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

        private val SECRET_COMMANDS = setOf("CLAIM", "ADMIN", "SETPASS")
        const val MAX_TEXT_LEN = 47          // kartın kabul ettiği en uzun metin (ASCII)
        private const val MAX_LOG_LINES = 500
        private const val HANDSHAKE_TIMEOUT_MS = 15_000L   // bağlandıktan sonra ID gelmezse vazgeç
        private const val REPLY_TIMEOUT_MS = 10_000L       // kurulum/rehber komutunun cevabı
        private const val DIR_REFRESH_MS = 6L * 24 * 3600 * 1000   // rehber kaydı 7 gün geçerli: 6 günde tazele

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

    // Bu bağlantıda yönetici girişi yapıldı mı (kart bağlantı kopunca unutur, biz de unuturuz)
    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    // Rehber arama sonuçları: (aranan ad, kişiler). İki rehber noktasından iki cevap gelebilir.
    private val _dirResults = MutableSharedFlow<Pair<String, List<DirHit>>>(extraBufferCapacity = 8)
    val dirResults: SharedFlow<Pair<String, List<DirHit>>> = _dirResults.asSharedFlow()

    // Kart her komuta (HELLO ya da SEND) sırayla TAM BİR cevap verir:
    //   HELLO -> ID ya da ERR,   SEND -> SENT ya da ERR
    // Bu yüzden yazılan her komutu sıraya koyuyoruz; ID/SENT/ERR gelince en baştakiyle
    // eşleşir. Eskiden sadece SEND'ler sıradaydı ve HELLO'ya gelen bir ERR, bekleyen
    // bir mesajı yanlışlıkla FAILED yapıyordu.
    private sealed class Pending {
        object Hello : Pending()
        data class Send(val localId: Long) : Pending()
        // SETLOC / SETRANGE / PREV / CHAL / CLAIM / ADMIN / DIR... -> OK (ya da CHAL) veya ERR.
        // reply verilirse cevap satırı oraya yazılır (bekleyen kod sonucu görür).
        class Other(val cmd: String, val reply: CompletableDeferred<String>? = null) : Pending()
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
        _isAdmin.value = false
        for (p in pendingResponses) {
            if (p is Pending.Other) p.reply?.complete("ERR baglanti koptu")
        }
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

    // Bağlı kartın konumunu yazar (null = sil). Yönetici girişi gerekir. null = başarılı
    suspend fun setCardLocation(lat: Double?, lon: Double?): String? {
        val line = if (lat == null || lon == null) "SETLOC -" else "SETLOC ${locToken(lat)} ${locToken(lon)}"
        val r = request(line, "SETLOC")
        return if (r.startsWith("OK SETLOC")) null else errorText(r)
    }

    // Sanal menzil (metre, 0 = kapalı): masa testinde çok atlamalı ağ kurmak için. Yönetici girişi gerekir.
    suspend fun setVirtualRange(meters: Int): String? {
        val r = request("SETRANGE ${meters.coerceIn(0, 1_000_000)}", "SETRANGE")
        return if (r.startsWith("OK SETRANGE")) null else errorText(r)
    }

    // Komutu yazar ve cevabını bekler (OK..., CHAL... ya da ERR...). Cevap gelmezse ERR döner.
    // DİKKAT: parseLine içinden çağırma (cevabı okuyan döngüyü kilitler): scope.launch içinde çağır.
    private suspend fun request(line: String, cmd: String): String {
        if (_connectionState.value !is ConnectionState.Connected) return "ERR bagli degil"
        val reply = CompletableDeferred<String>()
        val pending = Pending.Other(cmd, reply)
        writeLine(line, pending)
        val r = withTimeoutOrNull(REPLY_TIMEOUT_MS) { reply.await() }
        if (r == null) {
            pendingResponses.remove(pending)
            return "ERR kart cevap vermedi"
        }
        return r
    }

    // Kartın ERR satırını kullanıcıya gösterilecek cümleye çevirir
    private fun errorText(line: String): String {
        val e = line.removePrefix("ERR").trim()
        return when {
            e.startsWith("kilitli") -> {
                val sec = e.split(" ").getOrNull(1)?.toIntOrNull()
                "Çok fazla yanlış deneme. " + (if (sec != null) "${(sec + 59) / 60} dk sonra" else "Biraz sonra") + " tekrar deneyin."
            }
            e.startsWith("kurulum kodu") -> "Kurulum kodu yanlış (kartın ekranındaki 6 haneli kod)."
            e.startsWith("sifre") -> "Şifre yanlış."
            e.startsWith("kart zaten kurulu") -> "Bu kart zaten kurulmuş. Yönetici şifresiyle giriş yapın."
            e.startsWith("once kart kurulumu") -> "Kart henüz kurulmamış."
            e.startsWith("yetki yok") -> "Yönetici girişi gerekli."
            e.startsWith("bagli degil") -> "Karta bağlı değilsiniz."
            e.startsWith("kart cevap vermedi") -> "Kart cevap vermedi. Tekrar deneyin."
            e.startsWith("baglanti koptu") -> "Bağlantı koptu."
            e.startsWith("cok sik arama") -> "Çok sık arama yapıldı. Birkaç saniye bekleyin."
            e.startsWith("kart mesgul") -> "Kart şu an meşgul. Biraz sonra tekrar deneyin."
            line.startsWith("CHAL") || line.startsWith("OK") -> "Beklenmeyen cevap: $line"
            else -> "Kart reddetti: $e"
        }
    }

    // Kartın tuzunu ve tek kullanımlık sayısını alır: (tuz, sayı) ya da hata
    private suspend fun challenge(): Result<Pair<String, String>> {
        val r = request("CHAL", "CHAL")
        val p = r.split(" ")
        if (p[0] != "CHAL" || p.size < 4) return Result.failure(Exception(errorText(r)))
        return Result.success(p[1] to p[2])
    }

    // Kartı ilk kez kur: kartın ekranındaki kod + yeni yönetici şifresi. null = başarılı
    suspend fun claimCard(setupCode: String, password: String): String? {
        val (salt, _) = challenge().getOrElse { return it.message }
        val hash = AdminCrypto.toHex(AdminCrypto.passwordHash(salt, password))
        val r = request("CLAIM $setupCode $hash", "CLAIM")
        if (!r.startsWith("OK CLAIM")) return errorText(r)
        _isAdmin.value = true
        (_connectionState.value as? ConnectionState.Connected)?.let { _connectionState.value = it.copy(claimed = true) }
        addLog("Kart kuruldu, yönetici girişi yapıldı")
        return null
    }

    // Yönetici girişi. Şifre karta gitmez: SHA-256(sayı || SHA-256(tuz || şifre)) gider.
    suspend fun adminLogin(password: String): String? {
        val (salt, nonce) = challenge().getOrElse { return it.message }
        val r = request("ADMIN ${AdminCrypto.loginResponse(nonce, salt, password)}", "ADMIN")
        if (!r.startsWith("OK ADMIN")) return errorText(r)
        _isAdmin.value = true
        addLog("Yönetici girişi yapıldı")
        return null
    }

    suspend fun changeAdminPassword(newPassword: String): String? {
        val (salt, _) = challenge().getOrElse { return it.message }
        val r = request("SETPASS ${AdminCrypto.toHex(AdminCrypto.passwordHash(salt, newPassword))}", "SETPASS")
        return if (r.startsWith("OK SETPASS")) null else errorText(r)
    }

    // Kartın yer adı (null/boş = sil). Kart sadece harf, rakam, boşluk ve . , - / kabul eder.
    suspend fun setCardLabel(label: String?): String? {
        val clean = normalizeText(label ?: "", 24).filter { it.isLetterOrDigit() || it in " .,-/" }.trim()
        val r = request("SETLABEL ${clean.ifEmpty { "-" }}", "SETLABEL")
        return if (r.startsWith("OK SETLABEL")) null else errorText(r)
    }

    // ---- Rehber ----

    // "Adımla bulunabilirim" açılıp kapanınca: kaydı hemen ekle/sil
    fun setDirectoryVisible(visible: Boolean) {
        scope.launch {
            repository.userPrefs.saveDirVisible(visible)
            connectedCardId?.let { syncDirectory(it, force = visible) }
        }
    }

    // Rehber kaydını güncel tutar: sadece kart ya da ad değişince (ya da 6 günde bir) yazar.
    // Her bağlanışta yazmak ağa gereksiz yük olurdu.
    private suspend fun syncDirectory(cardId: String, force: Boolean = false) {
        val prefs = repository.userPrefs
        val visible = prefs.dirVisibleFlow.firstOrNull() ?: false
        val nick = UserPrefs.sanitizeNickname(repository.userDataFlow.firstOrNull()?.nickname ?: "")
        val name = Directory.norm(nick)
        val reg = prefs.dirRegistrationFlow.firstOrNull()

        if (reg != null && (!visible || reg.name != name)) {
            val r = request("DIRDEL ${reg.name}", "DIRDEL")
            if (r.startsWith("OK")) {
                prefs.saveDirRegistration(null)
                addLog("Rehber kaydı silindi: ${reg.name}")
            }
        }
        if (!visible || name.isEmpty()) return
        val now = System.currentTimeMillis()
        val current = prefs.dirRegistrationFlow.firstOrNull()
        if (force || current == null || current.cardId != cardId || current.name != name || now - current.at > DIR_REFRESH_MS) {
            val r = request("DIRREG", "DIRREG")
            if (r.startsWith("OK")) {
                prefs.saveDirRegistration(UserPrefs.DirRegistration(name, cardId, now))
                addLog("Rehbere kaydolundu: '$name' (ESP-${cardId.takeLast(4)})")
            } else {
                addLog("Rehber kaydı yapılamadı: ${errorText(r)}")
            }
        }
    }

    // Adla ara: sonuçlar sonra dirResults akışından gelir. null = arama yola çıktı
    suspend fun findByName(name: String): String? {
        val n = Directory.norm(UserPrefs.sanitizeNickname(name))
        if (n.isEmpty()) return "Aranacak adı yazın."
        val r = request("DIRFIND $n", "DIRFIND")
        return if (r.startsWith("OK DIRFIND")) null else errorText(r)
    }

    // Tanışma isteği: rehber üzerinden gider, kişi kabul ederse ondan mesaj gelir.
    suspend fun sendIntro(targetUserId: String, targetName: String, rawText: String): String? {
        val text = normalizeText(rawText).replace('|', '/').ifEmpty { "Merhaba" }
        val name = Directory.norm(UserPrefs.sanitizeNickname(targetName))
        val r = request("INTRO ${targetUserId.uppercase(Locale.ROOT)} $name|$text", "INTRO")
        return if (r.startsWith("OK INTRO")) null else errorText(r)
    }

    // Tanışma isteğini kabul et: kişiyi rehbere ekle ve ona mesaj at.
    // İlk mesaj karşı tarafa bizim kartımızı ve kimliğimizi taşır: o da bizi otomatik ekler.
    suspend fun acceptIntro(intro: IntroEntity, replyText: String) {
        repository.saveContact(
            ContactEntity(
                userId = intro.fromUserId,
                name = intro.name,
                cardId = intro.cardId,
                lastSeen = System.currentTimeMillis(),
                cardLat = intro.lat,
                cardLon = intro.lon
            )
        )
        repository.saveCard(
            CardEntity(cardId = intro.cardId, shortName = "ESP-${intro.cardId.takeLast(4)}", lat = intro.lat, lon = intro.lon)
        )
        repository.setIntroStatus(intro.fromUserId, IntroEntity.STATUS_ACCEPTED)
        sendMessage(intro.cardId, intro.fromUserId, replyText.ifBlank { "Merhaba, istegini kabul ettim" })
    }

    suspend fun rejectIntro(intro: IntroEntity) {
        repository.setIntroStatus(intro.fromUserId, IntroEntity.STATUS_REJECTED)
    }

    private fun writeLine(line: String, pending: Pending) {
        // Kurulum kodu ve şifre özetleri kayda yazılmaz
        val cmd = line.substringBefore(' ')
        addLog("Telefon -> Kart: " + if (cmd in SECRET_COMMANDS) "$cmd ***" else line)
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
        if (p is Pending.Other) p.reply?.complete("ERR yazilamadi")
        if (p is Pending.Send) {
            scope.launch {
                repository.updateMessageStatus(p.localId, MessageStatus.FAILED)
                _sendEvents.emit(SendEvent.Error(reason))
            }
        }
    }

    // "OK <KOMUT>" / "CHAL" cevabını aynı komutu bekleyen kayda eşler. Cevap sırası yazma
    // sırasıyla aynı olduğundan bu normalde sıranın başıdır; ama zaman aşımına uğrayıp sıradan
    // silinmiş bir komutun geç gelen cevabı, sıradaki başka bir komutun cevabı sanılmasın.
    private fun popPendingOther(cmd: String?): Pending.Other? {
        val match = pendingResponses.firstOrNull { it is Pending.Other && (cmd == null || it.cmd == cmd) }
            as Pending.Other? ?: return null
        pendingResponses.remove(match)
        return match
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
            // ID <KART_12HEX> <KISI_8HEX> <ENLEM> <BOYLAM> <MENZIL> <KURULU 0/1> <YER ADI|->
            "ID" -> {
                popPending<Pending.Hello>()
                if (parts.size >= 2) {
                    val cardId = parts[1].uppercase()
                    val lat = parseLocToken(parts.getOrNull(3))
                    val lon = parseLocToken(parts.getOrNull(4))
                    val range = parts.getOrNull(5)?.toIntOrNull() ?: 0
                    val claimed = parts.getOrNull(6) != "0"           // eski firmware bu alanı yollamaz
                    val label = line.split(" ", limit = 8).getOrNull(7)?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
                    val firstHello = connectedCardId == null
                    connectedCardId = cardId
                    handshakeJob?.cancel()
                    if (firstHello) _isAdmin.value = false
                    _connectionState.value = ConnectionState.Connected(cardId, lat, lon, range, claimed, label)
                    addLog("Kart bağlantısı doğrulandı: ESP-${cardId.takeLast(4)} ($cardId)" + (label?.let { " · $it" } ?: ""))
                    repository.setCardLocation(cardId, lat, lon)
                    repository.setCardLabel(cardId, label)
                    // Rehber kaydı (ad değiştiyse ya da başka karta geçtiysek). Cevap bekler: ayrı iş.
                    scope.launch { syncDirectory(cardId) }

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
                popPendingOther(parts.getOrNull(1))?.reply?.complete(line)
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
                    "SETLABEL" -> {
                        val label = line.split(" ", limit = 3).getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() && it != "-" }
                        if (state != null) {
                            _connectionState.value = state.copy(label = label)
                            repository.setCardLabel(state.meshId, label)
                        }
                        addLog("Kartın yer adı: ${label ?: "(yok)"}")
                    }
                    "PREV" -> {
                        // Sadece "yola çıktı": asıl sonuç MOVED / MOVEFAIL ile gelir
                        addLog("Eski karta taşınma bildirimi yola çıktı (ESP-${parts.getOrNull(2)?.takeLast(4)})")
                    }
                }
            }

            // CHAL <TUZ> <SAYI> <KURULU>: yönetici girişi / kurulum için
            "CHAL" -> {
                popPendingOther("CHAL")?.reply?.complete(line)
            }

            // DIRRES <sayı> [<kişi> <enlem> <boylam> <saat>]... <aranan ad>
            "DIRRES" -> {
                val res = Directory.parseResult(line) ?: return
                addLog("Rehber sonucu '${res.first}': ${res.second.size} kişi")
                _dirResults.emit(res)
            }

            // INTRO <KIMDEN_8HEX> <KART_12HEX> <ENLEM> <BOYLAM> <ad>|<metin>: tanışma isteği
            "INTRO" -> {
                val p = line.split(" ", limit = 6)
                if (p.size < 6) return
                val from = p[1].uppercase(Locale.ROOT)
                val card = p[2].uppercase(Locale.ROOT)
                val rest = p[5]
                val bar = rest.indexOf('|')
                val name = (if (bar >= 0) rest.substring(0, bar) else rest).trim().ifEmpty { shortName(from) }
                val text = if (bar >= 0) rest.substring(bar + 1).trim() else ""
                val isNew = repository.saveIntro(
                    IntroEntity(
                        fromUserId = from, name = name, cardId = card,
                        lat = parseLocToken(p[3]), lon = parseLocToken(p[4]), text = text
                    )
                )
                addLog("Tanışma isteği: $name ($from)")
                if (isNew) {
                    NotificationHelper.showIncomingMessageNotification(
                        context = context,
                        peerUserId = "intro-$from",
                        senderName = "$name (tanışma isteği)",
                        text = text.ifEmpty { "Seninle konuşmak istiyor" }
                    )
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
                        if (pending.reply != null) {
                            pending.reply.complete(line)          // bekleyen ekran kendisi gösterir
                        } else {
                            _sendEvents.emit(SendEvent.Error("${pending.cmd}: $errText"))
                        }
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
        val t = java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(java.util.Date())
        _logLines.update { lines -> (lines + "$t $text").takeLast(MAX_LOG_LINES) }
    }
}
