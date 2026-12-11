package me.weishu.claudsu.ui.component.material

import me.weishu.claudsu.ui.workspace.probe

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiDialogFrame
import me.weishu.claudsu.ui.component.coui.CouiTextButton
import io.github.suqi8.coui.kmp.basic.Text as CouiText
import io.github.suqi8.coui.kmp.theme.COUITheme
import me.weishu.claudsu.ui.component.material.ExpressiveTextButton

/**
 * The app's one dialog shell.
 *
 * On Material and Miuix it is the same `AlertDialog` it always was, every argument forwarded. On
 * COUI it becomes a full-screen card drawn by COUI: COUI's own dialog builders only accept a
 * String title and summary, and the callers here pass composables - one of them a text field - so
 * the content has to stay in slots. The buttons are the caller's own composables and are laid out
 * here rather than being handed to a COUI button, which would have required them to be Strings.
 */
@Composable
fun ExpressiveDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
    cardProbeName: String? = null,
) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiDialogFrame(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            icon = icon,
            title = title,
            text = text,
            confirmButton = confirmButton,
            dismissButton = dismissButton,
            cardProbeName = cardProbeName,
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = containerColor,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = properties,
    )
}

/**
 * The two-button confirmation.
 *
 * Every probe key on the title, the body and the two actions is unchanged; on COUI the card itself
 * gets one too, because the geometry audit addresses the card by name and a COUI dialog is
 * full-screen, so a page-relative probe is the only way to measure it.
 */
@Composable
fun ExpressiveConfirmDialog(
    title: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    message: String? = null,
    dismissText: String? = null,
) {
    val coui = LocalUiSkin.current == UiSkin.Coui
    ExpressiveDialog(
        onDismissRequest = onDismiss,
        title = {
            if (coui) {
                CouiText(
                    title,
                    style = COUITheme.textStyles.headlineS,
                    color = COUITheme.colorScheme.labelPrimary,
                    modifier = probe("dlg.confirm.title"),
                )
            } else {
                Text(title, modifier = probe("dlg.confirm.title"))
            }
        },
        text = message?.let {
            {
                if (coui) {
                    CouiText(
                        it,
                        style = COUITheme.textStyles.bodyM,
                        color = COUITheme.colorScheme.labelSecondary,
                        modifier = probe("dlg.confirm.body"),
                    )
                } else {
                    Text(it, modifier = probe("dlg.confirm.body"))
                }
            }
        },
        confirmButton = {
            if (coui) {
                CouiTextButton(text = confirmText, onClick = onConfirm, modifier = probe("dlg.confirm.action.1"))
            } else {
                ExpressiveTextButton(text = confirmText, onClick = onConfirm, modifier = probe("dlg.confirm.action.1"))
            }
        },
        dismissButton = dismissText?.let {
            {
                if (coui) {
                    CouiTextButton(text = it, onClick = onDismiss, modifier = probe("dlg.confirm.action.0"))
                } else {
                    ExpressiveTextButton(text = it, onClick = onDismiss, modifier = probe("dlg.confirm.action.0"))
                }
            }
        },
        cardProbeName = if (coui) "dlg.confirm.card" else null,
    )
}
