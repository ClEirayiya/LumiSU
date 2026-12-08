package me.weishu.claudsu.ui.workspace

import androidx.compose.runtime.Composable

/** Studio keeps a top command deck; Workspace uses an icon-led bottom dock. */
@Composable
fun StudioShell(initialPage: Int, onPageChanged: (Int) -> Unit) =
    InterfaceShell(initialPage, true, onPageChanged)
