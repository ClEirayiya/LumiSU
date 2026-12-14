package me.weishu.claudsu.ui.component.bottombar

/** Physical placement, independent of locale, interface style and widget skin. */
enum class NavigationPosition(val value: String) {
    Auto("auto"), Bottom("bottom"), Left("left"), Right("right");

    val isRail: Boolean get() = this == Left || this == Right

    fun resolve(windowWidthDp: Float): NavigationPosition = when (this) {
        Auto -> if (windowWidthDp >= RAIL_MIN_WIDTH_DP) Left else Bottom
        else -> this
    }

    companion object {
        const val PREFERENCE_KEY = "navigation_position"
        const val RAIL_MIN_WIDTH_DP = 600f

        fun fromValue(value: String?): NavigationPosition = entries.firstOrNull { it.value == value } ?: Auto
    }
}
