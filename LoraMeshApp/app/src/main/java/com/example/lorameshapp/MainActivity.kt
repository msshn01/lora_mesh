package com.example.lorameshapp

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.screens.MainScreen
import com.example.lorameshapp.ui.theme.LoraMeshAppTheme
import com.example.lorameshapp.util.NotificationHelper

class MainActivity : ComponentActivity() {

    // Bildirime dokunulunca açılacak sohbet (kişi kimliği); açıldıktan sonra null olur
    private val openChatPeer = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readOpenChatExtra(intent)
    }

    private fun readOpenChatExtra(intent: Intent?) {
        intent?.getStringExtra(NotificationHelper.EXTRA_PEER_USER_ID)?.let { openChatPeer.value = it }
        intent?.removeExtra(NotificationHelper.EXTRA_PEER_USER_ID)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readOpenChatExtra(intent)

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                MeshRepository.get(applicationContext).appInForeground.value = true
            }
            override fun onStop(owner: LifecycleOwner) {
                MeshRepository.get(applicationContext).appInForeground.value = false
            }
        })

        setContent {
            LoraMeshAppTheme {
                var permissionsGranted by remember { mutableStateOf(false) }
                var showRationale by remember { mutableStateOf(false) }

                val permissionsToRequest = mutableListOf<String>()
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
                    permissionsToRequest.add(Manifest.permission.ACCESS_FINE_LOCATION)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    permissionsToRequest.add(Manifest.permission.BLUETOOTH_SCAN)
                    permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    permissionsToRequest.add(Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE)
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { results ->
                    val allGranted = results.values.all { it }
                    permissionsGranted = allGranted
                    showRationale = !allGranted
                }

                LaunchedEffect(Unit) {
                    if (permissionsToRequest.isNotEmpty()) {
                        permissionLauncher.launch(permissionsToRequest.toTypedArray())
                    } else {
                        permissionsGranted = true
                    }
                }

                if (showRationale && !permissionsGranted) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text(
                                    text = "Uygulamanın düzgün çalışabilmesi için Bluetooth, Bildirim ve Cihaz Bağlantı izinlerine ihtiyaç vardır.",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Button(onClick = {
                                    if (permissionsToRequest.isNotEmpty()) {
                                        permissionLauncher.launch(permissionsToRequest.toTypedArray())
                                    }
                                }) {
                                    Text("İzinleri Tekrar İste")
                                }
                            }
                        }
                    }
                } else {
                    MainScreen(
                        openChatPeer = openChatPeer.value,
                        onOpenChatConsumed = { openChatPeer.value = null }
                    )
                }
            }
        }
    }
}
