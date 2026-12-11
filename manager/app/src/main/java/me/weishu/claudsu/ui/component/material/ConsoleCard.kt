package me.weishu.claudsu.ui.component.material

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiDivider
import me.weishu.claudsu.ui.component.coui.CouiListCard
import me.weishu.claudsu.ui.component.coui.CouiTextButton
import me.weishu.claudsu.ui.workspace.probe
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.COUITheme

/**
 * The four building blocks of a "console" page: a card, a line of text, a one-shot action and a
 * divider.
 *
 * Two pages (SUSFS and Zygisk) are walls of read-only facts with the occasional switch or button,
 * and both are measured by the geometry audits through probes on every card and inset. The two
 * widget sets disagree on where the card padding lives - Material wants it on the column the
 * caller writes, COUI's card already carries an inside margin - so a page that draws the card
 * itself has to branch on the skin at every card. These helpers take that branch once and keep
 * the probes at the same level on both skins, so the audit numbers stay comparable.
 *
 * The type scale is a role, not a size: [ConsoleTone] maps onto the ladder the running skin
 * actually has, and the mapping matches the one `CouiTheme` already uses to bridge the two
 * ladders (titleSmall is bodyL there, titleMedium is bodyXL, and so on). A console title is the
 * same number of sp on both skins; only the family drawing it changes.
 */

/** What a line of console text is, in the running skin's own scale. */
enum class ConsoleTone { Headline, Title, Body, Small, Label }

/** What a line reads against. */
enum class ConsoleTint { Primary, Secondary, Error }

/**
 * One card of a console page.
 *
 * [insetProbe] names the padded column inside the card, which is what the audits measure against
 * the card rectangle; putting it here rather than at each call site keeps that probe on the same
 * node on both skins.
 */
@Composable
fun ConsoleCard(
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    insetProbe: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inset = if (insetProbe == null) Modifier else Modifier.then(probe(insetProbe))
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiListCard(modifier = modifier.fillMaxWidth()) {
            Column(
                modifier = inset,
                verticalArrangement = Arrangement.spacedBy(spacing),
                content = content,
            )
        }
        return
    }
    androidx.compose.material3.Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp).then(inset),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
    }
}

@Composable
fun ConsoleDivider(modifier: Modifier = Modifier) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiDivider(modifier = modifier)
        return
    }
    androidx.compose.material3.HorizontalDivider(modifier = modifier)
}

/** A text-only action, in whichever widget set is running. */
@Composable
fun ConsoleAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiTextButton(text = text, onClick = onClick, modifier = modifier, enabled = enabled)
        return
    }
    androidx.compose.material3.TextButton(modifier = modifier, onClick = onClick, enabled = enabled) {
        androidx.compose.material3.Text(text)
    }
}

/**
 * One line of console text.
 *
 * [mono] is for the values that are paths, hashes and kernel names, which only line up in a
 * monospace face; the rest of the page is set in the skin's own body face.
 */
@Composable
fun ConsoleText(
    text: String,
    tone: ConsoleTone = ConsoleTone.Body,
    tint: ConsoleTint = ConsoleTint.Primary,
    mono: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        val styles = COUITheme.textStyles
        val scheme = COUITheme.colorScheme
        CouiText(
            text = text,
            modifier = modifier,
            style = when (tone) {
                ConsoleTone.Headline -> styles.bodyXL
                ConsoleTone.Title -> styles.bodyL
                ConsoleTone.Body -> styles.bodyM
                ConsoleTone.Small -> styles.bodyS
                ConsoleTone.Label -> styles.buttonS
            },
            color = when (tint) {
                ConsoleTint.Primary -> scheme.labelPrimary
                ConsoleTint.Secondary -> scheme.labelSecondary
                ConsoleTint.Error -> scheme.error
            },
            fontFamily = if (mono) FontFamily.Monospace else null,
        )
        return
    }
    val typography = MaterialTheme.typography
    androidx.compose.material3.Text(
        text = text,
        modifier = modifier,
        style = when (tone) {
            ConsoleTone.Headline -> typography.titleMedium
            ConsoleTone.Title -> typography.titleSmall
            ConsoleTone.Body -> typography.bodyMedium
            ConsoleTone.Small -> typography.bodySmall
            ConsoleTone.Label -> typography.labelMedium
        },
        color = when (tint) {
            ConsoleTint.Primary -> Color.Unspecified
            ConsoleTint.Secondary -> MaterialTheme.colorScheme.onSurfaceVariant
            ConsoleTint.Error -> MaterialTheme.colorScheme.error
        },
        fontFamily = if (mono) FontFamily.Monospace else null,
        fontWeight = when (tone) {
            ConsoleTone.Headline, ConsoleTone.Title -> FontWeight.Medium
            else -> null
        },
    )
}
