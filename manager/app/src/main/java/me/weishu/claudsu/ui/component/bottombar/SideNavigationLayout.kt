package me.weishu.claudsu.ui.component.bottombar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

val LocalNavigationPosition = staticCompositionLocalOf { NavigationPosition.Auto }

/** Undo the app's page zoom for window-size policy; system font scale never changes placement. */
val LocalNavigationPageScale = staticCompositionLocalOf { 1f }

@Composable
fun resolvedNavigationPosition(availableWidth: Dp): NavigationPosition =
    LocalNavigationPosition.current.resolve(availableWidth.value * LocalNavigationPageScale.current)

/**
 * Measure the rail before the page so the page can never extend under it. [place], unlike
 * placeRelative/Row, uses physical coordinates: Left and Right stay put in RTL locales while
 * the controls and page retain their own text/layout direction.
 */
@Composable
internal fun SideNavigationLayout(
    position: NavigationPosition,
    modifier: Modifier = Modifier,
    rail: @Composable () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            if (position.isRail) key("rail") {
                Box(Modifier.fillMaxHeight().testTag("navigation.rail")) { rail() }
            }
            key("page") {
                Box(Modifier.fillMaxSize().testTag("navigation.content"), content = content)
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val rail = if (position.isRail) {
            measurables.first().measure(Constraints(0, width, height, height))
        } else null
        val page = measurables.last().measure(Constraints.fixed(width - (rail?.width ?: 0), height))
        layout(width, height) {
            val railWidth = rail?.width ?: 0
            page.place(if (position == NavigationPosition.Left) railWidth else 0, 0)
            rail?.place(if (position == NavigationPosition.Right) width - railWidth else 0, 0)
        }
    }
}
