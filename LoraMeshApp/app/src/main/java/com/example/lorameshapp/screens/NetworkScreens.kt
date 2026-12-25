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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.data.db.CardEntity
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.FoundDevice
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.util.LocationUtil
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
    val isAdmin by vm.isAdmin.collectAsState()
    val scope = rememberCoroutineScope()

    var onlyNodes by remember { mutableStateOf(false) }
    var showCardSettings by remember { mutableStateOf(false) }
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
            val conn = connectionState as ConnectionState.Connected
            val connectedMeshId = conn.meshId
            val locStr = LocationUtil.format(conn.lat, conn.lon)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Bağlı Kart: ${shortName(connectedMeshId)}", fontWeight = FontWeight.Bold)
                            Text(connectedMeshId, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                        OutlinedButton(onClick = { vm.disconnectDevice() }) {
                            Text("Kes")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (!conn.claimed) {
                        Text(
                            "Bu kart henüz kurulmamış. Kartı kuran kişi yer adını ve konumu girmeli.",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.error
                        )
                    }
                    conn.label?.let { Text("Yer: $it", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                    Text(
                        "Konum: ${locStr ?: "ayarlanmamış — mesajlar her yöne yayılır"}",
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace
                    )
                    Text(
                        "Sanal menzil: " + if (conn.rangeM > 0) "${conn.rangeM} m" else "kapalı",
                        fontSize = 12.sp, fontFamily = FontFamily.Monospace
                    )
                    TextButton(onClick = { showCardSettings = true }) {
                        Text(if (conn.claimed) "Kart Kur / Yönet" else "Kart Kur")
                    }
                }
            }
            if (showCardSettings) {
                CardSetupDialog(
                    vm = vm,
                    current = conn,
                    isAdmin = isAdmin,
                    onDismiss = { showCardSettings = false }
                )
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


// "Kart Kur": kartın yer adı, konumu ve menzili sadece kartı kuran kişi (yönetici) tarafından
// değiştirilebilir. Üç durum var:
//   1) Kart kurulmamış: kartın ekranındaki 6 haneli kod + yeni şifre ile kur (kartın yanında olmak gerekir)
//   2) Kurulu, giriş yok: yönetici şifresiyle giriş
//   3) Giriş yapıldı: yer adı, konum, menzil, şifre değiştirme
@Composable
fun CardSetupDialog(
    vm: NetworksViewModel,
    current: ConnectionState.Connected,
    isAdmin: Boolean,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    // Ortak: komutu çalıştır, meşgulken düğmeleri kapat, hatayı göster
    fun run(block: suspend () -> String?, onOk: () -> Unit = {}) {
        busy = true
        error = null
        info = null
        scope.launch {
            val e = block()
            busy = false
            if (e == null) onOk() else error = e
        }
    }

    val title = when {
        !current.claimed -> "Kartı Kur — ${shortName(current.meshId)}"
        !isAdmin -> "Yönetici Girişi — ${shortName(current.meshId)}"
        else -> "Kart Ayarları — ${shortName(current.meshId)}"
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when {
                    !current.claimed -> ClaimStep(busy) { code, pw -> run({ vm.claimCard(code, pw) }) }
                    !isAdmin -> LoginStep(busy) { pw -> run({ vm.adminLogin(pw) }) }
                    else -> AdminSettings(
                        current = current,
                        busy = busy,
                        onSave = { label, lat, lon, range ->
                            run({
                                // Sadece değişenleri yolla; ilk hatada dur
                                var e: String? = null
                                if (label != current.label) e = vm.setCardLabel(label)
                                if (e == null && (lat != current.lat || lon != current.lon)) e = vm.setCardLocation(lat, lon)
                                if (e == null && range != current.rangeM) e = vm.setVirtualRange(range)
                                e
                            }, onOk = { info = "Kaydedildi" })
                        },
                        onChangePassword = { pw ->
                            run({ vm.changeAdminPassword(pw) }, onOk = { info = "Şifre değiştirildi" })
                        }
                    )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                info?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Kapat") } }
    )
}

private const val MIN_PASSWORD = 6

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String, isError: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(32)) },
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ClaimStep(busy: Boolean, onClaim: (code: String, password: String) -> Unit) {
    var code by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val mismatch = pw2.isNotEmpty() && pw != pw2
    Text(
        "Kartın ekranında \"KURULUM KODU\" ile 6 haneli bir kod yazıyor. Kodu ve bu kart için " +
            "bir yönetici şifresi gir. Bundan sonra yer adı, konum ve menzili sadece bu şifreyi bilen değiştirebilir.",
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.filter(Char::isDigit).take(6) },
        label = { Text("Kurulum kodu (kartın ekranında)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth()
    )
    PasswordField(pw, { pw = it }, "Yeni yönetici şifresi (en az $MIN_PASSWORD karakter)")
    PasswordField(pw2, { pw2 = it }, "Şifre (tekrar)", isError = mismatch)
    if (mismatch) Text("Şifreler aynı değil", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
    Button(
        onClick = { onClaim(code, pw) },
        enabled = !busy && code.length == 6 && pw.length >= MIN_PASSWORD && pw == pw2,
        modifier = Modifier.fillMaxWidth()
    ) { Text("Kartı Kur") }
    Text(
        "Şifre unutulursa kartın BOOT düğmesine 5 saniye basılı tutun: şifre silinir ve kart yeniden kurulabilir.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun LoginStep(busy: Boolean, onLogin: (password: String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    Text(
        "Bu kart kurulmuş. Yer adını, konumu ya da menzili değiştirmek için kartı kuran kişinin şifresi gerekir.",
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    PasswordField(pw, { pw = it }, "Yönetici şifresi")
    Button(
        onClick = { onLogin(pw) },
        enabled = !busy && pw.isNotEmpty(),
        modifier = Modifier.fillMaxWidth()
    ) { Text("Giriş Yap") }
    Text(
        "Şifre telefondan karta düz yazı olarak gitmez. 5 yanlış denemede kart 5 dakika kilitlenir.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// Yönetici ayarları. Konum elle yazılabilir (masa testinde sanal konumlar)
// ya da telefonun GPS'inden alınır (sahada kartın yanında dururken).
@Composable
private fun AdminSettings(
    current: ConnectionState.Connected,
    busy: Boolean,
    onSave: (label: String?, lat: Double?, lon: Double?, rangeM: Int) -> Unit,
    onChangePassword: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var labelInput by remember { mutableStateOf(current.label ?: "") }
    var locInput by remember { mutableStateOf(LocationUtil.format(current.lat, current.lon) ?: "") }
    var rangeInput by remember { mutableStateOf(if (current.rangeM > 0) current.rangeM.toString() else "") }
    var locating by remember { mutableStateOf(false) }
    var locError by remember { mutableStateOf<String?>(null) }
    var showPw by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }

    val parsed = remember(locInput) { LocationUtil.parseLatLon(locInput) }
    val locInvalid = locInput.isNotBlank() && parsed == null
    val range = rangeInput.toIntOrNull()
    val rangeInvalid = rangeInput.isNotBlank() && (range == null || range < 0 || range > 1_000_000)

    val fetchLocation: () -> Unit = {
        locating = true
        locError = null
        scope.launch {
            val loc = LocationUtil.currentLocation(context)
            locating = false
            if (loc != null) locInput = LocationUtil.format(loc.latitude, loc.longitude) ?: ""
            else locError = "Konum alınamadı (GPS kapalı olabilir)"
        }
    }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) fetchLocation() else locError = "Konum izni verilmedi"
    }

    Text(
        "Yer adı ve konum kimlikle paylaşılır: yer adı insanlara kartın nerede olduğunu söyler, " +
            "konum mesajları bu karta doğru yönlendirir. Kartlar sabit durduğu için bir kez ayarlamak yeterli.",
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    OutlinedTextField(
        value = labelInput,
        onValueChange = { labelInput = it.take(24) },
        label = { Text("Yer adı / adres") },
        placeholder = { Text("Sanayi Camii onu") },
        supportingText = { Text("En fazla 24 karakter. Türkçe harfler sadeleştirilir.") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = locInput,
        onValueChange = { locInput = it.take(32) },
        label = { Text("Konum (enlem, boylam)") },
        placeholder = { Text("38.355400, 38.309500") },
        isError = locInvalid,
        supportingText = { Text(locError ?: if (locInvalid) "Biçim: enlem, boylam" else "Boş bırakılırsa konum silinir") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedButton(
        onClick = {
            locationPermission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        },
        enabled = !locating && !busy,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(if (locating) "Konum alınıyor…" else "Telefonun konumunu kullan")
    }
    OutlinedTextField(
        value = rangeInput,
        onValueChange = { rangeInput = it.filter(Char::isDigit).take(7) },
        label = { Text("Sanal menzil (metre)") },
        isError = rangeInvalid,
        supportingText = {
            Text("Masa testi için: konumlara göre bu mesafeden uzaktaki kartlar duyulmaz. Boş/0 = kapalı")
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Button(
        onClick = { onSave(labelInput.trim().ifEmpty { null }, parsed?.first, parsed?.second, range ?: 0) },
        enabled = !busy && !locInvalid && !rangeInvalid && !locating,
        modifier = Modifier.fillMaxWidth()
    ) { Text("Karta Kaydet") }

    TextButton(onClick = { showPw = !showPw }) {
        Text(if (showPw) "Şifre değiştirmeyi gizle" else "Yönetici şifresini değiştir")
    }
    if (showPw) {
        val mismatch = pw2.isNotEmpty() && pw != pw2
        PasswordField(pw, { pw = it }, "Yeni şifre (en az $MIN_PASSWORD karakter)")
        PasswordField(pw2, { pw2 = it }, "Yeni şifre (tekrar)", isError = mismatch)
        OutlinedButton(
            onClick = { onChangePassword(pw); pw = ""; pw2 = "" },
            enabled = !busy && pw.length >= MIN_PASSWORD && pw == pw2,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Şifreyi Değiştir") }
    }
}
