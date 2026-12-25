package com.example.lorameshapp.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.CellTower
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.data.UserPrefs
import com.example.lorameshapp.data.db.ContactEntity
import com.example.lorameshapp.data.db.IntroEntity
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.ui.components.EmptyState
import com.example.lorameshapp.ui.components.LineBadge
import com.example.lorameshapp.ui.components.StatusIcon
import com.example.lorameshapp.ui.theme.CodeStyle
import com.example.lorameshapp.ui.theme.NumberStyle
import com.example.lorameshapp.util.DirHit
import com.example.lorameshapp.util.Directory
import com.example.lorameshapp.util.IdentityCode
import com.example.lorameshapp.util.LocationUtil
import com.example.lorameshapp.util.SharedIdentity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class ConversationItemState(
    val peerUserId: String,
    val peerName: String,
    val lastMessage: MessageEntity?,     // null: kişi eklendi, henüz mesaj yok
    val unreadCount: Int,
    val viaCardId: String,
    val sortTime: Long
)

@Composable
fun ChatListScreen(
    networksVm: NetworksViewModel,
    onOpenChat: (peerUserId: String) -> Unit,
    onNavigateToNetworks: () -> Unit
) {
    val messages by networksVm.repository.messagesFlow.collectAsState(initial = emptyList())
    val contacts by networksVm.repository.contactsFlow.collectAsState(initial = emptyList())
    val connectionState by networksVm.connectionState.collectAsState()
    val intros by networksVm.pendingIntros.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val expandedFab by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }

    var showNewChat by remember { mutableStateOf(false) }
    val myConn = connectionState as? ConnectionState.Connected

    // Sohbetler + henüz mesaj atılmamış kişiler (eskiden QR ile eklenen kişi mesaj atılmadan
    // listeden kayboluyordu)
    val conversations = remember(messages, contacts) {
        val byPeer = messages.groupBy { it.peerUserId }
        val withMsgs = byPeer.map { (peerId, msgs) ->
            val last = msgs.maxBy { it.time }
            val contact = contacts.find { it.userId == peerId }
            ConversationItemState(
                peerUserId = peerId,
                peerName = contact?.name ?: shortName(peerId),
                lastMessage = last,
                unreadCount = msgs.count { !it.fromMe && !it.isRead },
                viaCardId = contact?.cardId ?: last.peerCardId,
                sortTime = last.time
            )
        }
        val noMsgs = contacts.filter { it.userId !in byPeer }.map {
            ConversationItemState(it.userId, it.name, null, 0, it.cardId, it.lastSeen)
        }
        (withMsgs + noMsgs).sortedByDescending { it.sortTime }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            if (connectionState is ConnectionState.Disconnected) {
                item(key = "offline") {
                    OfflineCard(onNavigateToNetworks, Modifier.animateItem())
                }
            }
            items(intros, key = { "intro-${it.fromUserId}" }) { intro ->
                IntroRequestCard(
                    intro = intro,
                    myLat = myConn?.lat, myLon = myConn?.lon,
                    canAccept = myConn != null,
                    onAccept = {
                        scope.launch {
                            networksVm.acceptIntro(intro, "Merhaba, istegini kabul ettim")
                            onOpenChat(intro.fromUserId)
                        }
                    },
                    onReject = { scope.launch { networksVm.rejectIntro(intro) } },
                    modifier = Modifier.animateItem()
                )
            }
            if (conversations.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = "Henüz sohbet yok",
                        body = "Mesajın kartından kalkar, ara kartlardan aktarılır ve alıcının kartına iner. " +
                            "Başlamak için karşındakinin QR kodunu okut ya da onu adıyla ara.",
                        stops = listOf("Sen", "Kartın", "Ara kartlar", "Alıcı"),
                        modifier = Modifier.fillMaxWidth().padding(top = 32.dp).animateItem()
                    ) {
                        Button(onClick = { showNewChat = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Outlined.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Kişi ekle")
                        }
                    }
                }
            } else {
                items(conversations, key = { it.peerUserId }) { item ->
                    ConversationRow(item = item, onClick = { onOpenChat(item.peerUserId) }, modifier = Modifier.animateItem())
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { showNewChat = true },
            expanded = expandedFab,
            icon = { Icon(Icons.Outlined.PersonAdd, contentDescription = null) },
            text = { Text("Yeni sohbet") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        )
    }

    if (showNewChat) {
        NewChatSheet(
            networksVm = networksVm,
            onDismiss = { showNewChat = false },
            onStartChat = { peer ->
                showNewChat = false
                onOpenChat(peer)
            }
        )
    }
}

@Composable
private fun OfflineCard(onNavigateToNetworks: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onNavigateToNetworks,
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CellTower, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Bir karta bağlı değilsin", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(
                    "Mesajlar karta bağlanınca gider. Gelen mesajları kartın saklıyor.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("Bağlan", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun IntroRequestCard(
    intro: IntroEntity,
    myLat: Double?, myLon: Double?,
    canAccept: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dist = LocationUtil.distanceM(myLat, myLon, intro.lat, intro.lon)
    OutlinedCard(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineBadge(intro.name, intro.fromUserId, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("${intro.name} seninle tanışmak istiyor", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "#${intro.fromUserId.takeLast(4)}" + (dist?.let { " · yaklaşık ${LocationUtil.formatDistance(it)} uzakta" } ?: ""),
                        style = NumberStyle.merge(MaterialTheme.typography.bodySmall),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (intro.text.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text("“${intro.text}”", style = MaterialTheme.typography.bodyLarge)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onAccept, enabled = canAccept) { Text("Kabul et") }
                OutlinedButton(onClick = onReject) { Text("Reddet") }
            }
            if (!canAccept) {
                Spacer(Modifier.height(6.dp))
                Text("Kabul etmek için bir karta bağlan", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

private fun timeLabel(t: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = t }
    val tr = Locale("tr")
    return when {
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR) ->
            SimpleDateFormat("HH:mm", tr).format(Date(t))
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) - then.get(Calendar.DAY_OF_YEAR) == 1 -> "Dün"
        else -> SimpleDateFormat("d MMM", tr).format(Date(t))
    }
}

@Composable
fun ConversationRow(item: ConversationItemState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val last = item.lastMessage
    val unread = item.unreadCount > 0
    ListItem(
        modifier = modifier.clickable(onClick = onClick),
        leadingContent = { LineBadge(item.peerName, item.peerUserId, size = 48.dp) },
        headlineContent = {
            Text(
                item.peerName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (last != null && last.fromMe) {
                    StatusIcon(last.status)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    last?.text ?: "Henüz mesaj yok · ${shortName(item.viaCardId)}",
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    timeLabel(item.sortTime),
                    style = NumberStyle.merge(MaterialTheme.typography.labelSmall),
                    color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                if (unread) {
                    Badge(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                        Text("${item.unreadCount}", style = NumberStyle)
                    }
                } else {
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    )
}

// ---------------------------------------------------------------- yeni sohbet paneli

private enum class NewChatMode { MENU, MANUAL, SEARCH }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewChatSheet(
    networksVm: NetworksViewModel,
    onDismiss: () -> Unit,
    onStartChat: (peerUserId: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var mode by remember { mutableStateOf(NewChatMode.MENU) }
    var prefill by remember { mutableStateOf<SharedIdentity?>(null) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    // Kamera ekranı (izni kütüphane kendisi ister). Okunan metin kimlik değilse uyarır.
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents ?: return@rememberLauncherForActivityResult
        val id = IdentityCode.parse(contents)
        if (id != null) {
            prefill = id
            mode = NewChatMode.MANUAL
        } else {
            Toast.makeText(context, "Bu QR bir LoRa Mesh kimliği değil", Toast.LENGTH_LONG).show()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                val forward = targetState.ordinal > initialState.ordinal || initialState == NewChatMode.MENU
                (slideInHorizontally(tween(300)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(tween(300)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(150)))
            },
            label = "newChatMode"
        ) { m ->
            when (m) {
                NewChatMode.MENU -> NewChatMenu(
                    onScan = {
                        scanLauncher.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("Karşındakinin Kimlik kartım ekranındaki QR kodu okut")
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                        )
                    },
                    onPaste = {
                        val id = IdentityCode.parse(clipboard.getText()?.text ?: "")
                        if (id != null) {
                            prefill = id
                            mode = NewChatMode.MANUAL
                        } else {
                            Toast.makeText(context, "Panoda kimlik bulunamadı", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onSearch = { mode = NewChatMode.SEARCH },
                    onManual = { prefill = null; mode = NewChatMode.MANUAL }
                )
                NewChatMode.MANUAL -> ManualEntry(
                    networksVm = networksVm,
                    prefill = prefill,
                    onBack = { mode = NewChatMode.MENU },
                    onStartChat = onStartChat
                )
                NewChatMode.SEARCH -> NameSearch(networksVm = networksVm, onBack = { mode = NewChatMode.MENU })
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, onBack: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = if (onBack != null) 4.dp else 24.dp, end = 24.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Geri") }
        }
        Text(title, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun NewChatMenu(onScan: () -> Unit, onPaste: () -> Unit, onSearch: () -> Unit, onManual: () -> Unit) {
    val sheetRow = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
    Column(Modifier.padding(bottom = 24.dp)) {
        SheetHeader("Yeni sohbet")
        Text(
            "Karşındakinin kimliği, mesajın hangi karta ve hangi yöne gideceğini söyler.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp)
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onScan,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 56.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text("QR kodunu okut", style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(8.dp))
        ListItem(
            modifier = Modifier.clickable(onClick = onPaste).padding(horizontal = 8.dp),
            colors = sheetRow,
            leadingContent = { Icon(Icons.Outlined.ContentPaste, contentDescription = null) },
            headlineContent = { Text("Kopyalanan kimliği yapıştır") },
            supportingContent = { Text("QR okutulamıyorsa karşındaki kimliğini kopyalayıp göndersin") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onSearch).padding(horizontal = 8.dp),
            colors = sheetRow,
            leadingContent = { Icon(Icons.Outlined.PersonSearch, contentDescription = null) },
            headlineContent = { Text("Adıyla ara") },
            supportingContent = { Text("Kimliği yoksa ağdaki rehbere sor; o kabul ederse tanışırsınız") }
        )
        ListItem(
            modifier = Modifier.clickable(onClick = onManual).padding(horizontal = 8.dp),
            colors = sheetRow,
            leadingContent = { Icon(Icons.Outlined.EditNote, contentDescription = null) },
            headlineContent = { Text("Elle gir") },
            supportingContent = { Text("Kart ve kişi kimliğini yaz") }
        )
    }
}

@Composable
private fun ManualEntry(
    networksVm: NetworksViewModel,
    prefill: SharedIdentity?,
    onBack: () -> Unit,
    onStartChat: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val connectionState by networksVm.connectionState.collectAsState()
    var cardId by remember(prefill) { mutableStateOf(prefill?.cardId ?: "") }
    var userId by remember(prefill) { mutableStateOf(prefill?.userId ?: "") }
    var name by remember(prefill) { mutableStateOf(prefill?.name ?: "") }
    var loc by remember(prefill) { mutableStateOf(LocationUtil.format(prefill?.lat, prefill?.lon) ?: "") }
    val place = prefill?.place
    val parsedLoc = remember(loc) { LocationUtil.parseLatLon(loc) }
    val locInvalid = loc.isNotBlank() && parsedLoc == null
    val hex = Regex("[0-9A-F]*")
    val valid = cardId.length == 12 && userId.length == 8 && !locInvalid

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp).imePadding()
    ) {
        SheetHeader(if (prefill != null) "Kimlik okundu" else "Elle gir", onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (prefill != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LineBadge(prefill.name ?: prefill.userId, prefill.userId, size = 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(prefill.name ?: shortName(prefill.userId), style = MaterialTheme.typography.titleLarge)
                        Text(
                            place ?: "Yer adı yok · ${shortName(prefill.cardId)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 12) name = it },
                label = { Text("Ad (isteğe bağlı)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = cardId,
                onValueChange = { v -> v.uppercase().take(12).let { if (hex.matches(it)) cardId = it } },
                label = { Text("Kart kimliği") },
                supportingText = { Text("12 hane, ör. F024F99182C0") },
                textStyle = CodeStyle,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = userId,
                onValueChange = { v -> v.uppercase().take(8).let { if (hex.matches(it)) userId = it } },
                label = { Text("Kişi kimliği") },
                supportingText = { Text("8 hane, ör. 7A3F91C2") },
                textStyle = CodeStyle,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = loc,
                onValueChange = { loc = it.take(32) },
                label = { Text("Kartın konumu (isteğe bağlı)") },
                placeholder = { Text("38.355400, 38.309500") },
                supportingText = {
                    Text(if (locInvalid) "Biçim: enlem, boylam" else "Biliniyorsa mesaj doğrudan o yöne gider; yoksa her yöne yayılır")
                },
                isError = locInvalid,
                textStyle = CodeStyle,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Button(
                enabled = valid,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                onClick = {
                    scope.launch {
                        val me = networksVm.repository.userDataFlow.firstOrNull()?.userId ?: ""
                        val myCard = (connectionState as? ConnectionState.Connected)?.meshId ?: ""
                        if (userId == me && cardId == myCard) {
                            Toast.makeText(context, "Bu senin kendi kimliğin", Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        // Konum girilmediyse o kartın bildiğimiz konumu kullanılır (varsa)
                        val known = networksVm.repository.getCardById(cardId)
                        place?.let { networksVm.repository.setCardLabel(cardId, it) }
                        networksVm.repository.saveContact(
                            ContactEntity(
                                userId = userId,
                                name = name.trim().ifEmpty { shortName(userId) },
                                cardId = cardId,
                                lastSeen = System.currentTimeMillis(),
                                cardLat = parsedLoc?.first ?: known?.lat,
                                cardLon = parsedLoc?.second ?: known?.lon
                            )
                        )
                        onStartChat(userId)
                    }
                }
            ) { Text("Sohbeti aç") }
        }
    }
}

// Rehberde adla arama. Sonuçta kişinin kartı ve tam yeri yok (sadece ~1 km'lik bölge):
// kişiye ancak tanışma isteği yollanır; kabul ederse ondan mesaj gelir ve sohbet açılır.
private const val DIR_REPLICAS = 2          // kartın rehberi iki noktaya yazıyor: en fazla iki cevap
private const val DIR_WAIT_MS = 75_000L   // şehrin öbür ucundaki rehber kartına gidiş-dönüş ~1 dk

@Composable
private fun NameSearch(networksVm: NetworksViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connectionState by networksVm.connectionState.collectAsState()
    val conn = connectionState as? ConnectionState.Connected
    val userData by networksVm.repository.userDataFlow.collectAsState(initial = null)
    val myId = userData?.userId

    var query by remember { mutableStateOf("") }
    var searchSeq by remember { mutableIntStateOf(0) }
    var searchedName by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var answered by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val hits = remember { mutableStateMapOf<String, DirHit>() }
    var requestFor by remember { mutableStateOf<DirHit?>(null) }
    val sent = remember { mutableStateListOf<String>() }

    // Önce sonuçları dinlemeye başla, sonra soruyu yolla. Bulunanlar geldikçe listede görünür.
    // "0 kişi" cevabına güvenilmez: kaydı tutmayan yakın bir kart da cevap verebilir, asıl rehber
    // kartının cevabı sonra gelir. Bu yüzden kişi bulunduysa iki cevap gelince, bulunmadıysa
    // ancak süre dolunca bekleme biter.
    LaunchedEffect(searchSeq) {
        if (searchSeq == 0) return@LaunchedEffect
        val q = Directory.norm(UserPrefs.sanitizeNickname(query))
        searchedName = q
        hits.clear(); error = null; answered = 0; searching = true
        coroutineScope {
            val listen = launch {
                withTimeoutOrNull(DIR_WAIT_MS) {
                    networksVm.dirResults.filter { it.first == q }.takeWhile { (_, list) ->
                        answered++
                        for (h in list) {
                            if (h.userId == myId) continue
                            val old = hits[h.userId]
                            if (old == null || h.ageHours < old.ageHours) hits[h.userId] = h
                        }
                        !(hits.isNotEmpty() && answered >= DIR_REPLICAS)
                    }.collect { }
                }
            }
            val e = networksVm.findByName(query)
            if (e != null) { error = e; listen.cancel() }
            listen.join()
        }
        searching = false
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp).imePadding()) {
        SheetHeader("Adıyla ara", onBack)
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Sadece \"Adımla bulunabilirim\"i açmış kişiler bulunur. Aynı adda birden çok kişi çıkabilir: " +
                    "uzaklığa bakıp istek yolla, doğru kişi kabul eder.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(12) },
                    label = { Text("Takma ad") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { searchSeq++ },
                    enabled = conn != null && !searching && Directory.norm(UserPrefs.sanitizeNickname(query)).isNotEmpty(),
                    modifier = Modifier.heightIn(min = 52.dp)
                ) { Text("Ara") }
            }
            if (conn == null) Text("Aramak için bir karta bağlan", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            AnimatedVisibility(searching, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Rehber kartlarına soruluyor · $answered cevap geldi (şehrin öbür ucunda 1 dakikayı bulabilir)",
                        style = NumberStyle.merge(MaterialTheme.typography.bodySmall),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (!searching && searchSeq > 0 && error == null && hits.isEmpty()) {
                Text(
                    if (answered == 0) "Rehber kartlarından cevap gelmedi. Biraz sonra yeniden dene."
                    else "'$searchedName' adıyla kimse bulunamadı.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            for (h in hits.values.sortedBy { it.ageHours }) {
                val dist = LocationUtil.distanceM(conn?.lat, conn?.lon, h.lat, h.lon)
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        LineBadge(searchedName, h.userId, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("$searchedName · #${h.userId.takeLast(4)}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                listOfNotNull(
                                    dist?.let { "yaklaşık ${LocationUtil.formatDistance(it)} uzakta" },
                                    if (h.ageHours < 1) "az önce kaydoldu" else "${h.ageHours} sa önce kaydoldu"
                                ).joinToString(" · "),
                                style = NumberStyle.merge(MaterialTheme.typography.bodySmall),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (h.userId in sent) {
                            Text("İstek gitti", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        } else {
                            TextButton(onClick = { requestFor = h }) { Text("İstek yolla") }
                        }
                    }
                }
            }
        }
    }

    requestFor?.let { target ->
        var msg by remember(target) { mutableStateOf("Merhaba, ben ${userData?.nickname ?: ""}".trim()) }
        var busy by remember(target) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) requestFor = null },
            title = { Text("Tanışma isteği") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "$searchedName #${target.userId.takeLast(4)} kişisine gider. Kabul ederse ondan gelen mesajla sohbet açılır.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = msg,
                        onValueChange = { msg = it.take(47) },
                        label = { Text("Kim olduğunu yaz") },
                        supportingText = { Text("${msg.length}/47", style = NumberStyle) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val e = networksVm.sendIntro(target.userId, searchedName, msg)
                        busy = false
                        if (e == null) {
                            sent.add(target.userId)
                            requestFor = null
                            Toast.makeText(context, "İstek yollandı. Kabul ederse mesajı Sohbetler'de görünür.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, e, Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text("Yolla") }
            },
            dismissButton = { TextButton(onClick = { requestFor = null }, enabled = !busy) { Text("Vazgeç") } }
        )
    }
}
