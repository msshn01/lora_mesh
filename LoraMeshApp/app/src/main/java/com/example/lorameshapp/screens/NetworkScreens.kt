package com.example.lorameshapp.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.data.db.CardEntity
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.FoundDevice
import com.example.lorameshapp.model.shortName
import kotlinx.coroutines.launch

val blePermissions: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworksScreen(
    vm: NetworksViewModel = viewModel(factory = NetworksViewModel.Factory),
    onConnectedNavToChats: () -> Unit = {}
) {
    val devices by vm.devices.collectAsState()
    val isScanning by vm.isScanning.collectAsState()
    val connectionState by vm.connectionState.collectAsState()
    val scope = rememberCoroutineScope()

    var onlyNodes by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            vm.stopScan()
        }
    }

    // Taranan kartları CardEntity tablosuna kaydet
    LaunchedEffect(devices) {
        devices.forEach { d ->
            if (d.isLoraNode && d.meshId != null) {
                vm.repository.saveCard(
                    CardEntity(
                        cardId = d.meshId,
                        shortName = d.displayName,
                        lastSeen = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    // Bağlanınca otomatik Sohbetler sekmesine geç
    LaunchedEffect(connectionState) {
        if (connectionState is ConnectionState.Connected) {
            onConnectedNavToChats()
        }
    }

    val enableBtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { if (vm.isBluetoothOn) vm.startScan() }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            permissionDenied = false
            if (vm.isBluetoothOn) vm.startScan()
            else enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            permissionDenied = true
        }
    }

    val onScanClick = {
        if (isScanning) vm.stopScan() else permissionLauncher.launch(blePermissions)
    }

    val shown = if (onlyNodes) devices.filter { it.isLoraNode } else devices

    Column(Modifier.fillMaxSize().padding(16.dp)) {

        if (connectionState is ConnectionState.Connected) {
            val connectedMeshId = (connectionState as ConnectionState.Connected).meshId
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Bağlı Kart: ${shortName(connectedMeshId)}", fontWeight = FontWeight.Bold)
                        Text(connectedMeshId, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                    OutlinedButton(onClick = { vm.disconnectDevice() }) {
                        Text("Kes")
                    }
                }
            }
        } else if (connectionState is ConnectionState.Connecting) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 12.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Yakındaki cihazlar", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (isScanning) "Taranıyor…" else "${shown.size} cihaz",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onScanClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isScanning) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                )
            ) {
                if (isScanning) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("Durdur")
                } else {
                    Text("Tara")
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            FilterChip(
                selected = onlyNodes,
                onClick = { onlyNodes = !onlyNodes },
                label = { Text("Sadece LoRa kartları") }
            )
        }

        if (permissionDenied) {
            Text(
                "Bluetooth izni verilmedi. Cihazları görmek için izin vermelisin.",
                color = MaterialTheme.colorScheme.error, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (isScanning) "Cihaz aranıyor…" else "Taramak için “Tara”ya bas",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.address }) { device ->
                    DeviceItem(
                        d = device,
                        onClick = {
                            if (device.isLoraNode) {
                                permissionLauncher.launch(blePermissions)
                                vm.connectToDevice(device)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun DeviceItem(d: FoundDevice, onClick: () -> Unit = {}) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (d.isLoraNode) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.displayName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    if (d.isLoraNode) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "LoRa kartı", fontSize = 11.sp, color = Color.White,
                            modifier = Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    d.meshId?.let { "Mesh ID: $it" } ?: d.address,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                SignalBars(d.rssi)
                Text("${d.rssi} dBm", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SignalBars(rssi: Int) {
    val level = when {
        rssi >= -60 -> 4
        rssi >= -70 -> 3
        rssi >= -80 -> 2
        rssi >= -90 -> 1
        else -> 0
    }
    Row(
        modifier = Modifier.semantics { contentDescription = "Sinyal gücü $rssi dBm" },
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for (i in 1..4) {
            Box(
                Modifier.width(5.dp).height((5 * i).dp)
                    .background(
                        if (i <= level) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        RoundedCornerShape(1.dp)
                    )
            )
        }
    }
}
