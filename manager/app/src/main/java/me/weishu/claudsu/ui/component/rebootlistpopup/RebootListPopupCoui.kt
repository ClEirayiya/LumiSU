package me.weishu.claudsu.ui.component.rebootlistpopup

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.CsuIsValid
import me.weishu.claudsu.ui.component.dialog.rememberConfirmDialog
import me.weishu.claudsu.ui.workspace.probe
import kotlin.math.roundToInt
import me.weishu.claudsu.ui.component.material.ExpressiveIcon
import me.weishu.claudsu.ui.component.material.ExpressiveIconButton

/** Test handle for the header icon, so a test can open the sheet the way a finger does. */
internal const val RebootAnchorTag = "menu.reboot.anchor"

/**
 * The reboot menu under the COUI theme, drawn as a bottom sheet.
 *
 * Two things were wrong with the centred dialog it replaces, and both are structural rather than
 * cosmetic:
 *
 *  * **It was a centred card that filled the width.** On a 424 dp phone that is ~368 dp of opaque
 *    card in the middle of the page for six short rows - "又大又白". A sheet is the shape this
 *    menu actually is: it rises from the edge, it is inset by 24 dp, it never exceeds 60 % of the
 *    page, and dismissing it is a downward gesture rather than a tap on a scrim behind it.
 *  * **It read its colours inside the dialog window.** A `Dialog` composes into a new window with
 *    its own theme scope; when that scope is not the COUI one, `COUITheme.colorScheme` silently
 *    answers with the *light* default and the card turns white on a black page - which is exactly
 *    what the phone showed while the render audit, running inside the themed composition, showed a
 *    dark card. The tokens are therefore read here at the host and passed into the window, so the
 *    sheet cannot depend on what the window happens to inherit.
 *
 * The two groups are separate cards: the six reboots, then a gap, then Cancel. `download` and `edl`
 * are destructive enough to be drawn in the theme's error colour instead of the label colour.
 *
 * [initiallyExpanded] exists for the render and geometry audits only; production keeps the default
 * and opens the sheet by tapping the header icon.
 */
@Composable
fun RebootListPopupCoui(initiallyExpanded: Boolean = false) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var requestedReason by remember { mutableStateOf("") }
    val restart = rememberRebootAction()
    val confirm = rememberConfirmDialog(onConfirm = { restart(requestedReason) })
    val title = stringResource(R.string.reboot_confirm_title)
    val summary = stringResource(R.string.reboot_confirm_summary)
    val options = getRebootListOption()

    val scheme = COUITheme.colorScheme
    val sheet = RebootSheetColors(
        card = scheme.card,
        title = scheme.labelPrimary,
        label = scheme.labelPrimary,
        secondary = scheme.labelSecondary,
        danger = scheme.error,
        divider = scheme.divider,
        scrim = Color.Black,
    )
    val rowStyle = COUITheme.textStyles.bodyL

    CsuIsValid {
        Box {
            ExpressiveIconButton(
                onClick = { expanded = true },
                modifier = Modifier.testTag(RebootAnchorTag).then(probe("menu.reboot.anchor")),
            ) {
                ExpressiveIcon(
                    Icons.Filled.PowerSettingsNew,
                    contentDescription = stringResource(R.string.reboot),
                    tint = scheme.labelPrimary,
                )
            }
            if (expanded) {
                RebootSheet(
                    options = options,
                    colors = sheet,
                    rowStyle = rowStyle,
                    onDismiss = { expanded = false },
                    onPick = { option ->
                        val label = option.label
                        expanded = false
                        requestedReason = option.reason
                        confirm.showConfirm(title = title, content = "$label\n\n$summary")
                    },
                )
            }
        }
    }
}

/** A colour set read at the host, so the dialog window cannot fall back to the light palette. */
internal data class RebootSheetColors(
    val card: Color,
    val title: Color,
    val label: Color,
    val secondary: Color,
    val danger: Color,
    val divider: Color,
    val scrim: Color,
)

/** One row of the sheet: the label is resolved here because `stringResource` needs a composition. */
internal data class RebootSheetOption(
    val label: String,
    val reason: String,
) {
    val dangerous: Boolean get() = reason == "download" || reason == "edl"
}

@Composable
private fun RebootSheet(
    options: List<RebootListOption>,
    colors: RebootSheetColors,
    rowStyle: TextStyle,
    onDismiss: () -> Unit,
    onPick: (RebootSheetOption) -> Unit,
) {
    val labels = options.map { stringResource(it.labelRes) }
    val resolved = options.mapIndexed { index, option ->
        RebootSheetOption(label = labels[index], reason = option.reason)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        RebootSheetPanel(
            options = resolved,
            colors = colors,
            rowStyle = rowStyle,
            onDismiss = onDismiss,
            onPick = onPick,
        )
    }
}

/**
 * The sheet itself, without the window around it.
 *
 * Split out so the long screenshot can draw the very same content inside a page instead of inside a
 * dialog window - a dialog takes the device's screen height, which is why a 2400 dp canvas rendered
 * through `Dialog` cut the sheet off at 900 dp.
 */
@Composable
internal fun RebootSheetPanel(
    options: List<RebootSheetOption>,
    colors: RebootSheetColors,
    rowStyle: TextStyle,
    onDismiss: () -> Unit,
    onPick: (RebootSheetOption) -> Unit,
    animate: Boolean = true,
) {
    val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.6f).dp
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    if (animate) {
        LaunchedEffect(Unit) { progress.animateTo(1f, tween(durationMillis = 180)) }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim.copy(alpha = 0.32f * progress.value))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 24.dp)
                .offset { IntOffset(0, ((1f - progress.value) * 160f).roundToInt()) }
                .heightIn(max = maxHeight)
                .then(probe("menu.reboot.sheet")),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.card)
                    // probed before the padding, so the node below is the card the user sees
                    .then(probe("menu.reboot.card"))
                    // 12 dp of card padding, so the first and last rows keep the same breathing
                    // room the gate asks for instead of the text sitting on the rounded edge.
                    .padding(vertical = 12.dp),
            ) {
                options.forEachIndexed { index, option ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp, max = 56.dp)
                            .clickable { onPick(option) }
                            .then(probe("menu.reboot.item.$index"))
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = option.label,
                            style = rowStyle,
                            color = if (option.dangerous) colors.danger else colors.label,
                            maxLines = 1,
                        )
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.divider)
                        .then(probe("menu.reboot.divider")),
                )
            }

            Spacer(Modifier.height(12.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(colors.card)
                    .then(probe("menu.reboot.card.cancel"))
                    .padding(vertical = 12.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp, max = 56.dp)
                        .clickable(onClick = onDismiss)
                        .then(probe("menu.reboot.action.cancel"))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = stringResource(android.R.string.cancel),
                        style = rowStyle,
                        color = colors.secondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
