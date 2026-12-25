package com.example.lorameshapp.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.ble.BleConnectionManager
import com.example.lorameshapp.ble.SendEvent
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.db.MessageStatus
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.ui.components.LineBadge
import com.example.lorameshapp.ui.components.RouteTrack
import com.example.lorameshapp.ui.components.statusLook
import com.example.lorameshapp.ui.theme.MeshTheme
import com.example.lorameshapp.ui.theme.NumberStyle
import com.example.lorameshapp.util.LocationUtil
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val MAX_TEXT = BleConnectionManager.MAX_TEXT_LEN

private sealed class ChatRow {
    data class Day(val label: String) : ChatRow()
    data class Msg(val m: MessageEntity) : ChatRow()
}

private fun dayLabel(t: Long): String {
    val now = Calendar.getInstance()
    val d = Calendar.getInstance().apply { timeInMillis = t }
    val sameYear = now.get(Calendar.YEAR) == d.get(Calendar.YEAR)
    return when {
        sameYear && now.get(Calendar.DAY_OF_YEAR) == d.get(Calendar.DAY_OF_YEAR) -> "Bugün"
        sameYear && now.get(Calendar.DAY_OF_YEAR) - d.get(Calendar.DAY_OF_YEAR) == 1 -> "Dün"
        else -> SimpleDateFormat("d MMMM yyyy", Locale("tr")).format(Date(t))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatDetailScreen(
    peerUserId: String,
    networksVm: NetworksViewModel,
    onBack: () -> Unit
) {
    val messages by networksVm.repository.getMessagesForUserFlow(peerUserId).collectAsState(initial = emptyList())
    val contact by networksVm.repository.getContactFlow(peerUserId).collectAsState(initial = null)
    val cards by networksVm.repository.cardsFlow.collectAsState(initial = emptyList())
    val connectionState by networksVm.connectionState.collectAsState()
    val inForeground by networksVm.repository.appInForeground.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val conn = connectionState as? ConnectionState.Connected

    DisposableEffect(peerUserId) {
        networksVm.repository.activeChatPeer.value = peerUserId
        onDispose { networksVm.repository.activeChatPeer.value = null }
    }
    // Ekran görünürken gelen (ya da uygulama arka plandayken gelmiş) mesajlar okundu sayılır.
    // Eskiden sadece sohbet ilk açılınca işaretleniyordu: arka plandan dönünce rozet kalıyordu.
    val unreadHere = messages.count { !it.fromMe && !it.isRead }
    LaunchedEffect(peerUserId, unreadHere, inForeground) {
        if (inForeground) {
            networksVm.repository.markChatAsRead(peerUserId)
            NotificationManagerCompat.from(context).cancel(peerUserId.hashCode())
        }
    }

    // Hata olayları (kart reddetti, yazılamadı, zaman aşımı) sessiz kalmasın
    LaunchedEffect(Unit) {
        networksVm.sendEvents.collect { e ->
            when (e) {
                is SendEvent.Error -> snackbar.showSnackbar("Gönderilemedi: ${e.message}")
                is SendEvent.Timeout -> snackbar.showSnackbar("Bir mesaj ulaşmadı. Kırmızı hattaki “Tekrar dene”ye dokun.")
                else -> {}
            }
        }
    }

    val rows = remember(messages) {
        val out = mutableListOf<ChatRow>()
        var last: String? = null
        for (m in messages) {
            val d = dayLabel(m.time)
            if (d != last) { out.add(ChatRow.Day(d)); last = d }
            out.add(ChatRow.Msg(m))
        }
        out
    }
    val listState = rememberLazyListState()
    LaunchedEffect(rows.size) { if (rows.isNotEmpty()) listState.animateScrollToItem(rows.size - 1) }

    val peerName = contact?.name ?: shortName(peerUserId)
    // Kişinin güncel kartı (ACK ile taşınma öğrenilir). Bilinmiyorsa mesaj gönderilemez:
    // eskiden kendi kartımıza yollanıyordu.
    val peerCardId = contact?.cardId?.takeIf { it.isNotBlank() }
        ?: messages.lastOrNull { it.peerCardId.isNotBlank() }?.peerCardId
    val peerPlace = peerCardId?.let { id -> cards.firstOrNull { it.cardId == id }?.label }
    val dist = LocationUtil.distanceM(conn?.lat, conn?.lon, contact?.cardLat, contact?.cardLon)
    val subtitle = listOfNotNull(
        peerPlace ?: peerCardId?.let { shortName(it) },
        dist?.let { "~${LocationUtil.formatDistance(it)}" },
        contact?.lastHops?.takeIf { it > 0 }?.let { "son yol $it atlama" }
    ).joinToString(" · ").ifEmpty { "Kartı bilinmiyor" }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Geri") }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LineBadge(peerName, peerUserId, size = 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(peerName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                subtitle,
                                style = NumberStyle.merge(MaterialTheme.typography.bodySmall),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            MessageInput(
                connected = conn != null,
                cardKnown = peerCardId != null,
                onSend = { text -> peerCardId?.let { networksVm.sendMessage(it, peerUserId, text) } }
            )
        }
    ) { inner ->
        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(inner).padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LineBadge(peerName, peerUserId, size = 64.dp)
                    Spacer(Modifier.height(16.dp))
                    Text("$peerName ile ilk mesajın", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Mesajlar en fazla $MAX_TEXT karakter. Kısa yaz: her mesaj kartlar arasında radyo süresi harcar.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(inner),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(rows, key = { r -> if (r is ChatRow.Msg) "m${r.m.localId}" else "d${(r as ChatRow.Day).label}" }) { r ->
                    when (r) {
                        is ChatRow.Day -> DayChip(r.label, Modifier.animateItem())
                        is ChatRow.Msg -> MessageBubble(
                            msg = r.m,
                            onRetry = { networksVm.resendMessage(r.m) },
                            canRetry = conn != null,
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayChip(label: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun MessageBubble(msg: MessageEntity, onRetry: () -> Unit, canRetry: Boolean, modifier: Modifier = Modifier) {
    val mine = msg.fromMe
    val c = MeshTheme.colors
    val time = SimpleDateFormat("HH:mm", Locale("tr")).format(Date(msg.time))
    val shape = RoundedCornerShape(
        topStart = 18.dp, topEnd = 18.dp,
        bottomStart = if (mine) 18.dp else 6.dp,
        bottomEnd = if (mine) 6.dp else 18.dp
    )
    // Yeni gelen balon aşağıdan yükselir (listeye ilk girişte bir kez)
    val appear = remember { mutableStateOf(System.currentTimeMillis() - msg.time < 3000) }
    Column(
        modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start
    ) {
        AnimatedVisibility(
            visible = true,
            enter = if (appear.value) slideInVertically(tween(260)) { it / 3 } + fadeIn(tween(200)) + scaleIn(tween(260), initialScale = 0.96f) else fadeIn(tween(0))
        ) {
            Column(
                Modifier
                    .widthIn(max = 300.dp)
                    .background(if (mine) c.myBubble else c.theirBubble, shape)
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text(msg.text, style = MaterialTheme.typography.bodyLarge, color = if (mine) c.onMyBubble else c.onTheirBubble)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (mine) time
                    else listOfNotNull(
                        if (msg.hops == 0) "doğrudan" else "${msg.hops} atlama",
                        msg.relayCardId?.let { "${shortName(it)} üzerinden" },
                        time
                    ).joinToString(" · "),
                    style = NumberStyle.merge(MaterialTheme.typography.labelSmall),
                    color = (if (mine) c.onMyBubble else c.onTheirBubble).copy(alpha = 0.72f),
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
        if (mine) {
            // İmza: mesajın hattı. Durum değiştikçe hat akar.
            val look = statusLook(msg.status)
            Row(
                Modifier.padding(top = 4.dp, end = 4.dp).animateContentSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RouteTrack(msg.status)
                Spacer(Modifier.width(8.dp))
                Text(
                    look.label + (if (msg.hops > 0 && msg.status != MessageStatus.FAILED) " · ${msg.hops} atlama" else ""),
                    style = NumberStyle.merge(MaterialTheme.typography.labelMedium),
                    color = look.color
                )
                if (msg.status == MessageStatus.FAILED) {
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = onRetry,
                        enabled = canRetry,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (canRetry) "Tekrar dene" else "Bağlanınca dene")
                    }
                }
            }
        }
    }
}

@Composable
fun MessageInput(connected: Boolean, cardKnown: Boolean, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    // Karta giden metin sadeleştirilmiş hali: sınır onun üzerinden sayılır
    val normalized = remember(text) { BleConnectionManager.normalizeText(text, Int.MAX_VALUE) }
    val count = normalized.length
    val over = count > MAX_TEXT
    val simplified = text.isNotBlank() && text.trim() != normalized
    val enabled = connected && cardKnown
    val canSend = enabled && normalized.isNotEmpty() && !over

    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = enabled,
                    placeholder = {
                        Text(
                            when {
                                !connected -> "Yazmak için bir karta bağlan"
                                !cardKnown -> "Kişinin kartı bilinmiyor"
                                else -> "Mesaj"
                            }
                        )
                    },
                    isError = over,
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        disabledContainerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = { if (canSend) { onSend(text.trim()); text = "" } },
                    enabled = canSend,
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder")
                }
            }
            AnimatedVisibility(text.isNotEmpty()) {
                Text(
                    "$count/$MAX_TEXT" + if (simplified) " · Türkçe harfler sadeleştirilir (ş→s)" else "",
                    style = NumberStyle.merge(MaterialTheme.typography.labelSmall),
                    color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp)
                )
            }
        }
    }
}
