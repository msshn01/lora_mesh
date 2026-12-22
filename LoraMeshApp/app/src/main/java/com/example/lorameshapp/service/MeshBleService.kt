package com.example.lorameshapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.lorameshapp.MainActivity
import com.example.lorameshapp.R
import com.example.lorameshapp.ble.BleConnectionManager
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MeshBleService : Service() {

    companion object {
        const val CHANNEL_ID = "mesh_ble_service_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.example.lorameshapp.ACTION_START"
        const val ACTION_STOP = "com.example.lorameshapp.ACTION_STOP"
        const val EXTRA_ADDRESS = "extra_address"

        fun startService(context: Context, address: String) {
            val intent = Intent(context, MeshBleService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ADDRESS, address)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            // stopService çalışmayan servisi başlatmaz (startService arka planda yasak olabilir)
            context.stopService(Intent(context, MeshBleService::class.java))
        }
    }

    private val binder = LocalBinder()
    private lateinit var repository: MeshRepository
    lateinit var connectionManager: BleConnectionManager
        private set

    private val serviceJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    private var reconnectJob: Job? = null

    inner class LocalBinder : Binder() {
        fun getService(): MeshBleService = this@MeshBleService
    }

    override fun onCreate() {
        super.onCreate()
        repository = MeshRepository.get(applicationContext)
        connectionManager = BleConnectionManager.get(applicationContext)
        createNotificationChannel()

        // ConnectionState dinleyip bildirimi ve otomatik yeniden bağlanmayı yönet
        serviceScope.launch {
            connectionManager.connectionState.collectLatest { state ->
                val notificationText = when (state) {
                    is ConnectionState.Disconnected -> {
                        if (!connectionManager.isUserDisconnected && !connectionManager.isConnectionError) {
                            scheduleAutoReconnect()
                            "Yeniden bağlanıyor…"
                        } else if (connectionManager.isConnectionError) {
                            "Bağlantı reddedildi (Hata)"
                        } else {
                            "Bağlantı koptu"
                        }
                    }
                    is ConnectionState.Connecting -> "Bağlanıyor…"
                    is ConnectionState.Connected -> {
                        reconnectJob?.cancel()
                        reconnectJob = null
                        reconnectAttempt = 0
                        val card = repository.getCardById(state.meshId)
                        val cardName = card?.shortName ?: "ESP-${state.meshId.takeLast(4)}"
                        "$cardName kartına bağlı"
                    }
                }
                val notification = buildNotification(notificationText)
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    // Kaçıncı yeniden bağlanma denemesi (bağlanınca sıfırlanır). Eskiden her başarısız
    // denemede sayaç da sıfırlandığı için bekleme hep 5 sn kalıyordu.
    private var reconnectAttempt = 0

    private fun canAutoReconnect(): Boolean =
        !connectionManager.isUserDisconnected &&
            !connectionManager.isConnectionError &&
            connectionManager.connectionState.value is ConnectionState.Disconnected

    private fun scheduleAutoReconnect() {
        if (reconnectJob?.isActive == true) return
        val address = connectionManager.lastConnectedAddress ?: return

        reconnectJob = serviceScope.launch {
            val delays = listOf(5000L, 10000L, 20000L)
            while (canAutoReconnect()) {
                delay(delays.getOrElse(reconnectAttempt) { 30000L })
                reconnectAttempt++
                if (!canAutoReconnect()) break
                connectionManager.connect(address)          // durum hemen Connecting olur
                // Denemenin sonucunu bekle; bağlandıysa döngü biter, olmadıysa tekrar dene
                val result = connectionManager.connectionState.first { it !is ConnectionState.Connecting }
                if (result is ConnectionState.Connected) break
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                // startForegroundService ile başlatıldık: adres olsun olmasın hemen ön plana geç
                goForeground("Karta bağlanılıyor…")
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                if (address.isNullOrEmpty()) {
                    stopSelf()
                } else {
                    reconnectJob?.cancel()
                    reconnectAttempt = 0
                    connectionManager.connect(address)
                }
            }
            null -> {
                // START_STICKY: sistem süreci öldürüp servisi yeniden başlattı. Son karta dön.
                goForeground("Yeniden bağlanıyor…")
                serviceScope.launch {
                    val address = repository.userPrefs.lastAddressFlow.first()
                    val userDisconnected = repository.userPrefs.isUserDisconnectedFlow.first()
                    if (address.isNullOrEmpty() || userDisconnected) {
                        stopSelf()
                    } else if (connectionManager.connectionState.value is ConnectionState.Disconnected) {
                        connectionManager.connect(address)
                    }
                }
            }
            ACTION_STOP -> {
                reconnectJob?.cancel()
                connectionManager.disconnect()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun goForeground(text: String) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(text), type)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        reconnectJob?.cancel()
        serviceJob.cancel()
        connectionManager.disconnect()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LoRa Mesh BLE Servisi",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Arka planda BLE kart bağlantısını aktif tutar"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("LoRa Mesh Bağlantısı")
            .setContentText(contentText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }
}
