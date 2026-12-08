package me.weishu.claudsu.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Shared semantic colors. Errors remain distinct from the terracotta accent. */
object ClaudPalette {
    val Paper = Color(0xFFFAF9F5)
    val Ink = Color(0xFF262624)
    val Accent = Color(0xFFAE563B)
    val DarkAccent = Color(0xFFE5A58B)

    fun scheme(dark: Boolean): ColorScheme = if (dark) darkColorScheme(
        primary = DarkAccent, onPrimary = Color(0xFF35180E),
        primaryContainer = Color(0xFF603D30), onPrimaryContainer = Color(0xFFFFDBCA),
        secondary = Color(0xFFD1C4B4), onSecondary = Ink,
        secondaryContainer = Color(0xFF49443D), onSecondaryContainer = Paper,
        tertiary = Color(0xFFBBC6AD), onTertiary = Ink,
        background = Ink, onBackground = Color(0xFFEAE7DF),
        surface = Ink, onSurface = Color(0xFFEAE7DF),
        surfaceVariant = Color(0xFF393936), onSurfaceVariant = Color(0xFFC5C2B8),
        surfaceDim = Color(0xFF20201E), surfaceBright = Color(0xFF393936),
        surfaceContainerLowest = Color(0xFF1E1E1C), surfaceContainerLow = Color(0xFF2B2B28),
        surfaceContainer = Color(0xFF30302D), surfaceContainerHigh = Color(0xFF363633),
        surfaceContainerHighest = Color(0xFF3D3D39),
        outline = Color(0xFF8F8B81), outlineVariant = Color(0xFF4A4943),
        inverseSurface = Paper, inverseOnSurface = Ink, inversePrimary = Accent,
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    ) else lightColorScheme(
        primary = Accent, onPrimary = Color.White,
        primaryContainer = Color(0xFFF4E1D6), onPrimaryContainer = Color(0xFF4A281C),
        secondary = Color(0xFF655D51), onSecondary = Color.White,
        secondaryContainer = Color(0xFFEDE8DF), onSecondaryContainer = Ink,
        tertiary = Color(0xFF58654D), onTertiary = Color.White,
        background = Paper, onBackground = Ink,
        surface = Paper, onSurface = Ink,
        surfaceVariant = Color(0xFFEFECE4), onSurfaceVariant = Color(0xFF68665E),
        surfaceDim = Color(0xFFE5E2D9), surfaceBright = Color(0xFFFFFEFA),
        surfaceContainerLowest = Color(0xFFFFFEFA), surfaceContainerLow = Color(0xFFF5F3ED),
        surfaceContainer = Paper, surfaceContainerHigh = Color(0xFFF0EDE5),
        surfaceContainerHighest = Color(0xFFEAE6DC),
        outline = Color(0xFF858176), outlineVariant = Color(0xFFDEDACF),
        inverseSurface = Ink, inverseOnSurface = Paper, inversePrimary = DarkAccent,
        error = Color(0xFFB3261E), onError = Color.White,
    )
}

val ClaudShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)
