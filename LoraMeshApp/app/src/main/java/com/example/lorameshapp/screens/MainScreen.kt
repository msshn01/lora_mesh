package com.example.lorameshapp.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.lorameshapp.Navigation
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.ble.SendEvent
import com.example.lorameshapp.data.UserData
import com.example.lorameshapp.data.UserPrefs
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.navigation.Routes
import com.example.lorameshapp.ui.components.BottomBar
import com.example.lorameshapp.ui.components.LineBadge
import com.example.lorameshapp.ui.components.QrCode
import com.example.lorameshapp.ui.theme.CodeStyle
import com.example.lorameshapp.ui.theme.MeshTheme
import com.example.lorameshapp.util.IdentityCode
import com.example.lorameshapp.util.LocationUtil
import com.example.lorameshapp.util.SharedIdentity
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    openChatPeer: String? = null,
    onOpenChatConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val networksVm: NetworksViewModel = viewModel(factory = NetworksViewModel.Factory)
    val connectionState by networksVm.connectionState.collectAsState()
    val userData = networksVm.repository.userDataFlow.collectAsState(initial = null).value
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var showIdentity by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        networksVm.sendEvents.collect { event ->
            if (event is SendEvent.ConnectionError) snackbar.showSnackbar("Kart bağlantıyı reddetti: ${event.message}")
        }
    }

    if (userData == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    if (userData.nickname.isNullOrEmpty()) {
        OnboardingScreen(onSaveNickname = { nickname ->
            scope.launch { networksVm.repository.saveNicknameAndSetup(nickname) }
        })
        return
    }

    // Bildirimden gelindiyse o kişinin sohbetini aç
    LaunchedEffect(openChatPeer) {
        if (openChatPeer != null) {
            if (!openChatPeer.startsWith("intro-")) {
                navController.navigate(Routes.chatDetail(openChatPeer)) { launchSingleTop = true }
            }
            onOpenChatConsumed()
        }
    }

    val backStack by navController.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val topLevel = route == null || route == Routes.CHAT || route == Routes.NETWORKS || route == Routes.LOG
    val messages by networksVm.repository.messagesFlow.collectAsState(initial = emptyList())
    val unreadTotal = remember(messages) { messages.count { !it.fromMe && !it.isRead } }
    val intros by networksVm.pendingIntros.collectAsState(initial = emptyList())
    val connected = connectionState as? ConnectionState.Connected

    Scaffold(
        topBar = {
            AnimatedVisibility(
                visible = topLevel,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(120))
            ) {
                StationBand(
                    state = connectionState,
                    nickname = userData.nickname,
                    onIdentity = { showIdentity = true }
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = topLevel,
                enter = slideInVertically(tween(260)) { it } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(120))
            ) {
                BottomBar(
                    navController = navController,
                    currentRoute = route,
                    unreadTotal = unreadTotal + intros.size,
                    networkAlert = connected != null && !connected.claimed
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = if (topLevel) ScaffoldDefaults.contentWindowInsets else WindowInsets(0)
    ) { innerPadding ->
        Navigation(navController, Modifier.padding(innerPadding).consumeWindowInsets(innerPadding), networksVm)
    }

    if (showIdentity) {
        IdentitySheet(
            networksVm = networksVm,
            userData = userData,
            connected = connected,
            onDismiss = { showIdentity = false }
        )
    }
}

// İstasyon şeridi: hangi kartın yanında durduğunu (istasyonu) tabela gibi gösterir.
// Bağlıyken hat mavisi, bağlanırken nabız gibi, bağlı değilken koyu arduvaz.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StationBand(state: ConnectionState, nickname: String?, onIdentity: () -> Unit) {
    val c = MeshTheme.colors
    val band by animateColorAsState(
        if (state is ConnectionState.Connected) c.band else c.bandOffline,
        tween(400), label = "band"
    )
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = band,
            titleContentColor = c.onBand,
            actionIconContentColor = c.onBand
        ),
        title = {
            AnimatedContent(
                targetState = state,
                contentKey = { it::class to (it as? ConnectionState.Connected)?.label },
                transitionSpec = { (fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 3 }) togetherWith fadeOut(tween(120)) },
                label = "station"
            ) { s ->
                Column {
                    val (title, sub) = when (s) {
                        is ConnectionState.Connected ->
                            (s.label ?: shortName(s.meshId)) to
                                ("${shortName(s.meshId)} kartına bağlı" + if (!s.claimed) " · kurulmamış" else "")
                        is ConnectionState.Connecting -> "Bağlanıyor…" to "Karta Bluetooth ile ulaşılıyor"
                        is ConnectionState.Disconnected -> "Bağlı değil" to "Ağ sekmesinden yakındaki karta bağlan"
                    }
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = c.onBandMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        actions = {
            FilledTonalButton(
                onClick = onIdentity,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = Color.White.copy(alpha = 0.14f),
                    contentColor = c.onBand
                ),
                contentPadding = PaddingValues(start = 12.dp, end = 14.dp),
                modifier = Modifier.padding(end = 8.dp)
            ) {
                Icon(Icons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(nickname ?: "Kimliğim", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 96.dp))
            }
        }
    )
}

// Kimlik kartım: bir yolcu kartı gibi. Karşı taraf QR'ı "Yeni sohbet → QR okut" ile okur.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IdentitySheet(
    networksVm: NetworksViewModel,
    userData: UserData,
    connected: ConnectionState.Connected?,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val lastCard by networksVm.repository.userPrefs.lastCardFlow.collectAsState(initial = null)
    val knownCards by networksVm.repository.cardsFlow.collectAsState(initial = emptyList())
    val dirVisible by networksVm.dirVisible.collectAsState(initial = false)
    var copied by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf(userData.nickname ?: "") }
    val c = MeshTheme.colors

    // Bağlı değilken son bağlanılan kart paylaşılır (mesajlar oraya gelir, kart saklar)
    val shareCard = connected?.meshId ?: lastCard?.cardId
    val shared = if (shareCard != null && userData.userId != null) SharedIdentity(
        name = userData.nickname,
        cardId = shareCard,
        userId = userData.userId,
        lat = if (connected != null) connected.lat else lastCard?.lat,
        lon = if (connected != null) connected.lon else lastCard?.lon,
        place = if (connected != null) connected.label else knownCards.firstOrNull { it.cardId == shareCard }?.label
    ) else null
    val identityText = shared?.let { IdentityCode.toText(it) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("Kimlik kartım", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                "Sana mesaj atmak isteyen bu kodu okutsun. Kod, bağlı olduğun kartı ve yerini taşır.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))

            // Kart yüzü: üstte hat şeridi, altta QR
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                tonalElevation = 1.dp,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(c.band)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LineBadge(userData.nickname ?: "?", userData.userId ?: "", size = 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(userData.nickname ?: "", style = MaterialTheme.typography.titleLarge, color = c.onBand)
                            Text("Kişi ${userData.userId}", style = CodeStyle.merge(MaterialTheme.typography.bodySmall), color = c.onBandMuted)
                        }
                        IconButton(onClick = { editing = !editing; editName = userData.nickname ?: "" }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Adı değiştir", tint = c.onBand)
                        }
                    }
                    AnimatedVisibility(editing) {
                        val clean = UserPrefs.sanitizeNickname(editName)
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = editName,
                                onValueChange = { if (it.length <= 12 && !it.contains('|')) editName = it },
                                label = { Text("Takma ad") },
                                supportingText = { Text(if (clean != editName.trim() && clean.isNotEmpty()) "Ağda: $clean" else "${clean.length}/12") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(enabled = clean.isNotEmpty(), onClick = {
                                scope.launch {
                                    networksVm.repository.updateNickname(clean)
                                    editing = false
                                    if (connected != null) networksVm.sendHello()
                                }
                            }) { Text("Kaydet") }
                        }
                    }
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (shared != null) {
                            QrCode(content = IdentityCode.toQr(shared), size = 216.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                shared.place ?: shortName(shared.cardId),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                "Kart ${shared.cardId}" + (LocationUtil.format(shared.lat, shared.lon)?.let { " · $it" } ?: " · konum yok"),
                                style = CodeStyle.merge(MaterialTheme.typography.bodySmall),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (connected == null) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "Şu an bağlı değilsin: son bağlandığın kart paylaşılıyor. Mesajlar orada seni bekler.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        } else {
                            Text(
                                "QR kodun, bir karta ilk bağlandığında oluşur.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    enabled = identityText != null,
                    onClick = {
                        clipboard.setText(AnnotatedString(identityText ?: ""))
                        copied = true
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (copied) "Kopyalandı" else "Kopyala")
                }
                Button(
                    enabled = identityText != null,
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            putExtra(Intent.EXTRA_TEXT, identityText)
                            type = "text/plain"
                        }
                        context.startActivity(Intent.createChooser(send, null))
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Paylaş")
                }
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider()
            // Rehber: açıksa adın ağdaki rehbere yazılır; seni adınla arayan biri tanışma isteği
            // yollayabilir. Kartın ve tam yerin sadece kabul ettiğin kişiye verilir.
            ListItem(
                headlineContent = { Text("Adımla bulunabilirim") },
                supportingContent = {
                    Text("Adını bilen biri sana tanışma isteği yollayabilir. Aramada sadece yaklaşık bölgen (~1 km) görünür.")
                },
                trailingContent = { Switch(checked = dirVisible, onCheckedChange = { networksVm.setDirectoryVisible(it) }) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.padding(horizontal = 0.dp)
            )
        }
    }
}
