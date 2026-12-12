package me.weishu.claudsu.ui.screen.flash

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.KeyEventBlocker
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.ExpressiveExtendedFab
import me.weishu.claudsu.ui.component.material.SnackBarHost
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.workspace.WorkspaceProgress
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiExtendedFab
import me.weishu.claudsu.ui.component.coui.CouiIconButton
import me.weishu.claudsu.ui.component.coui.CouiLinearProgress
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveIconButton
import me.weishu.claudsu.ui.component.material.rememberPageScrollBehavior

@Composable
fun FlashScreenMaterial(
    state: FlashUiState,
    actions: FlashScreenActions,
    snackBarHost: SnackbarHostState,
) {
    // COUI draws the same page with its own widgets: the shell, the log surface and the
    // reboot pill. The Material implementation below stays the reference for the two other skins.
    if (LocalUiSkin.current == UiSkin.Coui) {
        FlashScreenCoui(state = state, actions = actions, snackBarHost = snackBarHost)
        return
    }
    val scrollState = rememberScrollState()
    val scrollBehavior = rememberPageScrollBehavior()
    if (state.showJailbreakWarning) {
        JailbreakFlashWarningDialog(
            onConfirm = actions.onConfirmJailbreakWarning,
            onDismiss = actions.onDismissJailbreakWarning,
        )
    }

    ExpressiveScaffold(
        snackbarHost = {
            SnackBarHost(
                hostState = snackBarHost,
                modifier = Modifier.let { if (state.showRebootAction) it else it.safeDrawingPadding() })
        },
        topBar = {
            Box(Modifier.then(probe("flash.titleBar"))) {
                PageTopBar(
                    title = stringResource(
                        when (state.flashingStatus) {
                            FlashingStatus.FLASHING -> R.string.flashing
                            FlashingStatus.SUCCESS -> R.string.flash_success
                            FlashingStatus.FAILED -> R.string.flash_failed
                        }
                    ),
                    onBack = actions.onBack,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        ExpressiveIconButton(onClick = actions.onSaveLog) {
                            ExpressiveIcon(Icons.Filled.Save, stringResource(R.string.save_log))
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (state.showRebootAction) {
                ExpressiveExtendedFab(
                    onClick = actions.onReboot,
                    icon = Icons.Filled.Refresh,
                    text = stringResource(state.rebootLabelRes),
                    modifier = Modifier.padding(
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                WindowInsets.captionBar.asPaddingValues().calculateBottomPadding(),
                    ),
                )
            }
        },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val navBars = WindowInsets.navigationBars.asPaddingValues()
        val captionBar = WindowInsets.captionBar.asPaddingValues()
        KeyEventBlocker {
            it.key == Key.VolumeDown || it.key == Key.VolumeUp
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                )
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(scrollState)
                .then(probe("flash.page"))
        ) {
            LaunchedEffect(state.text) {
                scrollState.animateScrollTo(scrollState.maxValue)
            }
            Spacer(Modifier.height(innerPadding.calculateTopPadding()))
            // A flashing page with no progress reads as a hung one: the log only grows when a
            // step finishes, so the seconds before the first line had no pixel of feedback.
            if (state.flashingStatus == FlashingStatus.FLASHING) {
                Box(Modifier.fillMaxWidth().then(probe("flash.progress"))) { WorkspaceProgress() }
            }
            Text(
                modifier = Modifier.padding(8.dp).then(probe("flash.card.log")),
                text = state.text,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(
                Modifier
                    .height(
                        16.dp + 54.dp + navBars.calculateBottomPadding() + captionBar.calculateBottomPadding()
                    )
                    .then(probe("flash.bottom"))
            )
        }
    }
}
/**
 * The COUI version of the flashing page.
 *
 * A flash log is a wall of monospace text that is read while it scrolls, so the COUI card keeps
 * the same padding the Material column had and only changes the surface under it: COUI's card
 * radius on a card that fills the page would read as a dialog, so the log is drawn on the page's
 * own background and the reboot action becomes COUI's pill instead of Material's extended FAB.
 */
@Composable
private fun FlashScreenCoui(
    state: FlashUiState,
    actions: FlashScreenActions,
    snackBarHost: SnackbarHostState,
) {
    val scrollState = rememberScrollState()
    val scrollBehavior = rememberPageScrollBehavior()
    if (state.showJailbreakWarning) {
        JailbreakFlashWarningDialog(
            onConfirm = actions.onConfirmJailbreakWarning,
            onDismiss = actions.onDismissJailbreakWarning,
        )
    }

    ExpressiveScaffold(
        snackbarHost = {
            SnackBarHost(
                hostState = snackBarHost,
                modifier = Modifier.let { if (state.showRebootAction) it else it.safeDrawingPadding() })
        },
        topBar = {
            Box(Modifier.then(probe("flash.titleBar"))) {
                PageTopBar(
                    title = stringResource(
                        when (state.flashingStatus) {
                            FlashingStatus.FLASHING -> R.string.flashing
                            FlashingStatus.SUCCESS -> R.string.flash_success
                            FlashingStatus.FAILED -> R.string.flash_failed
                            }
                    ),
                    onBack = actions.onBack,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        // COUI's IconButton has no container disc, so the glyph sits on the bar
                        // rather than in a white circle (UI-DEFECTS D-06).
                        CouiIconButton(
                            onClick = actions.onSaveLog,
                            icon = Icons.Filled.Save,
                            contentDescription = stringResource(R.string.save_log),
                        )
                    }
                )
            }
        },
        floatingActionButton = {
            if (state.showRebootAction) {
                CouiExtendedFab(
                    onClick = actions.onReboot,
                    icon = Icons.Filled.Refresh,
                    text = stringResource(state.rebootLabelRes),
                    modifier = Modifier.padding(
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                WindowInsets.captionBar.asPaddingValues().calculateBottomPadding(),
                    ),
                )
            }
        },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val navBars = WindowInsets.navigationBars.asPaddingValues()
        val captionBar = WindowInsets.captionBar.asPaddingValues()
        KeyEventBlocker {
            it.key == Key.VolumeDown || it.key == Key.VolumeUp
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                )
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(scrollState)
                .then(probe("flash.page"))
        ) {
            LaunchedEffect(state.text) {
                scrollState.animateScrollTo(scrollState.maxValue)
            }
            Spacer(Modifier.height(innerPadding.calculateTopPadding()))
            if (state.flashingStatus == FlashingStatus.FLASHING) {
                Box(Modifier.fillMaxWidth().then(probe("flash.progress"))) {
                    CouiLinearProgress()
                }
            }
            CouiText(
                modifier = Modifier.padding(8.dp).then(probe("flash.card.log")),
                text = state.text,
                style = COUITheme.textStyles.bodyS,
                color = COUITheme.colorScheme.labelPrimary,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(
                Modifier
                    .height(
                        16.dp + 54.dp + navBars.calculateBottomPadding() + captionBar.calculateBottomPadding()
                    )
                    .then(probe("flash.bottom"))
            )
        }
    }
}
