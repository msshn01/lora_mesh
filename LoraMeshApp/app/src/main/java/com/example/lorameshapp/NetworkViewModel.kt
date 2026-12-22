package com.example.lorameshapp

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.lorameshapp.ble.BleConnectionManager
import com.example.lorameshapp.ble.BleScanner
import com.example.lorameshapp.ble.SendEvent
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.FoundDevice
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class NetworksViewModel(app: Application) : AndroidViewModel(app) {

    val repository = MeshRepository.get(app)
    private val scanner = BleScanner(app)
    private val connectionManager = BleConnectionManager(app, repository)

    val devices: StateFlow<List<FoundDevice>> = scanner.devices
    val isScanning: StateFlow<Boolean> = scanner.isScanning
    val isBluetoothOn: Boolean get() = scanner.isBluetoothOn

    val connectionState: StateFlow<ConnectionState> = connectionManager.connectionState
    val logLines: StateFlow<List<String>> = connectionManager.logLines
    val sendEvents: SharedFlow<SendEvent> = connectionManager.sendEvents

    fun startScan() = scanner.startScan()
    fun stopScan() = scanner.stopScan()

    fun connectToDevice(device: FoundDevice) {
        connectionManager.connect(device.address)
    }

    fun disconnectDevice() {
        connectionManager.disconnect()
    }

    fun sendMessage(peerCardId: String, peerUserId: String, text: String) {
        connectionManager.sendMessage(peerCardId, peerUserId, text)
    }

    fun sendHello() {
        connectionManager.sendHello()
    }

    override fun onCleared() {
        scanner.stopScan()
        connectionManager.disconnect()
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
