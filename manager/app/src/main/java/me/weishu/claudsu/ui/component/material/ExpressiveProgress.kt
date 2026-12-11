package me.weishu.claudsu.ui.component.material

import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.component.coui.CouiLoadingIndicator
import me.weishu.claudsu.ui.component.coui.CouiProgressIndicator

/**
 * The indefinite spinner, drawn by whichever widget set is running.
 *
 * Material's expressive `LoadingIndicator` is a morphing polygon that belongs to Material only;
 * COUI has its own ring. Both are the same size and both block the same way, so a page only has
 * to ask for "the spinner" and gets the one its skin owns.
 */
@Composable
fun ExpressiveLoadingIndicator(modifier: Modifier = Modifier) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiLoadingIndicator(modifier)
        return
    }
    LoadingIndicator(modifier = modifier)
}

/**
 * The determinate ring used inside a download button.
 *
 * Material's wavy variant animates its own amplitude, COUI's ring is plain, but both take a
 * fraction of progress and both are sized by the caller, which is all the button needs.
 */
@Composable
fun ExpressiveProgressIndicator(progress: () -> Float, modifier: Modifier = Modifier) {
    if (LocalUiSkin.current == UiSkin.Coui) {
        CouiProgressIndicator(progress = progress(), modifier = modifier)
        return
    }
    CircularWavyProgressIndicator(progress = progress, modifier = modifier)
}
