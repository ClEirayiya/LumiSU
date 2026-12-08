package me.weishu.claudsu.ui.screen.about

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.dp

@Immutable
data class AboutUiState(
    val title: String,
    val appName: String,
    val versionName: String,
    val links: List<LinkInfo>,
    val developersTitle: String,
    val developers: List<DeveloperInfo>,
)

/**
 * One entry in the built-in developer roster.
 *
 * Display only: the roster says who works on LumiSU and nothing else. There is no
 * link to open and no second line, so every row stays one 56 dp band.
 */
@Immutable
data class DeveloperInfo(
    val name: String,
    @DrawableRes val avatar: Int = 0,
)

/** The roster band is one line tall: never thinner than a touch target, never a two-line block. */
internal val DeveloperRowMinHeight = 56.dp
internal val DeveloperRowMaxHeight = 72.dp

@Immutable
data class AboutScreenActions(
    val onBack: () -> Unit,
    val onOpenLink: (String) -> Unit,
)
