package com.example.lorameshapp.ui.components

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lorameshapp.data.db.MessageStatus
import com.example.lorameshapp.ui.theme.MeshTheme
import java.util.Locale

// ---------------------------------------------------------------- hareket ayarı

// "Animasyonları kaldır" açıksa sonsuz döngüler (hatta koşan nokta) çizilmez
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

// ---------------------------------------------------------------- hat rozeti (kişi)

// Her kişi bir metro hattı gibi kendi rengini taşır: renk kimlikten gelir, hep aynıdır
@Composable
fun lineColorFor(userId: String): Color {
    val lines = MeshTheme.colors.lines
    var h = 0
    for (c in userId.uppercase(Locale.ROOT)) h = h * 31 + c.code
    return lines[Math.floorMod(h, lines.size)]
}

@Composable
fun LineBadge(name: String, userId: String, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val initial = name.trim().take(1).uppercase(Locale("tr")).ifEmpty { "?" }
    Box(
        modifier = modifier.size(size).background(lineColorFor(userId), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.42f).sp,
            maxLines = 1
        )
    }
}

// ---------------------------------------------------------------- durum

data class StatusLook(val label: String, val color: Color, val description: String)

@Composable
fun statusLook(status: MessageStatus): StatusLook {
    val c = MeshTheme.colors
    return when (status) {
        MessageStatus.SENDING -> StatusLook("Karta gidiyor", c.onAir, "Mesaj karta yazılıyor")
        MessageStatus.SENT -> StatusLook("Yolda", c.onAir, "Mesaj ağda, kartlar aktarıyor")
        MessageStatus.STORED -> StatusLook("Kartında bekliyor", c.stored, "Alıcı şu an bağlı değil; kartı mesajı saklıyor")
        MessageStatus.DELIVERED -> StatusLook("Teslim edildi", c.delivered, "Alıcının telefonuna ulaştı")
        MessageStatus.FAILED -> StatusLook("Ulaşmadı", c.failed, "Mesaj ulaşmadı")
    }
}

@Composable
fun StatusIcon(status: MessageStatus, modifier: Modifier = Modifier) {
    val look = statusLook(status)
    val icon = when (status) {
        MessageStatus.SENDING -> Icons.Outlined.Schedule
        MessageStatus.SENT -> Icons.Outlined.Done
        MessageStatus.STORED -> Icons.Outlined.Inbox
        MessageStatus.DELIVERED -> Icons.Outlined.DoneAll
        MessageStatus.FAILED -> Icons.Outlined.ErrorOutline
    }
    Icon(icon, contentDescription = look.label, tint = look.color, modifier = modifier.size(16.dp))
}

// ---------------------------------------------------------------- yolculuk çizgisi (imza)

// Gönderdiğim her mesajın yolculuğu, bir hat şeması gibi: telefon → ağ → alıcının kartı.
// SENDING ilk parçayı doldurur, SENT'te bir nokta hat boyunca koşar, STORED son durakta
// amber ve içi boş durur, DELIVERED hattı yeşille doldurup son durağa iner, FAILED hattı
// kırmızı keser. Durum değişince hat eski yerinden yenisine akar.
@Composable
fun RouteTrack(status: MessageStatus, modifier: Modifier = Modifier, width: Dp = 72.dp) {
    val c = MeshTheme.colors
    val reduce = rememberReduceMotion()
    val look = statusLook(status)
    val target = when (status) {
        MessageStatus.SENDING -> 0.22f
        MessageStatus.SENT -> 0.5f
        MessageStatus.FAILED -> 0.5f
        MessageStatus.STORED, MessageStatus.DELIVERED -> 1f
    }
    // İlk çizimde sıfırdan değil, durumun yerinden başla (listeyi kaydırınca hat yeniden akmasın)
    val progress = remember { Animatable(target) }
    LaunchedEffect(target) {
        progress.animateTo(target, tween(if (reduce) 0 else 420, easing = FastOutSlowInEasing))
    }
    val running = status == MessageStatus.SENT || status == MessageStatus.SENDING
    val runner = if (running && !reduce) {
        val t = rememberInfiniteTransition(label = "runner")
        t.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(if (status == MessageStatus.SENT) 1400 else 900, easing = LinearEasing), RepeatMode.Restart),
            label = "runnerPos"
        ).value
    } else -1f

    Canvas(
        modifier = modifier
            .width(width)
            .height(12.dp)
            .semantics { contentDescription = look.description }
    ) {
        val stroke = 2.5.dp.toPx()
        val r = 4.dp.toPx()
        val y = size.height / 2
        val x0 = r + stroke / 2
        val x2 = size.width - r - stroke / 2
        val x1 = (x0 + x2) / 2
        val fillX = x0 + (x2 - x0) * progress.value

        // gidilmemiş hat
        if (status == MessageStatus.FAILED) {
            drawLine(
                c.failed.copy(alpha = 0.45f), Offset(x1 + r * 2, y), Offset(x2, y), stroke,
                cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 1.6f, stroke * 1.6f))
            )
        } else {
            drawLine(c.track, Offset(x0, y), Offset(x2, y), stroke, cap = StrokeCap.Round)
        }
        // gidilen hat
        drawLine(look.color, Offset(x0, y), Offset(fillX.coerceAtLeast(x0), y), stroke, cap = StrokeCap.Round)

        // koşan nokta (havadaki paket)
        if (runner >= 0f) {
            val from = if (status == MessageStatus.SENT) x1 else x0
            val to = if (status == MessageStatus.SENT) x2 else x1
            drawCircle(look.color, radius = stroke * 0.9f, center = Offset(from + (to - from) * runner, y))
        }

        // duraklar: başlangıç, ağ, alıcının kartı
        station(x0, y, r, stroke, look.color, filled = true, fill = c.stationFill)
        station(x1, y, r, stroke, if (fillX >= x1 - 1f) look.color else c.track, filled = false, fill = c.stationFill)
        val endColor = when (status) {
            MessageStatus.DELIVERED, MessageStatus.STORED -> look.color
            MessageStatus.FAILED -> c.failed.copy(alpha = 0.6f)
            else -> c.track
        }
        station(x2, y, r, stroke, endColor, filled = status == MessageStatus.DELIVERED && progress.value > 0.98f, fill = c.stationFill)
    }
}

private fun DrawScope.station(x: Float, y: Float, r: Float, stroke: Float, ring: Color, filled: Boolean, fill: Color) {
    drawCircle(if (filled) ring else fill, radius = r, center = Offset(x, y))
    drawCircle(ring, radius = r, center = Offset(x, y), style = Stroke(width = stroke))
}

// ---------------------------------------------------------------- hat şeması (tanıtım/boş durum)

// Yatay bir hat: duraklar sırayla yanar. Karşılama ve boş ekranlarda "nasıl çalışır"ı anlatır.
@Composable
fun LineDiagram(stops: List<String>, modifier: Modifier = Modifier, animate: Boolean = true) {
    val c = MeshTheme.colors
    val reduce = rememberReduceMotion()
    // Hat soldan sağa bir kez çizilir; duraklar hat geldikçe yanar
    val start = remember { Animatable(if (animate && !reduce) 0f else 1f) }
    LaunchedEffect(Unit) { start.animateTo(1f, tween(if (animate && !reduce) 1400 else 0, delayMillis = 150, easing = FastOutSlowInEasing)) }
    val p = start.value
    val primary = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val stroke = 3.dp.toPx()
            val r = 6.dp.toPx()
            val y = size.height / 2
            val x0 = r + stroke
            val x1 = size.width - r - stroke
            drawLine(c.track, Offset(x0, y), Offset(x1, y), stroke, cap = StrokeCap.Round)
            drawLine(primary, Offset(x0, y), Offset(x0 + (x1 - x0) * p, y), stroke, cap = StrokeCap.Round)
            val n = stops.size
            for (i in 0 until n) {
                val f = if (n == 1) 0f else i / (n - 1f)
                val x = x0 + (x1 - x0) * f
                val on = p >= f - 0.001f
                station(x, y, r, stroke, if (on) primary else c.track, filled = on && (i == 0 || i == n - 1), fill = c.stationFill)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            stops.forEachIndexed { i, s ->
                Text(
                    s,
                    style = MaterialTheme.typography.labelMedium,
                    color = labelColor,
                    textAlign = when (i) { 0 -> TextAlign.Start; stops.lastIndex -> TextAlign.End; else -> TextAlign.Center },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------------------------------------------------------- boş durum

@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    stops: List<String>? = null,
    actions: @Composable () -> Unit = {}
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (stops != null) {
            LineDiagram(stops, Modifier.fillMaxWidth())
            Spacer(Modifier.height(28.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        actions()
    }
}
