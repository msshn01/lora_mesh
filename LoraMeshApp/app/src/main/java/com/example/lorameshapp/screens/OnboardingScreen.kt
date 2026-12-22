package com.example.lorameshapp.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lorameshapp.data.UserPrefs

@Composable
fun OnboardingScreen(onSaveNickname: (String) -> Unit) {
    var rawText by remember { mutableStateOf("") }
    val sanitized = remember(rawText) { UserPrefs.sanitizeNickname(rawText) }

    val canProceed = sanitized.trim().isNotEmpty() && sanitized.length <= 12

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Hoş Geldiniz",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "LoRa Mesh ağında görünmek için bir takma ad seçin (en fazla 12 karakter, | yasak).",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = rawText,
                    onValueChange = { if (it.length <= 12 && !it.contains('|')) rawText = it },
                    label = { Text("Takma adınız") },
                    supportingText = {
                        if (rawText != sanitized && sanitized.isNotEmpty()) {
                            Text("Ağ adı: \"$sanitized\"", color = MaterialTheme.colorScheme.primary)
                        } else {
                            Text("${sanitized.length}/12 karakter")
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(24.dp))

                Button(
                    onClick = { if (canProceed) onSaveNickname(sanitized) },
                    enabled = canProceed,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Devam Et", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
