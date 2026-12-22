package com.example.lorameshapp.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.ble.BleConnectionManager
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.db.MessageStatus
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_TEXT_BYTES = BleConnectionManager.MAX_TEXT_LEN

@Composable
fun ChatDetailScreen(
    peerUserId: String,
    networksVm: NetworksViewModel,
    onBack: () -> Unit
) {
    val messages by networksVm.repository.getMessagesForUserFlow(peerUserId).collectAsState(initial = emptyList())
    val contact by networksVm.repository.getContactFlow(peerUserId).collectAsState(initial = null)
    val connectionState by networksVm.connectionState.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    val isConnected = connectionState is ConnectionState.Connected
    val connectedCardId = (connectionState as? ConnectionState.Connected)?.meshId ?: ""

    LaunchedEffect(peerUserId) {
        networksVm.repository.markChatAsRead(peerUserId)
        androidx.core.app.NotificationManagerCompat.from(context).cancel(peerUserId.hashCode())
    }

    DisposableEffect(peerUserId) {
        networksVm.repository.activeChatPeer.value = peerUserId
        androidx.core.app.NotificationManagerCompat.from(context).cancel(peerUserId.hashCode())
        onDispose {
            networksVm.repository.activeChatPeer.value = null
            androidx.core.app.NotificationManagerCompat.from(context).cancel(peerUserId.hashCode())
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    val peerName = contact?.name ?: shortName(peerUserId)
    val peerCardId = contact?.cardId?.takeIf { it.isNotBlank() }
        ?: messages.firstOrNull { it.peerCardId.isNotBlank() }?.peerCardId
        ?: connectedCardId
        ?: "000000000000"

    val statusSubtitle = "${shortName(peerCardId)} · $peerUserId"

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri")
            }
            PeerAvatar(name = peerName, userId = peerUserId, size = 40)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(peerName, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(statusSubtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider()

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(messages, key = { i, m -> "${m.localId}-$i" }) { _, msg ->
                MessageBubble(
                    msg = msg,
                    // Aynı mesajı yeniden dener (eskiden sohbete yeni bir kopya ekliyordu)
                    onRetry = { networksVm.resendMessage(msg) }
                )
            }
        }

        MessageInput(
            isConnected = isConnected,
            onSend = { text ->
                networksVm.sendMessage(peerCardId, peerUserId, text)
            }
        )
    }
}

@Composable
fun MessageBubble(msg: MessageEntity, onRetry: () -> Unit = {}) {
    val isMine = msg.fromMe
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.time))
    val bg = if (isMine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (isMine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant

    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier
                .widthIn(max = 280.dp)
                .background(
                    bg,
                    RoundedCornerShape(
                        topStart = 16.dp, topEnd = 16.dp,
                        bottomStart = if (isMine) 16.dp else 4.dp,
                        bottomEnd = if (isMine) 4.dp else 16.dp
                    )
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(msg.text, color = fg, fontSize = 16.sp)
            Spacer(Modifier.height(2.dp))
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (!isMine) {
                    val routeInfo = if (msg.hops == 0) "doğrudan" else "${msg.hops} atlama" + (msg.relayCardId?.let { " · ${shortName(it)} üzerinden" } ?: "")
                    Text(
                        "$routeInfo  ",
                        color = fg.copy(alpha = 0.7f), fontSize = 11.sp
                    )
                }
                Text(time, color = fg.copy(alpha = 0.7f), fontSize = 11.sp)

                if (isMine) {
                    when (msg.status) {
                        MessageStatus.SENDING -> Text("  🕒", fontSize = 11.sp)
                        MessageStatus.SENT -> Text("  ✓", color = fg, fontSize = 12.sp)
                        MessageStatus.STORED -> Text("  ✓✓", color = fg.copy(alpha = 0.7f), fontSize = 12.sp)
                        MessageStatus.DELIVERED -> Text("  ✓✓", color = Color(0xFF4FC3F7), fontSize = 12.sp)
                        MessageStatus.FAILED -> {
                            Text(
                                "  ❗",
                                color = Color.Red,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable(onClick = onRetry)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MessageInput(isConnected: Boolean, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    // Karta giden metin sadeleştirilmiş hali: sınırı onun üzerinden say.
    // (Eskiden ham UTF-8 sayılıyordu; "ş" 2 bayt sayıldığı için Türkçe mesajlar erken engelleniyordu.)
    val normalized = remember(text) { BleConnectionManager.normalizeText(text, Int.MAX_VALUE) }
    val bytes = normalized.length
    val hasTurkishChars = text.trim() != normalized

    val canSend = isConnected && normalized.isNotEmpty() && bytes <= MAX_TEXT_BYTES

    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                enabled = isConnected,
                placeholder = {
                    Text(if (isConnected) "Mesajınız…" else "Bir karta bağlanın")
                },
                supportingText = {
                    val hint = if (hasTurkishChars && text.isNotEmpty()) " · Türkçe harfler sadeleştirilir" else ""
                    Text("$bytes/$MAX_TEXT_BYTES karakter$hint")
                },
                isError = bytes > MAX_TEXT_BYTES,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    if (canSend) {
                        onSend(text.trim())
                        text = ""
                    }
                },
                enabled = canSend,
                modifier = Modifier.size(52.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder")
            }
        }
    }
}
