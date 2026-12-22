package com.example.lorameshapp.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.lorameshapp.data.UserPrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            val userPrefs = UserPrefs(context)
            runBlocking {
                val lastAddress = userPrefs.lastAddressFlow.first()
                val isDisconnected = userPrefs.isUserDisconnectedFlow.first()
                if (!lastAddress.isNullOrEmpty() && !isDisconnected) {
                    MeshBleService.startService(context, lastAddress)
                }
            }
        }
    }
}
