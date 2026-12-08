package me.weishu.claudsu.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography as M3Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowInsetsControllerCompat
import me.weishu.claudsu.ui.LocalUiMode
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.webui.MonetColorsProvider

/**
 * The Material renderer.
 *
 * It takes a resolved [colorScheme] rather than computing one, so the FlClash theme and the
 * Workspace theme can hand over *different* palettes while everything below this line stays
 * one code path. When [colorScheme] is null it falls back to generating the Atelier scheme
 * from [appSettings], which keeps every existing call site working.
 */
@Composable
fun MaterialLumiSUTheme(
    appSettings: AppSettings,
    typography: M3Typography = Typography,
    shapes: Shapes = ClaudShapes,
    colorScheme: ColorScheme? = null,
    skin: UiSkin = LocalUiSkin.current,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDarkTheme = isSystemInDarkTheme()
    val darkTheme = appSettings.colorMode.isDark ||
        (appSettings.colorMode.isSystem && systemDarkTheme)
    val resolved = colorScheme ?: rememberAtelierColorScheme(appSettings, darkTheme)

    LaunchedEffect(darkTheme) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    // The FlClash theme cross-fades its fills at 200 ms; the Workspace theme at the motion
    // policy's duration. Both run through the same forty-five-slot tween, so a palette change
    // never snaps one role while the others dissolve.
    val animatedColorScheme = if (skin == UiSkin.FlClash) {
        resolved.animateAsState(overrideDurationMillis = FlClashTheme.lookDurationMillis, overrideEasing = FlClashTheme.easing)
    } else {
        resolved.animateAsState()
    }

    MaterialExpressiveTheme(
        colorScheme = animatedColorScheme,
        motionScheme = rememberAtelierMaterialMotion(),
        typography = typography,
        shapes = shapes,
        content = {
            if (LocalUiMode.current == UiMode.Material) {
                MonetColorsProvider.UpdateCss(animatedColorScheme)
            }
            content()
        }
    )
}