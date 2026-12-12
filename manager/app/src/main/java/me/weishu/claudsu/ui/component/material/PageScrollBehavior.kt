package me.weishu.claudsu.ui.component.material

import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import io.github.suqi8.coui.kmp.basic.COUIScrollBehavior
import io.github.suqi8.coui.kmp.basic.ScrollBehavior
import me.weishu.claudsu.ui.LocalUiSkin
import me.weishu.claudsu.ui.UiSkin

/**
 * One scroll behaviour for both title-bar families.
 *
 * Material3 and COUI each own a scroll-behaviour class, and each bar writes its measured height
 * into the state of the behaviour it was given when it composes. A list that attaches the
 * Material3 connection while COUI draws the bar therefore keeps the Material3 sentinel limit
 * (-Float.MAX_VALUE) and swallows every upward pixel, so the page cannot scroll at all.
 *
 * Each page remembers one of these, hands the same object to [PageTopBar] and attaches
 * [nestedScrollConnection]; the getter forwards to whichever bar is actually composing.
 */
class PageScrollBehavior(
    val material: TopAppBarScrollBehavior,
    val coui: ScrollBehavior,
    private val couiActive: Boolean,
) {
    /**
     * True while a [PageTopBar] for the running skin is in composition. Only a composed bar
     * writes a real height limit into its state; without one the behaviour would consume against
     * its sentinel limit and freeze the list.
     */
    private var barPresent: Boolean by mutableStateOf(false)

    /** Called from [PageTopBar] while it is part of the composition. */
    fun attachBar() {
        barPresent = true
    }

    /** Called from [PageTopBar] when it leaves the composition. */
    fun detachBar() {
        barPresent = false
    }

    val nestedScrollConnection: NestedScrollConnection
        get() = when {
            !barPresent -> NoBarConnection
            couiActive -> coui.nestedScrollConnection
            else -> material.nestedScrollConnection
        }

    private companion object {
        /** A connection that claims nothing, so the list receives every pixel. */
        val NoBarConnection: NestedScrollConnection = object : NestedScrollConnection {}
    }
}

/** Remembers the behaviour pair for the skin that is running right now. */
@Composable
fun rememberPageScrollBehavior(): PageScrollBehavior {
    val couiActive = LocalUiSkin.current == UiSkin.Coui
    val material = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val coui = COUIScrollBehavior()
    return remember(material, coui, couiActive) { PageScrollBehavior(material, coui, couiActive) }
}
