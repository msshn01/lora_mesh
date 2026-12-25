package com.example.lorameshapp.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.data.db.CardEntity
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.FoundDevice
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.ui.components.EmptyState
import com.example.lorameshapp.ui.components.rememberReduceMotion
import com.example.lorameshapp.ui.theme.CodeStyle
import com.example.lorameshapp.ui.theme.MeshTheme
import com.example.lorameshapp.ui.theme.NumberStyle
import com.example.lorameshapp.util.LocationUtil
import kotlinx.coroutines.launch

val blePermissions: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

@Composable
fun NetworksScreen(vm: NetworksViewModel) {
    val devices by vm.devices.collectAsState()
    val isScanning by vm.isScanning.collectAsState()
    val connectionState by vm.connectionState.collectAsState()
    val isAdmin by vm.isAdmin.collectAsState()
    val knownCards by vm.repository.cardsFlow.collectAsState(initial = emptyList())

    var showOthers by remember { mutableStateOf(false) }
    var showCardSettings by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { vm.stopScan() } }

    // Taranan kartları kart tablosuna yaz (yer adı ve konum bağlanınca gelir)
    LaunchedEffect(devices) {
        devices.forEach { d ->
            if (d.isLoraNode && d.meshId != null) {
                vm.repository.saveCard(CardEntity(cardId = d.meshId, shortName = d.displayName, lastSeen = System.currentTimeMillis()))
            }
        }
    }

    val enableBtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (vm.isBluetoothOn) vm.startScan()
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.all { it }) {
            permissionDenied = false
            if (vm.isBluetoothOn) vm.startScan() else enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else permissionDenied = true
    }
    val startScan = { permissionLauncher.launch(blePermissions) }

    val nodes = devices.filter { it.isLoraNode }.sortedByDescending { it.rssi }
    val others = devices.filterNot { it.isLoraNode }
    val conn = connectionState as? ConnectionState.Connected

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "station") {
            AnimatedContent(
                targetState = conn,
                contentKey = { it?.meshId },
                transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(120)) },
                label = "stationCard"
            ) { c ->
                when {
                    c != null -> StationCard(c, onSettings = { showCardSettings = true }, onDisconnect = { vm.disconnectDevice() })
                    connectionState is ConnectionState.Connecting -> ConnectingCard(onCancel = { vm.disconnectDevice() })
                    else -> Spacer(Modifier.height(4.dp))
                }
            }
        }
        item(key = "scanHeader") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Yakındaki kartlar", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (isScanning) "Taranıyor · ${nodes.size} kart" else "${nodes.size} kart bulundu",
                        style = NumberStyle.merge(MaterialTheme.typography.bodySmall),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isScanning) {
                    OutlinedButton(onClick = { vm.stopScan() }) {
                        ScanPulse(Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Durdur")
                    }
                } else {
                    Button(onClick = startScan) {
                        Icon(Icons.AutoMirrored.Outlined.BluetoothSearching, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Tara")
                    }
                }
            }
        }
        if (permissionDenied) {
            item(key = "perm") {
                Text(
                    "Bluetooth izni verilmedi. Kartları görmek için izin gerekiyor.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
        }
        if (nodes.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    title = if (isScanning) "Kart aranıyor…" else "Yakında kart görünmüyor",
                    body = if (isScanning) "Kartlar \"ESP-\" adıyla yayın yapar. Kartın açık ve 10–20 m içinde olduğundan emin ol."
                    else "Taramayı başlat. Bağlandığın kart senin istasyonun olur: mesajların oradan kalkar, sana gelenler orada bekler.",
                    stops = if (isScanning) null else listOf("Telefonun", "Bluetooth", "Kartın"),
                    modifier = Modifier.fillMaxWidth().animateItem()
                )
            }
        } else {
            items(nodes, key = { it.address }) { d ->
                val known = knownCards.firstOrNull { it.cardId == d.meshId }
                val isCurrent = conn?.meshId == d.meshId
                CardRow(
                    d = d,
                    place = known?.label,
                    current = isCurrent,
                    enabled = connectionState !is ConnectionState.Connecting && !isCurrent,
                    // Bağlanmadan önce tarama durur: aynı anda tarama + bağlanma GATT 133 hatası yapabiliyor
                    onClick = { vm.stopScan(); vm.connectToDevice(d) },
                    modifier = Modifier.animateItem()
                )
            }
        }
        if (others.isNotEmpty()) {
            item(key = "othersToggle") {
                TextButton(onClick = { showOthers = !showOthers }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(if (showOthers) "Diğer Bluetooth cihazlarını gizle" else "Diğer Bluetooth cihazları (${others.size})")
                }
            }
            if (showOthers) {
                items(others, key = { "o-" + it.address }) { d ->
                    ListItem(
                        headlineContent = { Text(d.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(d.address, style = CodeStyle.merge(MaterialTheme.typography.bodySmall)) },
                        trailingContent = { SignalBars(d.rssi) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }

    if (showCardSettings && conn != null) {
        CardSetupSheet(vm = vm, current = conn, isAdmin = isAdmin, onDismiss = { showCardSettings = false })
    }
}

// Bağlı olduğum kart: istasyon tabelası. Kurulmamışsa ya da konumu yoksa açıkça uyarır,
// çünkü konumsuz kart mesajları yönlü değil her yöne yayar.
@Composable
private fun StationCard(c: ConnectionState.Connected, onSettings: () -> Unit, onDisconnect: () -> Unit) {
    val mc = MeshTheme.colors
    val loc = LocationUtil.format(c.lat, c.lon)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 1.dp,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().background(mc.band).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Bağlı olduğun istasyon", style = MaterialTheme.typography.labelMedium, color = mc.onBandMuted)
                    Text(
                        c.label ?: shortName(c.meshId),
                        style = MaterialTheme.typography.titleLarge,
                        color = mc.onBand,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDisconnect) { Icon(Icons.Outlined.LinkOff, contentDescription = "Bağlantıyı kes", tint = mc.onBand) }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InfoLine("Kart", c.meshId, code = true)
                InfoLine("Konum", loc ?: "ayarlanmamış")
                InfoLine("Sanal menzil", if (c.rangeM > 0) "${c.rangeM} m" else "kapalı")
                if (!c.claimed || loc == null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.small)
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (!c.claimed) "Bu kart kurulmamış. Kartı kuran kişi yer adını ve konumu girmeli; o zamana kadar mesajlar her yöne yayılır."
                            else "Kartın konumu yok: bu karta gelen mesajlar yönlü değil, her yöne yayılarak gelir.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(onClick = onSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (c.claimed) "Kartı yönet" else "Kartı kur")
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String, code: Boolean = false) {
    Row {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(112.dp))
        Text(value, style = (if (code) CodeStyle else NumberStyle).merge(MaterialTheme.typography.bodyMedium))
    }
}

@Composable
private fun ConnectingCard(onCancel: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Karta bağlanılıyor", style = MaterialTheme.typography.titleSmall)
                Text("Kart 15 sn içinde cevap vermezse bağlantı kapanır", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onCancel) { Text("Vazgeç") }
        }
    }
}

// Tarama sırasında yayılan halka (radar değil: "duyuyorum" işareti)
@Composable
private fun ScanPulse(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val reduce = rememberReduceMotion()
    val t = if (reduce) 0.5f else rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "pulseT"
    ).value
    Canvas(modifier) {
        val r = size.minDimension / 2
        drawCircle(color, radius = r * 0.28f, center = center)
        drawCircle(color.copy(alpha = 1f - t), radius = r * (0.35f + 0.65f * t), center = center, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun CardRow(d: FoundDevice, place: String?, current: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        modifier = modifier.then(if (enabled) Modifier.clickableRow(onClick) else Modifier),
        leadingContent = {
            Box(
                Modifier.size(40.dp).background(
                    if (current) MeshTheme.colors.band else MaterialTheme.colorScheme.secondaryContainer, CircleShape
                ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    d.meshId?.takeLast(2) ?: "?",
                    style = CodeStyle.merge(MaterialTheme.typography.labelLarge),
                    color = if (current) MeshTheme.colors.onBand else MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        },
        headlineContent = { Text(place ?: d.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                (if (place != null) "${d.displayName} · " else "") + if (current) "bağlısın" else "bağlanmak için dokun",
                style = MaterialTheme.typography.bodySmall
            )
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                SignalBars(d.rssi)
                Text("${d.rssi} dBm", style = NumberStyle.merge(MaterialTheme.typography.labelSmall), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

private fun Modifier.clickableRow(onClick: () -> Unit) = this.clickable(onClick = onClick)

@Composable
fun SignalBars(rssi: Int) {
    val level = when {
        rssi >= -60 -> 4
        rssi >= -70 -> 3
        rssi >= -80 -> 2
        rssi >= -90 -> 1
        else -> 0
    }
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier.semantics { contentDescription = "Sinyal gücü $rssi dBm" },
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for (i in 1..4) {
            Box(Modifier.width(4.dp).height((4 + 3 * i).dp).background(if (i <= level) on else off, RoundedCornerShape(1.dp)))
        }
    }
}

// "Kart Kur": kartın yer adı, konumu ve menzili sadece kartı kuran kişi (yönetici) tarafından
// değiştirilebilir. Üç durum var:
//   1) Kart kurulmamış: kartın ekranındaki 6 haneli kod + yeni şifre ile kur (kartın yanında olmak gerekir)
//   2) Kurulu, giriş yok: yönetici şifresiyle giriş
//   3) Giriş yapıldı: yer adı, konum, menzil, şifre değiştirme
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSetupSheet(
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
        !current.claimed -> "Kartı kur"
        !isAdmin -> "Yönetici girişi"
        else -> "Kart ayarları"
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheetState) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    (current.label ?: shortName(current.meshId)) + " · " + current.meshId,
                    style = CodeStyle.merge(MaterialTheme.typography.bodySmall),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                AnimatedVisibility(busy, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                info?.let { Text(it, color = MeshTheme.colors.delivered, style = MaterialTheme.typography.bodyMedium) }
            }
    }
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
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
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
    if (mismatch) Text("Şifreler aynı değil", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    Button(
        onClick = { onClaim(code, pw) },
        enabled = !busy && code.length == 6 && pw.length >= MIN_PASSWORD && pw == pw2,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text("Kartı kur") }
    Text(
        "Şifre unutulursa kartın BOOT düğmesine 5 saniye basılı tutun: şifre silinir ve kart yeniden kurulabilir.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun LoginStep(busy: Boolean, onLogin: (password: String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    Text(
        "Bu kart kurulmuş. Yer adını, konumu ya da menzili değiştirmek için kartı kuran kişinin şifresi gerekir.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    PasswordField(pw, { pw = it }, "Yönetici şifresi")
    Button(
        onClick = { onLogin(pw) },
        enabled = !busy && pw.isNotEmpty(),
        modifier = Modifier.fillMaxWidth()
    ) { Text("Giriş yap") }
    Text(
        "Şifre telefondan karta düz yazı olarak gitmez. 5 yanlış denemede kart 5 dakika kilitlenir.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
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
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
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
    ) { Text("Karta kaydet") }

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
        ) { Text("Şifreyi değiştir") }
    }
}
