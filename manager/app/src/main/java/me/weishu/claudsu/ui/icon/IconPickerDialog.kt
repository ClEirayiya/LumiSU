package me.weishu.claudsu.ui.icon

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import me.weishu.claudsu.ui.component.material.ExpressiveDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.weishu.claudsu.R
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

/**
 * Fifteen icons, four to a row, each one the actual adaptive icon the launcher would show.
 *
 * The preview is the same `drawable-nodpi/icon_variant_XX` the alias points at, so what is
 * picked here is what the home screen gets — no separate thumbnail set to drift out of date.
 */
@Composable
fun IconPickerDialog(
    selected: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    ExpressiveDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_app_icon)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AppIcons.entries.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { entry ->
                            IconChoice(
                                entry = entry,
                                selected = entry.id == selected,
                                onClick = { onPick(entry.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        // Keep the last row's cells the same width as the others.
                        repeat(4 - row.size) {
                            Column(Modifier.weight(1f)) {}
                        }
                    }
                }
            }
        },
        confirmButton = {
            ExpressiveTextButton(text = stringResource(android.R.string.cancel), onClick = onDismiss)
        },
    )
}

@Composable
private fun IconChoice(
    entry: AppIcons.Entry,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The foreground is full-bleed with transparent corners, so the paper colour has to be
        // painted underneath or the preview would be a circle of art on the dialog surface.
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(colorResource(entry.background))
                .border(if (selected) 3.dp else 1.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(entry.preview),
                contentDescription = stringResource(entry.label),
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = stringResource(entry.label),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
