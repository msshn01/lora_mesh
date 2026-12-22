package com.example.lorameshapp.model

sealed class ConnectionState {
    object Disconnected : ConnectionState()
    object Connecting : ConnectionState()
    data class Connected(val meshId: String) : ConnectionState()
}