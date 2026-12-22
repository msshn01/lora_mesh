package com.example.lorameshapp.model

sealed class ConnectionState {
    object Disconnected : ConnectionState()
    object Connecting : ConnectionState()
    // lat/lon: kartın konumu (null = ayarlanmamış), rangeM: sanal menzil (0 = kapalı)
    data class Connected(
        val meshId: String,
        val lat: Double? = null,
        val lon: Double? = null,
        val rangeM: Int = 0
    ) : ConnectionState()
}