package me.weishu.claudsu.ui

/**
 * Which widget set draws a screen.
 *
 * [UiSkin.Coui] replaces the widget set only where COUI widgets actually exist: the workspace
 * shell (overview, authorization, modules, preferences) branches on
 * `LocalThemeTokens.current.isCoui` and draws COUI cards, rows and the floating capsule.
 *
 * Every other screen in the app dispatches on [UiMode] alone and has just two implementations,
 * Material and Miuix. Drawing those through the Miuix widget set while the theme supplies
 * COUI's palette produced unreadable pages: Miuix `Card` keeps its own corner radius and row
 * metrics, so COUI-coloured Miuix cards came out as tall pills with rows overlapping and the
 * last row clipped (UI-DEFECTS D-01, the log page in screenshot A).
 *
 * So a COUI theme always renders non-workspace screens through the Material widget set, which
 * inherits COUI's palette, type scale and corner ladder from `LumiSUTheme` - the mapping in
 * `rememberCouiMaterialScheme` / `rememberCouiMaterialTypography` / `rememberCouiMaterialShapes`
 * exists for exactly this reason. Workspace pages are unaffected: they never read this value.
 */
fun rendererMode(mode: UiMode, skin: UiSkin): UiMode =
    if (skin == UiSkin.Coui) UiMode.Material else mode
