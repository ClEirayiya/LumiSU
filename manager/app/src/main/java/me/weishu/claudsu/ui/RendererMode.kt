package me.weishu.claudsu.ui

/**
 * Which widget set draws a screen.
 *
 * COUI is a full skin now: every page's Material implementation branches on
 * `LocalUiSkin.current == UiSkin.Coui` and swaps in COUI widgets where COUI has one — the
 * scaffold, the title bar, the list rows, the cards, the switches, the dropdowns, the text
 * fields. A page therefore renders as COUI without a third implementation per screen.
 *
 * What is left of the old folding rule is only the choice between Material and Miuix. Miuix
 * cannot draw a COUI page: COUI-coloured Miuix cards came out as tall pills with rows
 * overlapping and the last row clipped (UI-DEFECTS D-01, the log page in screenshot A), because
 * Miuix `Card` keeps its own corner radius and row metrics. So a COUI theme still answers
 * "Material" here and the Material implementation does the COUI drawing itself; the palette,
 * type scale and corner ladder reach it through `LumiSUTheme`.
 */
fun rendererMode(mode: UiMode, skin: UiSkin): UiMode =
    if (skin == UiSkin.Coui) UiMode.Material else mode
