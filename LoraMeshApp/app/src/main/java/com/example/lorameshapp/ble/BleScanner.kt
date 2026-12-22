package com.example.lorameshapp.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.example.lorameshapp.model.FoundDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BleScanner(context: Context) {

    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    // Bulunan cihazlar: adres → cihaz (aynı cihaz tekrar gelince güncellenir)
    private val found = mutableMapOf<String, FoundDevice>()

    private val _devices = MutableStateFlow<List<FoundDevice>>(emptyList())
    val devices: StateFlow<List<FoundDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    // Her cihaz bulunduğunda Android bu fonksiyonu çağırır
    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // Manufacturer Data (Company ID 0xFFFF): 6 bayt = 12 haneli Hex MAC
            val manufacturerBytes = result.scanRecord?.getManufacturerSpecificData(0xFFFF)
            val meshId = if (manufacturerBytes != null && manufacturerBytes.size == 6) {
                manufacturerBytes.joinToString("") { "%02X".format(it) }
            } else null

            val device = FoundDevice(
                name = result.scanRecord?.deviceName,      // reklamdan gelen ad (ör. "ESP-82C0")
                address = result.device.address,
                rssi = result.rssi,
                meshId = meshId
            )
            found[device.address] = device
            // En güçlü sinyal en üstte
            _devices.value = found.values.sortedByDescending { it.rssi }
        }

        override fun onScanFailed(errorCode: Int) {
            _isScanning.value = false
        }
    }

    @SuppressLint("MissingPermission")   // izinleri ekranda kontrol ediyoruz
    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        if (_isScanning.value) return

        found.clear()
        _devices.value = emptyList()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)   // hızlı tarama
            .build()

        scanner.startScan(null, settings, callback)
        _isScanning.value = true
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!_isScanning.value) return
        adapter?.bluetoothLeScanner?.stopScan(callback)
        _isScanning.value = false
    }
}