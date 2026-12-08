package me.weishu.claudsu.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Which visual theme is running.
 *
 * The name is historical - it used to be a *skin*, a coat of paint over the Material tree,
 * and it is now a full theme: colour, type, shape, motion and interaction response. The
 * enum is not a [UiMode] because:
 *
 *  * a **mode** decides which widget set draws a screen (Miuix or Material) and is read by
 *    twenty-three exhaustive `when` blocks; adding a value there breaks every one of them;
 *  * a **theme** decides what those widgets look like, and every part of it flows through
 *    [me.weishu.claudsu.ui.theme.LocalThemeTokens] and `MaterialTheme`/`MiuixTheme`.
 *
 * So `(material, flclash)` is "the Material renderer wearing the FlClash theme", and
 * `(miuix, classic)` is "the miuix renderer wearing the Workspace theme". Any combination is
 * valid, which is what makes the two axes worth keeping apart.
 *
 * The stored value is `ui_skin`; the old names stay so an existing install keeps its choice.
 */
enum class UiSkin(val value: String) {

    /** The Workspace/Studio theme: Atelier palettes, editorial type, 0.972 press depth. */
    Classic("classic"),

    /**
     * The glass treatment, kept in the tree but not offered.
     *
     * It is hidden rather than deleted: [GLASS_AVAILABLE] is false, and [fromValue] folds a
     * stored `glass` back to [Classic] so nobody is stuck on a theme they can no longer
     * change. Flip the flag to bring it back.
     */
    Glass("glass"),

    /**
     * The FlClash theme, ported from `chen08209/FlClash` and `chen08209/prism_ui`.
     *
     * Complete: iOS system blue as its seed with eight system swatches, Dynamic Type's
     * thirteen-step scale with zero letter-spacing, the 4/8/16/20/28 corner ladder plus the
     * 26 dp list group and 34 dp alert, SwiftUI's `.smooth` easing and `.snappy` spring, a
     * 0.96 press depth, a four-level surface ladder and an AMOLED transform.
     *
     * See [me.weishu.claudsu.ui.theme.FlClashTheme].
     */
    FlClash("flclash"),

    /**
     * The COUI theme: the ColorOS 17 component kit (`io.github.suqi8.coui.kmp`).
     *
     * The only theme that replaces the *widget set* rather than only the tokens: panels
     * become COUI `Card` + `CardListGroup`, rows become `SwitchPreference` /
     * `ArrowPreference`, and the bottom bar becomes a `FloatingNavigationBar`. Its palette is
     * COUI's own (111 slots, default family `Blue` = `#0080FF` light / `#1A8CFF` dark), its
     * type is COUI's 20 Dynamic-Type-like steps, and light/dark follows the app's existing
     * control through COUI's `ColorSchemeMode`.
     *
     * See [me.weishu.claudsu.ui.theme.CouiTheme].
     */
    Coui("coui");

    companion object {
        /** Whether the glass theme is offered to the user right now. */
        const val GLASS_AVAILABLE = false

        /**
         * The rows the interface picker offers, as storage indices into [choiceOf].
         *
         * The indices themselves never move - 0 is Miuix, 1 is Material, 2 is glass, 3 is
         * FlClash - so a stored choice keeps its meaning when the glass flag is flipped.
         */
        val PICKER_INDICES: List<Int> = buildList {
            add(0) // Miuix renderer
            add(1) // Material renderer
            if (GLASS_AVAILABLE) add(2) // Liquid glass
            add(3) // FlClash theme
            add(4) // COUI theme
        }

        /** The storage index a screen should highlight for the current mode and theme. */
        fun choiceOf(uiMode: String, skin: String): Int = when {
            skin == Coui.value -> 4
            skin == Glass.value -> 2
            skin == FlClash.value -> 3
            uiMode == UiMode.Material.value -> 1
            else -> 0
        }

        fun fromValue(value: String): UiSkin = when (value) {
            Coui.value -> Coui
            FlClash.value -> FlClash
            Glass.value -> if (GLASS_AVAILABLE) Glass else Classic
            else -> Classic
        }

        val DEFAULT_VALUE = Classic.value
    }
}

val LocalUiSkin = staticCompositionLocalOf { UiSkin.Classic }