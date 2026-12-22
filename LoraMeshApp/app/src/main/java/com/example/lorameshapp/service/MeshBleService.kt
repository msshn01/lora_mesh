package com.example.lorameshapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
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
            val intent = Intent(context, MeshBleService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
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
        connectionManager = BleConnectionManager(applicationContext, repository)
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

    private fun scheduleAutoReconnect() {
        if (reconnectJob?.isActive == true) return
        val address = connectionManager.lastConnectedAddress ?: return

        reconnectJob = serviceScope.launch {
            val delays = listOf(5000L, 10000L, 20000L)
            var index = 0
            while (!connectionManager.isUserDisconnected && !connectionManager.isConnectionError && connectionManager.connectionState.value is ConnectionState.Disconnected) {
                val waitTime = if (index < delays.size) delays[index] else 30000L
                delay(waitTime)
                if (!connectionManager.isUserDisconnected && !connectionManager.isConnectionError && connectionManager.connectionState.value is ConnectionState.Disconnected) {
                    connectionManager.connect(address)
                }
                if (index < delays.size) index++
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS)
                if (!address.isNullOrEmpty()) {
                    startForeground(NOTIFICATION_ID, buildNotification("Karta bağlanılıyor…"))
                    connectionManager.connect(address)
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
