package com.example.lorameshapp.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lorameshapp.NetworksViewModel
import com.example.lorameshapp.ui.components.EmptyState
import com.example.lorameshapp.ui.theme.CodeStyle
import com.example.lorameshapp.ui.theme.MeshTheme
import kotlinx.coroutines.launch

private enum class LogKind { IN, OUT, ERROR, INFO }

private val ERROR_WORDS = listOf("hata", "reddedildi", "başarısız", "zaman aşımı", "bulunamadı", "eksik", "ERR", "koptu", "TIMEOUT", "cevap vermedi")

private fun kindOf(line: String): LogKind {
    val body = line.substringAfter(' ')
    return when {
        ERROR_WORDS.any { body.contains(it) } -> LogKind.ERROR
        body.startsWith("Kart -> Telefon") -> LogKind.IN
        body.startsWith("Telefon -> Kart") -> LogKind.OUT
        else -> LogKind.INFO
    }
}

// Ham kayıt: kartla telefonun konuştuğu her satır. Yön ve hata renkle ayrılır;
// en alttaysan yeni satırlar geldikçe kendiliğinden kayar.
@Composable
fun LogScreen(vm: NetworksViewModel) {
    val logLines by vm.logLines.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= info.totalItemsCount - 2
        }
    }
    LaunchedEffect(logLines.size) {
        if (logLines.isNotEmpty() && atBottom) listState.scrollToItem(logLines.size - 1)
    }

    if (logLines.isEmpty()) {
        EmptyState(
            title = "Kayıt boş",
            body = "Bir karta bağlandığında telefonla kart arasındaki her satır burada görünür. Sorun ararken işe yarar.",
            modifier = Modifier.fillMaxSize().wrapContentHeight()
        )
        return
    }

    val c = MeshTheme.colors
    val outColor = MaterialTheme.colorScheme.primary
    val inColor = c.delivered
    val errColor = MaterialTheme.colorScheme.error
    val infoColor = MaterialTheme.colorScheme.onSurfaceVariant

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            // Satırlar sadece sona eklenir ve baştan düşer: anahtar olarak içerik+sıra yeterli
            itemsIndexed(logLines, key = { i, line -> "$i:$line" }) { _, line ->
                val kind = kindOf(line)
                val time = line.substringBefore(' ')
                val body = line.substringAfter(' ')
                    .removePrefix("Kart -> Telefon: ")
                    .removePrefix("Telefon -> Kart: ")
                val (mark, color) = when (kind) {
                    LogKind.IN -> "←" to inColor
                    LogKind.OUT -> "→" to outColor
                    LogKind.ERROR -> "!" to errColor
                    LogKind.INFO -> "·" to infoColor
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(time, style = CodeStyle, fontSize = 11.sp, color = infoColor, modifier = Modifier.padding(top = 1.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(mark, style = CodeStyle, fontSize = 12.sp, color = color, modifier = Modifier.width(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        body,
                        style = CodeStyle,
                        fontSize = 12.sp,
                        color = if (kind == LogKind.INFO) MaterialTheme.colorScheme.onSurface else color.takeOrElse(kind)
                    )
                }
            }
        }
        if (!atBottom) {
            SmallFloatingActionButton(
                onClick = { scope.launch { listState.animateScrollToItem(logLines.size - 1) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
            ) { Icon(Icons.Outlined.ArrowDownward, contentDescription = "En alta in") }
        }
    }
}

@Composable
private fun Color.takeOrElse(kind: LogKind): Color =
    if (kind == LogKind.OUT || kind == LogKind.IN) MaterialTheme.colorScheme.onSurface else this
