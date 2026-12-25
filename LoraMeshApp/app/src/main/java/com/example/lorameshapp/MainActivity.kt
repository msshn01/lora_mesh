package com.example.lorameshapp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.lorameshapp.data.repository.MeshRepository
import com.example.lorameshapp.screens.MainScreen
import com.example.lorameshapp.ui.components.LineDiagram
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
                PermissionGate {
                    MainScreen(
                        openChatPeer = openChatPeer.value,
                        onOpenChatConsumed = { openChatPeer.value = null }
                    )
                }
            }
        }
    }
}

// Uygulamanın çalışması için şart olanlar: Bluetooth tarama/bağlanma (Android 11 ve öncesinde
// bunun yerine konum). Bildirim izni isteğe bağlı: reddedilirse uygulama yine açılır, sadece
// gelen mesajlar bildirim olarak düşmez. Eskiden bildirim reddedilince bütün uygulama kilitleniyordu
// ve kalıcı reddedişten sonra "Tekrar iste" düğmesi hiçbir şey yapmıyordu.
private fun requiredPermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

private fun optionalPermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}

@Composable
private fun PermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    val required = remember { requiredPermissions() }
    var ok by remember { mutableStateOf(required.all(::granted)) }
    var asked by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ok = required.all(::granted)
        asked = true
    }
    LaunchedEffect(Unit) {
        val missing = (required + optionalPermissions()).filterNot(::granted)
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray()) else asked = true
    }
    // Ayarlardan dönünce yeniden bak
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) ok = required.all(::granted) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    when {
        ok -> content()
        !asked -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        else -> {
            // Sistem bir daha sormayacaksa (kalıcı red) tek yol Ayarlar
            val permanentlyDenied = required.filterNot(::granted).none { activity.shouldShowRequestPermissionRationale(it) }
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    LineDiagram(listOf("Telefon", "Bluetooth", "Kart"), Modifier.fillMaxWidth(), animate = false)
                    Spacer(Modifier.height(32.dp))
                    Text("Karta ulaşmak için Bluetooth izni gerekiyor", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                            "Telefon, yakındaki LoRa kartını bulmak ve ona bağlanmak için \"Yakındaki cihazlar\" iznini kullanır. Konumun kaydedilmez."
                        else
                            "Bu Android sürümünde Bluetooth taraması için konum izni gerekir. Konumun kaydedilmez ve kimseye gönderilmez.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(28.dp))
                    Button(
                        onClick = {
                            if (permanentlyDenied) {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                )
                            } else {
                                launcher.launch(required.toTypedArray())
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) { Text(if (permanentlyDenied) "Ayarları aç" else "İzin ver") }
                    if (permanentlyDenied) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Ayarlar → İzinler → Yakındaki cihazlar → İzin ver",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
