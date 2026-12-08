package me.weishu.claudsu.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun editorial(size: Int, line: Int): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = (-0.25).sp,
)

private fun reading(size: Int, line: Int, weight: FontWeight = FontWeight.Normal): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = 0.sp,
)

val Typography = Typography(
    displayLarge = editorial(56, 64), displayMedium = editorial(44, 52), displaySmall = editorial(36, 44),
    headlineLarge = editorial(28, 36), headlineMedium = editorial(25, 33), headlineSmall = editorial(24, 32),
    titleLarge = reading(22, 30, FontWeight.Medium), titleMedium = reading(16, 24, FontWeight.Medium),
    titleSmall = reading(14, 20, FontWeight.Medium),
    bodyLarge = reading(16, 26), bodyMedium = reading(14, 23), bodySmall = reading(12, 18),
    labelLarge = reading(14, 20, FontWeight.Medium), labelMedium = reading(12, 16, FontWeight.Medium),
    labelSmall = reading(11, 16, FontWeight.Medium),
)
