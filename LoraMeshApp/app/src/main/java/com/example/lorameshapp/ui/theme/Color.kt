package com.example.lorameshapp.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Görsel dil: metro hat haritası. Zemin peron karosu gibi serin ve açık, üst şerit
// istasyon tabelası gibi koyu hat mavisi. Renk süs değil, iş görür: hat rozetleri kişileri
// ayırır, durum renkleri (yeşil/amber/kırmızı) sadece mesajın durumunu anlatır.

// ---- Açık tema ----
internal val LineBlue = Color(0xFF1F48C9)
internal val LineBlueContainer = Color(0xFFDCE3FF)
internal val OnLineBlueContainer = Color(0xFF0B1F63)
internal val Slate = Color(0xFF4D5868)
internal val SlateContainer = Color(0xFFE2E6ED)
internal val OnSlateContainer = Color(0xFF1B2330)
internal val PlatformTile = Color(0xFFF5F6F3)
internal val Ink = Color(0xFF15191F)
internal val InkMuted = Color(0xFF545C68)
internal val Rule = Color(0xFFC3C8D0)
internal val RuleSoft = Color(0xFFE1E4E8)

// ---- Koyu tema (gece, elektrik kesintisi) ----
internal val LineBlueDark = Color(0xFFA9BCFF)
internal val OnLineBlueDark = Color(0xFF0B1F63)
internal val LineBlueContainerDark = Color(0xFF243C99)
internal val OnLineBlueContainerDark = Color(0xFFDCE3FF)
internal val SlateDark = Color(0xFFBAC4D3)
internal val SlateContainerDark = Color(0xFF333C49)
internal val OnSlateContainerDark = Color(0xFFDDE3EC)
internal val NightTile = Color(0xFF0F1216)
internal val InkDark = Color(0xFFE6E8EC)
internal val InkMutedDark = Color(0xFFA6ADB8)
internal val RuleDark = Color(0xFF444B56)
internal val RuleSoftDark = Color(0xFF2A3038)

// İstasyon şeridi (üst bar): bağlıyken hat mavisi, bağlı değilken koyu arduvaz
@Immutable
data class MeshColors(
    val band: Color,
    val onBand: Color,
    val onBandMuted: Color,
    val bandOffline: Color,
    val delivered: Color,
    val stored: Color,
    val failed: Color,
    val onAir: Color,
    val track: Color,          // henüz gidilmemiş hat parçası
    val stationFill: Color,    // durak noktasının içi
    val myBubble: Color,
    val onMyBubble: Color,
    val theirBubble: Color,
    val onTheirBubble: Color,
    val lines: List<Color>     // kişi rozetleri için hat renkleri
)

// Sekiz hat rengi: beyaz harf üstünde en az 3:1 (rozet harfi kalın ve büyük)
private val LineColorsLight = listOf(
    Color(0xFFD12B2F), // kırmızı hat
    Color(0xFF1B8A3A), // yeşil hat
    Color(0xFF0F6CB6), // mavi hat
    Color(0xFFB8177A), // pembe hat
    Color(0xFF6A3FA0), // mor hat
    Color(0xFF8A5A2B), // kahve hat
    Color(0xFFC24E00), // turuncu hat
    Color(0xFF00808C)  // camgöbeği hat
)
private val LineColorsDark = listOf(
    Color(0xFFE0474A), Color(0xFF2FA352), Color(0xFF2F86CF), Color(0xFFD23D93),
    Color(0xFF8459BD), Color(0xFFA6713E), Color(0xFFDB6A1C), Color(0xFF14989F)
)

val LightMeshColors = MeshColors(
    band = LineBlue,
    onBand = Color.White,
    onBandMuted = Color(0xFFC9D4FF),
    bandOffline = Color(0xFF39424F),
    delivered = Color(0xFF1B7F45),
    stored = Color(0xFFA65800),
    failed = Color(0xFFC62828),
    onAir = LineBlue,
    track = Color(0xFFC9CED6),
    stationFill = Color.White,
    myBubble = LineBlue,
    onMyBubble = Color.White,
    theirBubble = Color(0xFFFFFFFF),
    onTheirBubble = Ink,
    lines = LineColorsLight
)

val DarkMeshColors = MeshColors(
    band = Color(0xFF1A2C6E),
    onBand = Color(0xFFEEF1FF),
    onBandMuted = Color(0xFFAFBDF0),
    bandOffline = Color(0xFF242A33),
    delivered = Color(0xFF6FD39A),
    stored = Color(0xFFF2B262),
    failed = Color(0xFFFF8A80),
    onAir = LineBlueDark,
    track = Color(0xFF3C434E),
    stationFill = NightTile,
    myBubble = Color(0xFF2B4FC4),
    onMyBubble = Color(0xFFF2F4FF),
    theirBubble = Color(0xFF1C2128),
    onTheirBubble = InkDark,
    lines = LineColorsDark
)

val LocalMeshColors = staticCompositionLocalOf { LightMeshColors }
