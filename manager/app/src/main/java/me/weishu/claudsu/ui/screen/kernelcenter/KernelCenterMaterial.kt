package me.weishu.claudsu.ui.screen.kernelcenter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.component.material.TopBarBackButton
import me.weishu.claudsu.ui.workspace.probe
import me.weishu.claudsu.ui.component.material.expressiveTopAppBarColors

/**
 * The page owns its own `Scaffold` so it gets an opaque background and a real top bar.
 * A bare `Column` inside the navigation host would let the preferences list show
 * through — the mistake the keybox page made once already.
 */
@Composable
internal fun KernelCenterMaterial(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    // The glass skin paints the wash behind this scaffold, so the scaffold itself has to stop
    // painting over it. Everything else stays identical: same bar, same list, same numbers.
    val glass = LocalUiSkin.current == UiSkin.Glass

    ExpressiveScaffold(
        containerColor = if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            Box(Modifier.then(probe("kernel.titleBar"))) {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = { TopBarBackButton(onClick = onBack) },
                    colors = expressiveTopAppBarColors(
                        containerColor = if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
                    ),
                    scrollBehavior = scrollBehavior,
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .then(probe("kernel.page")),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
            }
        }
    }
}