package com.example.lorameshapp.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.model.Message
import com.example.lorameshapp.model.MessageType
import com.example.lorameshapp.model.shortName
import com.example.lorameshapp.ui.theme.AckBackgroundDark
import com.example.lorameshapp.ui.theme.AckBackgroundLight
import com.example.lorameshapp.ui.theme.AckGreenDark
import com.example.lorameshapp.ui.theme.AckGreenLight
import com.example.lorameshapp.ui.theme.DataBlueDark
import com.example.lorameshapp.ui.theme.DataBlueLight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ======================= ANA EKRAN =======================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(vm: NetworksViewModel) {
    val logLines by vm.logLines.collectAsState()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
    ) {
        // Karttan gelen canlı BLE log satırları
        itemsIndexed(
            logLines,
            key = { index, line -> "log-$index-${line.hashCode()}" }
        ) { _, line ->
            Text(
                text = line,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
            HorizontalDivider()
        }
    }
}

// ======================= LOG SATIRI =======================
@Composable
fun MessageItem(msg: Message) {
    val isAck = msg.type == MessageType.ACK
    val isDark = isSystemInDarkTheme()

    val ackBg = if (isDark) AckBackgroundDark else AckBackgroundLight
    val ackTextColor = if (isDark) AckGreenDark else AckGreenLight
    val dataTextColor = if (isDark) DataBlueDark else DataBlueLight

    val bg = if (isAck) ackBg else MaterialTheme.colorScheme.surface
    val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(msg.time))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // 1. satır: saat, tip, mesaj no
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(time, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(
                if (isAck) "✓ ACK" else "DATA",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (isAck) ackTextColor else dataTextColor
            )
            Spacer(Modifier.width(8.dp))
            Text("#%04X".format(msg.msgId), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }

        // 2. satır: kimden → kime (Kısa isimler)
        Text(
            "${shortName(msg.senderId)} → ${shortName(msg.receiverId)}",
            fontFamily = FontFamily.Monospace
        )

        // 3. satır: içerik (sadece DATA'da göster)
        if (!isAck) {
            Text("\"${msg.content}\"", fontSize = 16.sp)
        }

        // 4. satır: rota (hopCount & relayId)
        val routeText = if (msg.hopCount == 0) "doğrudan" else "${msg.hopCount} atlama" + (msg.relayId?.let { " · ${shortName(it)} üzerinden" } ?: "")
        Text(
            "rota: $routeText",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    HorizontalDivider()
}