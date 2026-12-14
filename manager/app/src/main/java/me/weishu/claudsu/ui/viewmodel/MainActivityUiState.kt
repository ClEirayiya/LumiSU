package me.weishu.claudsu.ui.viewmodel

import androidx.compose.runtime.Immutable
import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.theme.AppSettings

@Immutable
data class MainActivityUiState(
    val appSettings: AppSettings,
    val pageScale: Float,
    val enableBlur: Boolean,
    val enableFloatingBottomBar: Boolean,
    val enableFloatingBottomBarBlur: Boolean,
    val enableNavigationBadge: Boolean,
    val enableSwipeDismiss: Boolean,
    val pagerInterceptionMode: Int,
    val moduleDescriptionMaxLines: Int = 4,
    val uiMode: UiMode,
    val uiSkin: UiSkin = UiSkin.Classic,
    val navigationPosition: NavigationPosition = NavigationPosition.Auto,
)
