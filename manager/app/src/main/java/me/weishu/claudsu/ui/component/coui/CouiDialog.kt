package me.weishu.claudsu.ui.component.coui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.CardDefaults
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.suqi8.coui.kmp.theme.Colors
import io.github.suqi8.coui.kmp.theme.LocalContentColor
import io.github.suqi8.coui.kmp.theme.TextStyles

/**
 * A modal dialog drawn with COUI's card, in a full-screen window.
 *
 * Two constraints shaped this. COUI's own dialog builders take their title and summary as plain
 * Strings, and the two callers here hand over composables - one of them puts a text field in the
 * body - so the content slots have to stay slots. And the window must be full screen
 * ([DialogProperties.usePlatformDefaultWidth] off): a platform-sized window is centred and sized
 * by the framework, which makes anything measured inside it relative to that little window rather
 * than to the page, and the dialog geometry audit reads those coordinates.
 *
 * The palette is read in the calling composition and handed down instead of being read inside the
 * window. A dialog composes into its own window, and COUI's theme accessor falls back to its light
 * default when the window's scope is not the one the theme was installed in - which showed up on a
 * device as a white card on a black page.
 */
@Composable
fun CouiDialogFrame(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    cardProbeName: String? = null,
) {
    val scheme = COUITheme.colorScheme
    val textStyles = COUITheme.textStyles
    CouiDialogWindow(
        onDismissRequest = onDismissRequest,
        scheme = scheme,
        textStyles = textStyles,
        modifier = modifier,
        icon = icon,
        title = title,
        text = text,
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        cardProbeName = cardProbeName,
    )
}

@Composable
private fun CouiDialogWindow(
    onDismissRequest: () -> Unit,
    scheme: Colors,
    textStyles: TextStyles,
    modifier: Modifier,
    icon: (@Composable () -> Unit)?,
    title: (@Composable () -> Unit)?,
    text: (@Composable () -> Unit)?,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)?,
    cardProbeName: String?,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(scheme.mask.copy(alpha = 0.32f))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismissRequest,
                ),
            contentAlignment = Alignment.Center,
        ) {
            val cardModifier = if (cardProbeName == null) {
                Modifier
            } else {
                me.weishu.claudsu.ui.workspace.probe(cardProbeName)
            }
            Card(
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 24.dp)
                    .widthIn(max = 520.dp)
                    .then(cardModifier),
                cornerRadius = 26.dp,
                colors = CardDefaults.defaultColors(
                    color = scheme.card,
                    contentColor = scheme.labelPrimary,
                ),
            ) {
                // COUI's own Text reads COUI's content colour, which a card does not publish.
                CompositionLocalProvider(
                    LocalContentColor provides scheme.labelPrimary,
                    // Material callers hand over Material Text, which reads its own content colour.
                    androidx.compose.material3.LocalContentColor provides scheme.labelPrimary,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        icon?.invoke()
                        title?.invoke()
                        text?.invoke()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            dismissButton?.invoke()
                            confirmButton()
                        }
                    }
                }
            }
        }
    }
}
