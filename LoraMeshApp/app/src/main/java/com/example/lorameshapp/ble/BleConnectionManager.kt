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
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.util.ArrayDeque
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

class BleConnectionManager(
    private val context: Context,
    private val repository: MeshRepository
) {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // Write (Telefon -> Kart)
        val TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // Notify (Kart -> Telefon)
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun normalizeText(input: String): String {
            val replaced = input
                .replace('ç', 'c').replace('Ç', 'C')
                .replace('ğ', 'g').replace('Ğ', 'G')
                .replace('ı', 'i').replace('İ', 'I')
                .replace('ö', 'o').replace('Ö', 'O')
                .replace('ş', 's').replace('Ş', 'S')
                .replace('ü', 'u').replace('Ü', 'U')
                .replace('\r', ' ').replace('\n', ' ')
            val filtered = replaced.filter { it.code in 32..126 }
            return filtered.take(47).trim()
        }
    }

    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var bluetoothGatt: BluetoothGatt? = null
    private var rxCharacteristic: BluetoothGattCharacteristic? = null

    private val scope = CoroutineScope(Dispatchers.IO)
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

    // Giden mesajların FIFO kuyruğu (SENT/ERR eşleşmesi için)
    private val sendingFifoQueue = ConcurrentLinkedQueue<Long>()

    // GATT yazma işlemleri için sıralı yazma kuyruğu
    private data class WriteTask(
        val payload: ByteArray,
        val isSend: Boolean,
        val localId: Long?,
        var retries: Int = 0
    )
    private val gattWriteQueue = ArrayDeque<WriteTask>()
    private var currentWriteTask: WriteTask? = null
    @Volatile private var isWritingGatt = false

    private val receiveBuffer = StringBuilder()
    private var connectedCardId: String? = null

    var isUserDisconnected = false
        private set

    var isConnectionError = false
        private set

    var lastConnectedAddress: String? = null
        private set

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                addLog("BLE Bağlantı hatası status: $status")
                _connectionState.value = ConnectionState.Disconnected
                connectedCardId = null
                gatt.close()
                closeGatt()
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
                _connectionState.value = ConnectionState.Disconnected
                connectedCardId = null
                addLog("BLE Bağlantısı koptu.")
                scope.launch {
                    repository.markSendingAsFailed()
                }
                closeGatt()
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
                return
            }

            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                addLog("NUS Servisi bulunamadı!")
                return
            }

            rxCharacteristic = service.getCharacteristic(RX_CHAR_UUID)
            val txChar = service.getCharacteristic(TX_CHAR_UUID)

            if (txChar != null) {
                gatt.setCharacteristicNotification(txChar, true)
                val descriptor = txChar.getDescriptor(CCCD_UUID)
                if (descriptor != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(descriptor)
                    }
                }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CCCD_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                addLog("TX Bildirimi açıldı. HELLO gönderiliyor...")
                sendHello()
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val task = currentWriteTask
            currentWriteTask = null

            if (status != BluetoothGatt.GATT_SUCCESS) {
                addLog("GATT write error status: $status")
                if (task != null && task.isSend && task.localId != null) {
                    sendingFifoQueue.remove(task.localId)
                    scope.launch {
                        repository.updateMessageStatus(task.localId, MessageStatus.FAILED)
                        _sendEvents.emit(SendEvent.Error("GATT write failed status $status"))
                    }
                }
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

        // Request battery optimization exemption on first card connection
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && powerManager != null) {
            if (!powerManager.isIgnoringBatteryOptimizations(context.packageName)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(intent)
                } catch (_: Exception) {}
            }
        }

        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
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
        sendingFifoQueue.clear()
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
            writeLine("HELLO $userId $nickname", isSend = false, localId = null)
        }
    }

    fun sendMessage(peerCardId: String, peerUserId: String, rawText: String) {
        val cleanText = normalizeText(rawText)
        if (cleanText.isEmpty()) return

        val cardIdClean = peerCardId.uppercase()
        val userClean = peerUserId.uppercase()

        if (_connectionState.value !is ConnectionState.Connected) {
            scope.launch {
                val msgEntity = MessageEntity(
                    peerUserId = userClean,
                    peerCardId = cardIdClean,
                    fromMe = true,
                    text = cleanText,
                    status = MessageStatus.FAILED,
                    isRead = true
                )
                repository.insertMessage(msgEntity)
                _sendEvents.emit(SendEvent.Error("Bağlı değil"))
            }
            return
        }

        scope.launch {
            val msgEntity = MessageEntity(
                peerUserId = userClean,
                peerCardId = cardIdClean,
                fromMe = true,
                text = cleanText,
                status = MessageStatus.SENDING,
                isRead = true
            )
            val localId = repository.insertMessage(msgEntity)
            val payload = "SEND $cardIdClean $userClean $cleanText\n".toByteArray(Charsets.UTF_8)
            synchronized(gattWriteQueue) {
                sendingFifoQueue.add(localId)
                gattWriteQueue.add(WriteTask(payload, true, localId))
            }
            processNextGattWrite()
        }
    }

    private fun writeLine(line: String, isSend: Boolean, localId: Long?) {
        val payload = "$line\n".toByteArray(Charsets.UTF_8)
        synchronized(gattWriteQueue) {
            gattWriteQueue.add(WriteTask(payload, isSend, localId))
        }
        processNextGattWrite()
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
                if (task.isSend && task.localId != null) {
                    sendingFifoQueue.remove(task.localId)
                    scope.launch {
                        repository.updateMessageStatus(task.localId, MessageStatus.FAILED)
                        _sendEvents.emit(SendEvent.Error("GATT write failed"))
                    }
                }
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
            // ID <KART_12HEX> <KISI_8HEX>
            "ID" -> {
                if (parts.size >= 2) {
                    val cardId = parts[1].uppercase()
                    connectedCardId = cardId
                    _connectionState.value = ConnectionState.Connected(cardId)
                    addLog("Kart bağlantısı doğrulandı: ESP-${cardId.takeLast(4)} ($cardId)")

                    repository.saveCard(
                        CardEntity(
                            cardId = cardId,
                            shortName = "ESP-${cardId.takeLast(4)}",
                            lastSeen = System.currentTimeMillis()
                        )
                    )
                }
            }

            // SENT <MSGID_4HEX> <KART_12HEX> <KISI_8HEX>
            "SENT" -> {
                if (parts.size >= 4) {
                    val msgIdHex = parts[1]
                    val cardId = parts[2].uppercase()
                    val targetUserId = parts[3].uppercase()
                    val msgId = msgIdHex.toIntOrNull(16) ?: 0

                    val pendingLocalId = sendingFifoQueue.poll()
                    if (pendingLocalId != null) {
                        repository.updateMessageSent(pendingLocalId, msgId)
                        _sendEvents.emit(SendEvent.Sent(msgIdHex, cardId, targetUserId))
                    }
                }
            }

            // STORED <MSGID_4HEX> <KISI_8HEX> <ATLAMA>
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
                    _sendEvents.emit(SendEvent.Stored(msgIdHex, targetUserId, hops))
                }
            }

            // ACK <MSGID_4HEX> <KISI_8HEX> <ATLAMA> <ad> (split limit = 5)
            "ACK" -> {
                val ackParts = line.split(" ", limit = 5)
                if (ackParts.size >= 4) {
                    val msgIdHex = ackParts[1]
                    val fromUserId = ackParts[2].uppercase()
                    val hops = ackParts[3].toIntOrNull() ?: 0
                    val msgId = msgIdHex.toIntOrNull(16) ?: 0
                    val name = if (ackParts.size > 4) ackParts[4] else shortName(fromUserId)

                    val latestMsg = repository.getLatestMessageByMsgIdAndUser(msgId, fromUserId)
                    if (latestMsg != null && latestMsg.status != MessageStatus.DELIVERED) {
                        repository.updateMessageStatusAndHops(latestMsg.localId, MessageStatus.DELIVERED, hops)
                    }

                    val existing = repository.getContact(fromUserId)
                    repository.saveContact(
                        ContactEntity(
                            userId = fromUserId,
                            name = if (name.isNotBlank()) name else (existing?.name ?: shortName(fromUserId)),
                            cardId = existing?.cardId ?: latestMsg?.peerCardId ?: connectedCardId ?: "",
                            lastHops = hops,
                            lastSeen = System.currentTimeMillis()
                        )
                    )

                    _sendEvents.emit(SendEvent.Ack(msgIdHex, fromUserId, hops, name))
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

            // MSG <MSGID_4HEX> <KIMDEN_8HEX> <KART_12HEX> <ATLAMA> <SON_AKTARAN_12HEX|-> <ad>|<metin> (split limit = 7)
            "MSG" -> {
                val msgParts = line.split(" ", limit = 7)
                if (msgParts.size >= 7) {
                    val msgIdHex = msgParts[1]
                    val senderUserId = msgParts[2].uppercase()
                    val cardId = msgParts[3].uppercase()
                    val hops = msgParts[4].toIntOrNull() ?: 0
                    val relayStr = msgParts[5]
                    val relayCardId = if (relayStr == "-") null else relayStr.uppercase()

                    val rest = msgParts[6]
                    val splitIdx = rest.indexOf('|')
                    val senderName = if (splitIdx != -1) rest.substring(0, splitIdx).trim() else shortName(senderUserId)
                    val text = if (splitIdx != -1) rest.substring(splitIdx + 1).trim() else rest

                    val msgId = msgIdHex.toIntOrNull(16) ?: 0
                    val since = System.currentTimeMillis() - 10 * 60 * 1000
                    val recentCount = repository.countRecentIncoming(senderUserId, msgId, since)
                    if (recentCount > 0) {
                        return
                    }

                    // Save sender's card to CardEntity
                    repository.saveCard(
                        CardEntity(
                            cardId = cardId,
                            shortName = "ESP-${cardId.takeLast(4)}",
                            lastSeen = System.currentTimeMillis()
                        )
                    )

                    val existingContact = repository.getContact(senderUserId)
                    repository.saveContact(
                        ContactEntity(
                            userId = senderUserId,
                            name = if (senderName.isNotBlank() && senderName != senderUserId) senderName else (existingContact?.name ?: shortName(senderUserId)),
                            cardId = cardId,
                            lastHops = hops,
                            lastSeen = System.currentTimeMillis()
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

                if (connectedCardId == null) {
                    isConnectionError = true
                    addLog("HELLO hatası: $errText")
                    _sendEvents.emit(SendEvent.ConnectionError(errText))
                    disconnectGattOnly()
                    _connectionState.value = ConnectionState.Disconnected
                    return
                }

                val pendingLocalId = sendingFifoQueue.poll()
                if (pendingLocalId != null) {
                    repository.updateMessageStatus(pendingLocalId, MessageStatus.FAILED)
                    _sendEvents.emit(SendEvent.Error(errText))
                }
            }
        }
    }

    private fun addLog(text: String) {
        val current = _logLines.value.toMutableList()
        current.add(text)
        _logLines.value = current
    }
}
