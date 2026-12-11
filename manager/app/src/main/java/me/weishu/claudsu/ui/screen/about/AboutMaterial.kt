package me.weishu.claudsu.ui.screen.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.FixedScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.PageTopBar
import me.weishu.claudsu.ui.component.material.ExpressiveScaffold
import me.weishu.claudsu.ui.component.material.SegmentedColumn
import me.weishu.claudsu.ui.component.material.SegmentedItemContainer
import me.weishu.claudsu.ui.component.material.SegmentedListItem
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.COUITheme
import me.weishu.claudsu.ui.workspace.probe

@Composable
fun AboutScreenMaterial(
    state: AboutUiState,
    actions: AboutScreenActions,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val coui = LocalUiSkin.current == UiSkin.Coui

    ExpressiveScaffold(
        topBar = {
            PageTopBar(
                title = state.title,
                onBack = actions.onBack,
                scrollBehavior = scrollBehavior
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(80.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.lumisu_icon),
                            contentDescription = null,
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit
                        )
                    }
                    if (coui) {
                        val scheme = COUITheme.colorScheme
                        val styles = COUITheme.textStyles
                        CouiText(
                            state.appName,
                            modifier = Modifier.padding(top = 12.dp),
                            style = styles.headlineM,
                            color = scheme.labelPrimary,
                        )
                        CouiText(state.versionName, style = styles.bodyM, color = scheme.labelSecondary)
                    } else {
                        Text(
                            modifier = Modifier.padding(top = 12.dp),
                            text = state.appName,
                            fontWeight = FontWeight.Medium,
                            fontSize = MaterialTheme.typography.headlineMedium.fontSize
                        )
                        Text(
                            text = state.versionName,
                            fontSize = MaterialTheme.typography.bodyMedium.fontSize
                        )
                    }
                }
            }
            item {
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    content = state.links.mapIndexed { index, linkInfo ->
                        {
                            // The probe wraps the row rather than living inside it: the row is a
                            // library composable, and this Box takes exactly the row's size.
                            Box(Modifier.then(probe("about.link_row_$index"))) {
                                SegmentedListItem(
                                    onClick = { actions.onOpenLink(linkInfo.url) },
                                    headlineContent = { Text(linkInfo.fullText) }
                                )
                            }
                        }
                    }
                )
            }
            item {
                SegmentedColumn(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    title = state.developersTitle,
                    content = state.developers.mapIndexed { index, developer ->
                        {
                            // Display only: SegmentedItemContainer draws the row surface without any
                            // clickable modifier, so there is no ripple and no trailing arrow.
                            SegmentedItemContainer(
                                modifier = Modifier
                                    .heightIn(min = DeveloperRowMinHeight, max = DeveloperRowMaxHeight)
                                    .then(probe("about.dev_row_$index")),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    DeveloperAvatar(developer.avatar)
                                    if (coui) {
                                        CouiText(
                                            developer.name,
                                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                                            style = COUITheme.textStyles.bodyL,
                                            color = COUITheme.colorScheme.labelPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    } else {
                                        Text(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(start = 12.dp),
                                            text = developer.name,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                )
                Spacer(
                    Modifier.height(
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
                                WindowInsets.captionBar.asPaddingValues().calculateBottomPadding()
                    )
                )
            }
        }
    }
}
