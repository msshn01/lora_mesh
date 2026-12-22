package com.example.lorameshapp.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import com.example.lorameshapp.Navigation
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.ble.SendEvent
import com.example.lorameshapp.model.ConnectionState
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.navigation.Routes
import com.example.lorameshapp.ui.components.BottomBar
import com.example.lorameshapp.util.LocationUtil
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
    val userDataState = networksVm.repository.userDataFlow.collectAsState(initial = null)
    val userData = userDataState.value
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    var showIdentityDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        networksVm.sendEvents.collect { event ->
            if (event is SendEvent.ConnectionError) {
                Toast.makeText(context, "Bağlantı Hatası: ${event.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    if (userData == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    if (userData.nickname.isNullOrEmpty()) {
        OnboardingScreen(
            onSaveNickname = { nickname ->
                scope.launch {
                    networksVm.repository.saveNicknameAndSetup(nickname)
                }
            }
        )
        return
    }

    // Bildirimden gelindiyse o kişinin sohbetini aç
    LaunchedEffect(openChatPeer) {
        if (openChatPeer != null) {
            navController.navigate(Routes.chatDetail(openChatPeer)) { launchSingleTop = true }
            onOpenChatConsumed()
        }
    }

    val connected = connectionState as? ConnectionState.Connected
    val connectedCardId = connected?.meshId ?: "Yok"
    // Kartın konumu kimlikte paylaşılır: karşı taraf mesajı bu konuma doğru yönlendirir
    val cardLocStr = LocationUtil.format(connected?.lat, connected?.lon)
    val profileTitle = "${userData.nickname} · ${userData.userId}"
    val statusText = when (val state = connectionState) {
        is ConnectionState.Disconnected -> "Bağlı değil"
        is ConnectionState.Connecting -> "Bağlanıyor…"
        is ConnectionState.Connected -> "Bağlı: ${shortName(state.meshId)}"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(modifier = Modifier.clickable { showIdentityDialog = true }) {
                        Text(profileTitle, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(statusText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = { showIdentityDialog = true }) {
                        Icon(Icons.Default.Person, contentDescription = "Kimlik Kartım")
                    }
                }
            )
        },
        bottomBar = { BottomBar(navController) }
    ) { innerPadding ->
        Navigation(navController, Modifier.padding(innerPadding), networksVm)
    }

    if (showIdentityDialog) {
        val identityStr = "${userData.nickname} · Kart: $connectedCardId" +
            (cardLocStr?.let { " · Konum: $it" } ?: "") +
            " · Kişi: ${userData.userId}"
        var isEditing by remember { mutableStateOf(false) }
        var editNickname by remember { mutableStateOf(userData.nickname ?: "") }
        val sanitizedEdit = com.example.lorameshapp.data.UserPrefs.sanitizeNickname(editNickname)

        AlertDialog(
            onDismissRequest = { showIdentityDialog = false },
            title = { Text("Kimlik Kartım") },
            text = {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        if (!isEditing) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Ad: ${userData.nickname}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                TextButton(onClick = { isEditing = true; editNickname = userData.nickname ?: "" }) {
                                    Text("Düzenle")
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = editNickname,
                                onValueChange = { if (it.length <= 12 && !it.contains('|')) editNickname = it },
                                label = { Text("Takma Ad") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    if (sanitizedEdit.isNotEmpty()) {
                                        scope.launch {
                                            networksVm.repository.updateNickname(sanitizedEdit)
                                            isEditing = false
                                            if (connectionState is ConnectionState.Connected) {
                                                networksVm.sendHello()
                                            }
                                        }
                                    }
                                }, enabled = sanitizedEdit.isNotEmpty()) {
                                    Text("Kaydet")
                                }
                                TextButton(onClick = { isEditing = false }) {
                                    Text("İptal")
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Kişi ID: ${userData.userId}", fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                        Spacer(Modifier.height(4.dp))
                        Text("Bağlı Kart: $connectedCardId", fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Kart Konumu: ${cardLocStr ?: "ayarlanmamış (Ağlar'dan ayarla)"}",
                            fontFamily = FontFamily.Monospace, fontSize = 14.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(identityStr, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        clipboardManager.setText(AnnotatedString(identityStr))
                    }) {
                        Text("Kopyala")
                    }
                    TextButton(onClick = {
                        val sendIntent = Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, identityStr)
                            type = "text/plain"
                        }
                        context.startActivity(Intent.createChooser(sendIntent, null))
                    }) {
                        Text("Paylaş")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showIdentityDialog = false }) {
                    Text("Kapat")
                }
            }
        )
    }
}
