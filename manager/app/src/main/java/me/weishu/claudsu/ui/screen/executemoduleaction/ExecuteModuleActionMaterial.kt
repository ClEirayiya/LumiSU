package me.weishu.claudsu.ui.screen.executemoduleaction

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.KeyEventBlocker
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.ExpressiveExtendedFab
import me.weishu.claudsu.ui.component.material.SnackBarHost
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiExtendedFab
import me.weishu.claudsu.ui.component.coui.CouiIconButton
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.COUITheme
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveSurface
import me.weishu.claudsu.ui.component.material.ExpressiveIconButton
import me.weishu.claudsu.ui.component.material.rememberPageScrollBehavior

@SuppressLint("LocalContextGetResourceValueCall")
@Composable
fun ExecuteModuleActionScreenMaterial(
    state: ExecuteModuleActionUiState,
    actions: ExecuteModuleActionScreenActions,
    snackBarHost: SnackbarHostState,
) {
    val scrollState = rememberScrollState()
    val scrollBehavior = rememberPageScrollBehavior()
    val threshold = with(LocalDensity.current) { 100.dp.toPx() }
    val fabExpanded by remember {
        var previousScroll = 0
        var scrollDelta = 0f
        var expanded = true
        derivedStateOf {
            val currentScroll = scrollState.value
            val delta = (currentScroll - previousScroll).toFloat()
            scrollDelta = (scrollDelta + delta).coerceIn(-threshold, threshold)
            previousScroll = currentScroll
            if (currentScroll == 0) {
                expanded = scrollState.maxValue <= 0
                scrollDelta = 0f
            } else if (!expanded && scrollDelta >= threshold) {
                expanded = true
                scrollDelta = 0f
            } else if (expanded && scrollDelta <= -threshold) {
                expanded = false
                scrollDelta = 0f
            }
            expanded
        }
    }

    BackHandler(enabled = !state.isComplete) { }

    ExpressiveScaffold(
        snackbarHost = {
            SnackBarHost(
                hostState = snackBarHost,
                modifier = Modifier.let { if (state.isComplete) it else it.safeDrawingPadding() })
        },
        topBar = {
            Box(Modifier.then(probe("exec.titleBar"))) {
                PageTopBar(
                    title = state.title ?: stringResource(R.string.action),
                    onBack = actions.onBack,
                    scrollBehavior = scrollBehavior,
                    actions = {
                        val saveLabel = stringResource(R.string.save_log)
                        // COUI's IconButton carries no container colour, so the glyph sits on the
                        // bar instead of in a surfaceContainerHighest disc (UI-DEFECTS D-06).
                        // One bridge instead of two branches: the COUI skin draws the bare
                        // icon while the Material skin keeps its stock ripple disc.
                        ExpressiveIconButton(onClick = actions.onSaveLog) {
                            ExpressiveIcon(imageVector = Icons.Filled.Save, contentDescription = saveLabel)
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            if (state.isComplete) {
                val fabOffset = Modifier.padding(
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                            WindowInsets.captionBar.asPaddingValues().calculateBottomPadding(),
                )
                // COUI has no extended FAB, so its branch is a pill Button; the Material one keeps
                // the collapsible small extended FAB it always had.
                ExpressiveExtendedFab(
                    onClick = actions.onClose,
                    icon = Icons.Filled.Close,
                    text = stringResource(R.string.close),
                    modifier = fabOffset,
                    expanded = fabExpanded,
                )
            }
        },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal)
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
                .then(probe("exec.page"))
        ) {
            LaunchedEffect(state.text) {
                scrollState.animateScrollTo(scrollState.maxValue)
            }
            Spacer(Modifier.height(innerPadding.calculateTopPadding()))
            if (LocalUiSkin.current == UiSkin.Coui) {
                CouiText(
                    text = state.text,
                    modifier = Modifier.padding(8.dp).then(probe("exec.card.log")),
                    style = COUITheme.textStyles.bodyS,
                    color = COUITheme.colorScheme.labelPrimary,
                    fontFamily = FontFamily.Monospace,
                )
            } else {
                Text(
                    modifier = Modifier.padding(8.dp).then(probe("exec.card.log")),
                    text = state.text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            state.resultNotice?.let {
                Box(Modifier.then(probe("exec.card.notice"))) { ResultNoticeMaterial(it) }
            }
            Spacer(
                Modifier
                    .height(
                        16.dp + navBars.calculateBottomPadding() + captionBar.calculateBottomPadding()
                    )
                    .then(probe("exec.bottom"))
            )
        }
    }
}

@Composable
private fun ResultNoticeMaterial(notice: ActionResultNotice) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (notice.kind) {
        ActionResultKind.SUCCESS -> colors.secondaryContainer to colors.onSecondaryContainer
        ActionResultKind.NOT_APPLICABLE -> colors.tertiaryContainer to colors.onTertiaryContainer
        ActionResultKind.FAILURE -> colors.errorContainer to colors.onErrorContainer
    }
    ExpressiveSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = container,
        contentColor = content,
    ) {
        Text(
            text = notice.text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}