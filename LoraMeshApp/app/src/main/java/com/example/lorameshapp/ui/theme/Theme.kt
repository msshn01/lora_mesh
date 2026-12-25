package com.example.lorameshapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Duvar kağıdından renk (Material You) kapalı: hat dili ve durum renkleri her telefonda aynı
// okunmalı. Açık/koyu tema sistem ayarını izler: gündüz sokakta açık, gece/kesintide koyu.
private val LightScheme = lightColorScheme(
    primary = LineBlue,
    onPrimary = Color.White,
    primaryContainer = LineBlueContainer,
    onPrimaryContainer = OnLineBlueContainer,
    secondary = Slate,
    onSecondary = Color.White,
    secondaryContainer = SlateContainer,
    onSecondaryContainer = OnSlateContainer,
    tertiary = Color(0xFFA65800),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE2C2),
    onTertiaryContainer = Color(0xFF3A1D00),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF410002),
    background = PlatformTile,
    onBackground = Ink,
    surface = PlatformTile,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE4E7EB),
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFBFBFA),
    surfaceContainer = Color(0xFFEEF0EE),
    surfaceContainerHigh = Color(0xFFE8EAE9),
    surfaceContainerHighest = Color(0xFFE2E4E4),
    outline = Rule,
    outlineVariant = RuleSoft,
    inverseSurface = Color(0xFF2A2F36),
    inverseOnSurface = Color(0xFFEFF1F3),
    inversePrimary = LineBlueDark
)

private val DarkScheme = darkColorScheme(
    primary = LineBlueDark,
    onPrimary = OnLineBlueDark,
    primaryContainer = LineBlueContainerDark,
    onPrimaryContainer = OnLineBlueContainerDark,
    secondary = SlateDark,
    onSecondary = Color(0xFF1B2330),
    secondaryContainer = SlateContainerDark,
    onSecondaryContainer = OnSlateContainerDark,
    tertiary = Color(0xFFF2B262),
    onTertiary = Color(0xFF3A1D00),
    tertiaryContainer = Color(0xFF5A3300),
    onTertiaryContainer = Color(0xFFFFDDB8),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF5F0005),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFFFDAD5),
    background = NightTile,
    onBackground = InkDark,
    surface = NightTile,
    onSurface = InkDark,
    surfaceVariant = Color(0xFF2B313A),
    onSurfaceVariant = InkMutedDark,
    surfaceContainerLowest = Color(0xFF0A0C0F),
    surfaceContainerLow = Color(0xFF151920),
    surfaceContainer = Color(0xFF1A1F26),
    surfaceContainerHigh = Color(0xFF22272F),
    surfaceContainerHighest = Color(0xFF2B3139),
    outline = RuleDark,
    outlineVariant = RuleSoftDark,
    inverseSurface = Color(0xFFE6E8EC),
    inverseOnSurface = Color(0xFF2A2F36),
    inversePrimary = LineBlue
)

private val MeshShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LoraMeshAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalMeshColors provides if (darkTheme) DarkMeshColors else LightMeshColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = Typography,
            shapes = MeshShapes,
            content = content
        )
    }
}

// Ekranlardan kısa erişim: MeshTheme.colors.delivered
object MeshTheme {
    val colors: MeshColors
        @Composable @ReadOnlyComposable get() = LocalMeshColors.current
}
