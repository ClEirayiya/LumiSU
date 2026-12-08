package me.weishu.claudsu.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

/** Layout selection is independent from the palette and never changes root policy. */
enum class InterfaceStyle(val id: String) {
    Workspace("workspace"), Studio("studio");
    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: Workspace
    }
}
val LocalInterfaceStyle = staticCompositionLocalOf { InterfaceStyle.Workspace }

/** Avoid duplicate probes on rapid re-entry without introducing a polling job. */
class RefreshWindow(private val minimumIntervalMillis: Long = 1_500) {
    private var lastStarted = Long.MIN_VALUE
    fun acquire(nowMillis: Long, force: Boolean = false): Boolean {
        if (!force && lastStarted != Long.MIN_VALUE && nowMillis >= lastStarted && nowMillis - lastStarted < minimumIntervalMillis) return false
        lastStarted = nowMillis
        return true
    }
}