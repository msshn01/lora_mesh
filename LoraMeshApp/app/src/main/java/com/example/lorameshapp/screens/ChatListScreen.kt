package com.example.lorameshapp.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.QrCodeScanner
import com.example.lorameshapp.util.IdentityCode
import com.example.lorameshapp.util.DirHit
import com.example.lorameshapp.util.Directory
import com.example.lorameshapp.data.UserPrefs
import com.example.lorameshapp.data.db.IntroEntity
import androidx.compose.material.icons.filled.Search
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import com.example.lorameshapp.util.SharedIdentity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.data.db.CardEntity
import com.example.lorameshapp.data.db.ContactEntity
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.db.MessageStatus
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.util.LocationUtil
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConversationItemState(
    val peerUserId: String,
    val peerName: String,
    val lastMessage: MessageEntity,
    val unreadCount: Int,
    val viaCardId: String
)

@Composable
fun ChatListScreen(
    networksVm: NetworksViewModel,
    onOpenChat: (peerUserId: String) -> Unit,
    onNavigateToNetworks: () -> Unit
) {
    val messages by networksVm.repository.messagesFlow.collectAsState(initial = emptyList())
    val contacts by networksVm.repository.contactsFlow.collectAsState(initial = emptyList())
    val cards by networksVm.repository.cardsFlow.collectAsState(initial = emptyList())
    val connectionState by networksVm.connectionState.collectAsState()
    val intros by networksVm.pendingIntros.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()

    var showNewChatDialog by remember { mutableStateOf(false) }

    val conversations = remember(messages, contacts) {
        messages
            .groupBy { it.peerUserId }
            .map { (peerId, msgs) ->
                val lastMsg = msgs.maxBy { it.time }
                val contact = contacts.find { it.userId == peerId }
                val unread = msgs.count { !it.fromMe && !it.isRead }
                ConversationItemState(
                    peerUserId = peerId,
                    peerName = contact?.name ?: shortName(peerId),
                    lastMessage = lastMsg,
                    unreadCount = unread,
                    viaCardId = contact?.cardId ?: lastMsg.peerCardId
                )
            }
            .sortedByDescending { it.lastMessage.time }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (connectionState is ConnectionState.Disconnected) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onNavigateToNetworks)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Bir karta bağlanın (Dokunup Ağlar'a gidin)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // Rehberden gelen tanışma istekleri: kabul edilirse kişi eklenir ve ona mesaj gider
            val myConn = connectionState as? ConnectionState.Connected
            for (intro in intros) {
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
                    onReject = { scope.launch { networksVm.rejectIntro(intro) } }
                )
            }

            if (conversations.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Henüz sohbet yok. Yeni sohbet başlatmak için '+' butonuna basın.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(32.dp)
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(conversations, key = { it.peerUserId }) { item ->
                        ConversationRow(
                            item = item,
                            onClick = { onOpenChat(item.peerUserId) }
                        )
                        HorizontalDivider(Modifier.padding(start = 76.dp))
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showNewChatDialog = true },
            containerColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "Yeni Sohbet")
        }
    }

    if (showNewChatDialog) {
        NewChatDialog(
            cards = cards,
            networksVm = networksVm,
            onDismiss = { showNewChatDialog = false },
            onStartChat = { peerUserId ->
                showNewChatDialog = false
                onOpenChat(peerUserId)
            }
        )
    }
}

@Composable
private fun IntroRequestCard(
    intro: IntroEntity,
    myLat: Double?, myLon: Double?,
    canAccept: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    val dist = LocationUtil.distanceM(myLat, myLon, intro.lat, intro.lon)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("${intro.name} seninle tanışmak istiyor", fontWeight = FontWeight.Bold)
            Text(
                "#${intro.fromUserId.takeLast(4)}" + (dist?.let { " · ~${LocationUtil.formatDistance(it)} uzakta" } ?: ""),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (intro.text.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text("“${intro.text}”", fontSize = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAccept, enabled = canAccept) { Text("Kabul Et") }
                OutlinedButton(onClick = onReject) { Text("Reddet") }
            }
            if (!canAccept) {
                Text("Kabul etmek için bir karta bağlanın", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun ConversationRow(item: ConversationItemState, onClick: () -> Unit) {
    val last = item.lastMessage
    val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(last.time))

    val statusPrefix = if (last.fromMe) {
        when (last.status) {
            MessageStatus.SENDING -> "🕒 "
            MessageStatus.SENT -> "✓ "
            MessageStatus.STORED -> "✓✓ "
            MessageStatus.DELIVERED -> "✓✓ "
            MessageStatus.FAILED -> "❗ "
        }
    } else ""

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PeerAvatar(name = item.peerName, userId = item.peerUserId, size = 52)

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = item.peerName,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = statusPrefix + last.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp
            )
        }

        Spacer(Modifier.width(8.dp))

        Column(horizontalAlignment = Alignment.End) {
            Text(timeStr, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.unreadCount > 0) {
                Spacer(Modifier.height(4.dp))
                Badge(containerColor = MaterialTheme.colorScheme.primary) {
                    Text("${item.unreadCount}", color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}

@Composable
fun NewChatDialog(
    cards: List<CardEntity>,
    networksVm: NetworksViewModel,
    onDismiss: () -> Unit,
    onStartChat: (peerUserId: String) -> Unit
) {
    var cardIdInput by remember { mutableStateOf("") }
    var userIdInput by remember { mutableStateOf("") }
    var nameInput by remember { mutableStateOf("") }
    var locInput by remember { mutableStateOf("") }   // "enlem, boylam" (opsiyonel)
    var placeInput by remember { mutableStateOf<String?>(null) }   // QR/metindeki kart yer adı
    var showNameSearch by remember { mutableStateOf(false) }
    val parsedLoc = remember(locInput) { LocationUtil.parseLatLon(locInput) }
    val locInvalid = locInput.isNotBlank() && parsedLoc == null
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connectionState by networksVm.connectionState.collectAsState()

    // QR'dan ya da panodan okunan kimliği alanlara yazar
    fun fill(id: SharedIdentity) {
        cardIdInput = id.cardId
        userIdInput = id.userId
        id.name?.let { nameInput = it }
        locInput = LocationUtil.format(id.lat, id.lon) ?: ""
        placeInput = id.place
    }

    // Kamera ekranı (izni kütüphane kendisi ister). Okunan metin kimlik değilse uyarır.
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents ?: return@rememberLauncherForActivityResult   // vazgeçildi
        val id = IdentityCode.parse(contents)
        if (id != null) {
            fill(id)
            Toast.makeText(context, "${id.name ?: id.userId} okundu", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Bu QR bir LoRa Mesh kimliği değil", Toast.LENGTH_LONG).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Sohbet Başlat") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            scanLauncher.launch(
                                ScanOptions()
                                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    .setPrompt("Karşı tarafın Kimlik Kartım ekranındaki QR kodu okutun")
                                    .setBeepEnabled(false)
                                    .setOrientationLocked(false)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("QR Okut")
                    }
                    OutlinedButton(
                        onClick = {
                            val id = IdentityCode.parse(clipboardManager.getText()?.text ?: "")
                            if (id != null) fill(id)
                            else Toast.makeText(context, "Panoda kimlik bulunamadı", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Yapıştır")
                    }
                }
                Text(
                    "QR okutulamıyorsa karşı taraf kimliğini kopyalayıp size göndersin, buraya yapıştırın.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { showNameSearch = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Search, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Kimliği yok mu? Adla ara")
                }
                placeInput?.let {
                    Text("Kartın yeri: $it", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }

                OutlinedTextField(
                    value = cardIdInput,
                    onValueChange = { if (it.length <= 12) cardIdInput = it.uppercase() },
                    label = { Text("Kart ID (12 hex)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = userIdInput,
                    onValueChange = { if (it.length <= 8) userIdInput = it.uppercase() },
                    label = { Text("Kişi ID (8 hex)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { if (it.length <= 12) nameInput = it },
                    label = { Text("Takma Ad (Opsiyonel)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = locInput,
                    onValueChange = { locInput = it.take(32) },
                    label = { Text("Kart Konumu (Opsiyonel)") },
                    placeholder = { Text("41.015137, 28.979530") },
                    supportingText = {
                        Text(
                            if (locInvalid) "Biçim: enlem, boylam"
                            else "Bilinirse mesaj doğrudan o yöne gider; yoksa her yöne yayılır"
                        )
                    },
                    isError = locInvalid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanCard = cardIdInput.trim().uppercase()
                    val cleanUser = userIdInput.trim().uppercase()
                    val cleanName = nameInput.trim().ifEmpty { shortName(cleanUser) }

                    if (cleanCard.length == 12 && cleanUser.length == 8) {
                        scope.launch {
                            val myUserData = networksVm.repository.userDataFlow.firstOrNull()
                            val myUserId = myUserData?.userId ?: ""
                            val connectedCardId = (connectionState as? ConnectionState.Connected)?.meshId ?: ""

                            if (cleanUser == myUserId && cleanCard == connectedCardId) {
                                Toast.makeText(context, "Kendi kimliğinize ve bağlı olduğunuz karta mesaj atamazsınız!", Toast.LENGTH_SHORT).show()
                                return@launch
                            }

                            // Konum girilmediyse o kartın bildiğimiz konumu kullanılır (varsa)
                            val knownCard = networksVm.repository.getCardById(cleanCard)
                            placeInput?.let { networksVm.repository.setCardLabel(cleanCard, it) }
                            networksVm.repository.saveContact(
                                ContactEntity(
                                    userId = cleanUser,
                                    name = cleanName,
                                    cardId = cleanCard,
                                    lastSeen = System.currentTimeMillis(),
                                    cardLat = parsedLoc?.first ?: knownCard?.lat,
                                    cardLon = parsedLoc?.second ?: knownCard?.lon
                                )
                            )
                            onStartChat(cleanUser)
                        }
                    }
                },
                enabled = cardIdInput.length == 12 && userIdInput.length == 8 && !locInvalid
            ) {
                Text("Sohbet Aç")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("İptal") }
        }
    )

    if (showNameSearch) {
        NameSearchDialog(networksVm = networksVm, onDismiss = { showNameSearch = false })
    }
}

// Rehberde adla arama. Sonuçta kişinin kartı ve tam yeri yok (sadece ~1 km'lik bölge):
// kişiye ancak tanışma isteği yollanır; kabul ederse ondan mesaj gelir ve sohbet açılır.
@Composable
private fun NameSearchDialog(networksVm: NetworksViewModel, onDismiss: () -> Unit) {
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
    var error by remember { mutableStateOf<String?>(null) }
    val hits = remember { mutableStateMapOf<String, DirHit>() }
    var requestFor by remember { mutableStateOf<DirHit?>(null) }
    val sent = remember { mutableStateListOf<String>() }

    // Arama: önce sonuçları dinlemeye başla, sonra soruyu yolla. İki rehber noktasından
    // iki cevap gelebilir; kişi bazında birleştirilir. 45 sn sonra beklemeyi bırak.
    LaunchedEffect(searchSeq) {
        if (searchSeq == 0) return@LaunchedEffect
        val q = Directory.norm(UserPrefs.sanitizeNickname(query))
        searchedName = q
        hits.clear()
        error = null
        searching = true
        coroutineScope {
            val job = launch {
                networksVm.dirResults.filter { it.first == q }.collect { (_, list) ->
                    for (h in list) {
                        if (h.userId == myId) continue
                        val old = hits[h.userId]
                        if (old == null || h.ageHours < old.ageHours) hits[h.userId] = h
                    }
                }
            }
            val e = networksVm.findByName(query)
            if (e != null) error = e else delay(45_000)
            job.cancel()
        }
        searching = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adla Ara") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Sadece \"Adımla bulunabilirim\" seçeneğini açmış kişiler bulunur. Aynı adı kullanan " +
                        "birden çok kişi çıkabilir: yaklaşık uzaklığa bakıp istek yollayın, doğru kişi kabul eder.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        enabled = conn != null && !searching && Directory.norm(UserPrefs.sanitizeNickname(query)).isNotEmpty()
                    ) { Text("Ara") }
                }
                if (conn == null) Text("Aramak için bir karta bağlanın", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                if (searching) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        "Rehber kartlarına soruluyor… (uzak kartlarda 30-40 sn sürebilir)",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                if (!searching && searchSeq > 0 && error == null && hits.isEmpty()) {
                    Text("'$searchedName' adıyla kimse bulunamadı.", fontSize = 13.sp)
                }
                for (h in hits.values.sortedBy { it.ageHours }) {
                    val dist = LocationUtil.distanceM(conn?.lat, conn?.lon, h.lat, h.lon)
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("$searchedName · #${h.userId.takeLast(4)}", fontWeight = FontWeight.Bold)
                                Text(
                                    listOfNotNull(
                                        dist?.let { "~${LocationUtil.formatDistance(it)} uzakta" },
                                        if (h.ageHours < 1) "az önce kaydoldu" else "${h.ageHours} sa önce kaydoldu"
                                    ).joinToString(" · "),
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (h.userId in sent) {
                                Text("İstek gitti", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                            } else {
                                TextButton(onClick = { requestFor = h }) { Text("İstek Yolla") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Kapat") } }
    )

    requestFor?.let { target ->
        var msg by remember(target) { mutableStateOf("Merhaba, ben ${userData?.nickname ?: ""}".trim()) }
        var busy by remember(target) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) requestFor = null },
            title = { Text("Tanışma isteği") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "$searchedName #${target.userId.takeLast(4)} kişisine gider. Kabul ederse kartını " +
                            "öğrenirsiniz ve ondan gelen mesajla sohbet açılır.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = msg,
                        onValueChange = { msg = it.take(47) },
                        label = { Text("Kısa mesaj (kim olduğunuzu yazın)") },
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
            dismissButton = { TextButton(onClick = { requestFor = null }, enabled = !busy) { Text("İptal") } }
        )
    }
}

@Composable
fun PeerAvatar(name: String, userId: String, size: Int = 52) {
    val initial = name.trim().take(1).uppercase(Locale.ROOT).ifEmpty { "?" }
    val colorIndex = Math.abs(userId.hashCode()) % 5
    val avatarBg = when (colorIndex) {
        0 -> Color(0xFFE1F5FE)
        1 -> Color(0xFFF3E5F5)
        2 -> Color(0xFFE8F5E9)
        3 -> Color(0xFFFFF3E0)
        else -> Color(0xFFE0F7FA)
    }
    val avatarFg = when (colorIndex) {
        0 -> Color(0xFF0288D1)
        1 -> Color(0xFF7B1FA2)
        2 -> Color(0xFF388E3C)
        3 -> Color(0xFFF57C00)
        else -> Color(0xFF0097A7)
    }

    Box(
        modifier = Modifier
            .size(size.dp)
            .background(avatarBg, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            color = avatarFg,
            fontWeight = FontWeight.Bold,
            fontSize = (size / 2.5).sp
        )
    }
}
