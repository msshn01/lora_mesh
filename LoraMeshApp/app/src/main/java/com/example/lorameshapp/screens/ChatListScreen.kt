package com.example.lorameshapp.screens

import android.widget.Toast
import androidx.compose.foundation.background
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
    val parsedLoc = remember(locInput) { LocationUtil.parseLatLon(locInput) }
    val locInvalid = locInput.isNotBlank() && parsedLoc == null
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connectionState by networksVm.connectionState.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Yeni Sohbet Başlat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = {
                        val clipText = clipboardManager.getText()?.text ?: ""
                        val cardRegex = Regex("Kart[:\\s]*([0-9A-Fa-f]{12})", RegexOption.IGNORE_CASE)
                        val userRegex = Regex("Kişi[:\\s]*([0-9A-Fa-f]{8})", RegexOption.IGNORE_CASE)
                        val cardMatch = cardRegex.find(clipText)
                        val userMatch = userRegex.find(clipText)

                        if (cardMatch != null) cardIdInput = cardMatch.groupValues[1].uppercase()
                        if (userMatch != null) userIdInput = userMatch.groupValues[1].uppercase()
                        val locMatch = Regex("Konum[:\\s]*(-?[0-9.]+\\s*,\\s*-?[0-9.]+)", RegexOption.IGNORE_CASE).find(clipText)
                        if (locMatch != null) locInput = locMatch.groupValues[1]

                        val parts = clipText.split("·", "|", "-")
                        if (parts.isNotEmpty()) {
                            val potName = parts[0].trim()
                            if (potName.isNotEmpty() && !potName.contains("Kart", true)) {
                                nameInput = potName.take(12)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Pano'dan Yapıştır (Kart · Konum · Kişi)")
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
