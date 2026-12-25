package com.example.lorameshapp.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.lorameshapp.data.UserPrefs
import com.example.lorameshapp.ui.components.LineDiagram
import com.example.lorameshapp.ui.theme.MeshTheme
import com.example.lorameshapp.ui.theme.NumberStyle

// İlk açılış: önce nasıl çalıştığı (hat çizilir), sonra tek bir soru: takma ad.
@Composable
fun OnboardingScreen(onSaveNickname: (String) -> Unit) {
    var rawText by remember { mutableStateOf("") }
    val sanitized = remember(rawText) { UserPrefs.sanitizeNickname(rawText) }
    val canProceed = sanitized.trim().isNotEmpty() && sanitized.length <= 12
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val c = MeshTheme.colors

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 32.dp)
        ) {
            Text("LoRa Mesh", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text("İnternet yokken de\nmesajın yolunu bulur.", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(28.dp))
            LineDiagram(listOf("Telefonun", "Kartın", "Ara kartlar", "Alıcı"), Modifier.fillMaxWidth())
            Spacer(Modifier.height(20.dp))
            AnimatedVisibility(shown, enter = fadeIn(tween(400, delayMillis = 900)) + slideInVertically(tween(400, delayMillis = 900)) { it / 4 }) {
                Text(
                    "Telefonun Bluetooth ile yakındaki karta bağlanır. Kartlar mesajı radyoyla birbirine aktarır; " +
                        "sadece alıcıya yaklaşan kartlar yayın yapar. Alıcı o an bağlı değilse kartı mesajı saklar.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(36.dp))
            Text("Ağda hangi adla görüneceksin?", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = rawText,
                onValueChange = { if (it.length <= 12 && !it.contains('|')) rawText = it },
                label = { Text("Takma ad") },
                supportingText = {
                    if (rawText.trim() != sanitized && sanitized.isNotEmpty()) {
                        Text("Ağda “$sanitized” olarak görünür (Türkçe harfler sadeleşir)", color = c.onAir)
                    } else {
                        Text("${sanitized.length}/12 · Ayırt edici olsun: “Ayse K”, “Ayse Ogretmen”", style = NumberStyle)
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canProceed) onSaveNickname(sanitized) }),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { if (canProceed) onSaveNickname(sanitized) },
                enabled = canProceed,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text("Başla", style = MaterialTheme.typography.titleSmall) }
        }
    }
}
