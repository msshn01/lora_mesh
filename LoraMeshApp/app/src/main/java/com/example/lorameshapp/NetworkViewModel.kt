package com.example.lorameshapp

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.lorameshapp.ble.BleConnectionManager
import com.example.lorameshapp.ble.BleScanner
import com.example.lorameshapp.ble.SendEvent
import com.example.lorameshapp.data.db.IntroEntity
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.FoundDevice
import com.example.lorameshapp.service.MeshBleService
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class NetworksViewModel(app: Application) : AndroidViewModel(app) {

    val repository = MeshRepository.get(app)
    private val scanner = BleScanner(app)
    // Servisle AYNI yönetici: bağlantı servis içinde yaşar, arayüz sadece izler
    private val connectionManager = BleConnectionManager.get(app)

    val devices: StateFlow<List<FoundDevice>> = scanner.devices
    val isScanning: StateFlow<Boolean> = scanner.isScanning
    val isBluetoothOn: Boolean get() = scanner.isBluetoothOn

    val connectionState: StateFlow<ConnectionState> = connectionManager.connectionState
    val logLines: StateFlow<List<String>> = connectionManager.logLines
    val sendEvents: SharedFlow<SendEvent> = connectionManager.sendEvents

    fun startScan() = scanner.startScan()
    fun stopScan() = scanner.stopScan()

    // Bağlantıyı ön plan servisi kurar: uygulama kapansa da bağlı kalır, koparsa yeniden bağlanır
    fun connectToDevice(device: FoundDevice) {
        requestBatteryOptimizationExemption()
        MeshBleService.startService(getApplication(), device.address)
    }

    fun disconnectDevice() {
        connectionManager.disconnect()
        MeshBleService.stopService(getApplication())
    }

    fun sendMessage(peerCardId: String, peerUserId: String, text: String) {
        connectionManager.sendMessage(peerCardId, peerUserId, text)
    }

    // ---- Kart kurulumu (hepsi null = başarılı, aksi halde hata cümlesi) ----
    val isAdmin: StateFlow<Boolean> = connectionManager.isAdmin
    suspend fun claimCard(code: String, password: String) = connectionManager.claimCard(code, password)
    suspend fun adminLogin(password: String) = connectionManager.adminLogin(password)
    suspend fun changeAdminPassword(password: String) = connectionManager.changeAdminPassword(password)
    suspend fun setCardLabel(label: String?) = connectionManager.setCardLabel(label)
    suspend fun setCardLocation(lat: Double?, lon: Double?) = connectionManager.setCardLocation(lat, lon)
    suspend fun setVirtualRange(meters: Int) = connectionManager.setVirtualRange(meters)

    // ---- Rehber ----
    val dirVisible = repository.userPrefs.dirVisibleFlow
    val dirResults = connectionManager.dirResults
    val pendingIntros = repository.pendingIntrosFlow
    fun setDirectoryVisible(v: Boolean) = connectionManager.setDirectoryVisible(v)
    suspend fun findByName(name: String) = connectionManager.findByName(name)
    suspend fun sendIntro(userId: String, name: String, text: String) = connectionManager.sendIntro(userId, name, text)
    suspend fun acceptIntro(intro: IntroEntity, reply: String) = connectionManager.acceptIntro(intro, reply)
    suspend fun rejectIntro(intro: IntroEntity) = connectionManager.rejectIntro(intro)

    fun resendMessage(msg: MessageEntity) {
        connectionManager.resendMessage(msg)
    }

    fun sendHello() {
        connectionManager.sendHello()
    }

    // Ekran kapanınca sadece taramayı durdur; bağlantı serviste devam eder
    override fun onCleared() {
        scanner.stopScan()
    }

    // Arka planda bağlı kalabilmek için pil optimizasyonundan muafiyet iste.
    // Kullanıcı karta bağlan dediğinde sorulur (eskiden her otomatik yeniden bağlanmada açılıyordu).
    private fun requestBatteryOptimizationExemption() {
        val app = getApplication<Application>()
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (pm.isIgnoringBatteryOptimizations(app.packageName)) return
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${app.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            app.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val application = (this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application)
                NetworksViewModel(application)
            }
        }
    }
}
