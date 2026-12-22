package com.example.lorameshapp.model

data class FoundDevice(
    val name: String?,          // BLE reklam adı (ör. "ESP-82C0")
    val address: String,        // BLE MAC adresi (telefonun gördüğü)
    val rssi: Int,              // sinyal gücü (dBm)
    val meshId: String? = null, // Manufacturer Data'dan gelen 12 haneli kart mesh kimliği
    val lastSeen: Long = System.currentTimeMillis()
) {
    // Bizim kartlar BLE adında "ESP-" taşıyor VE 6 baytlık meshId içeriyor
    val isLoraNode: Boolean get() = name?.startsWith("ESP-") == true && meshId != null

    // Görüntülenecek kısa isim (ör. "ESP-82C0")
    val displayName: String get() = meshId?.let { shortName(it) } ?: name ?: "İsimsiz Cihaz"
}