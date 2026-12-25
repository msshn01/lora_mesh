package com.example.lorameshapp.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Sistem yazısı (Roboto) Material ölçeğiyle. Tabela dili: başlıklar kalın ve sıkı,
// gövde rahat. Bütün boyutlar sp: telefonun yazı boyutu ayarını izler.
private val Base = Typography()

val Typography = Typography(
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.1).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.copy(lineHeight = 23.sp, letterSpacing = 0.15.sp),
    bodyMedium = Base.bodyMedium.copy(lineHeight = 20.sp),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold)
)

// Kimlikler, atlama sayıları ve saatler: hizalı rakamlar (sütunlarda kaymasın)
val NumberStyle = TextStyle(fontFeatureSettings = "tnum")

// Kart/kişi kimliği gibi makine dizileri ve ham kayıt satırları (veri, süs değil)
val CodeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")
