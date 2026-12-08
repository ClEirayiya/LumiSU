package me.weishu.claudsu.ui.util

import android.system.Os

/**
 * The two facts the install page needs about the running kernel.
 *
 * They used to come from the temporary-root engine, which meant removing that feature would
 * have silently blanked two rows of the page. A fact about the kernel does not belong to an
 * install method: both of these are one read of something the kernel already publishes.
 */
internal object RunningKernel {
    /** The release string as the device reports it, or "" when even that is unavailable. */
    fun release(): String = runCatching { Os.uname().release }.getOrDefault("")

    /** Whether `claudsu` is in `/proc/modules`: the question C4 asks on the install page. */
    fun moduleLoaded(): Boolean = runCatching {
        java.io.File("/proc/modules").useLines { lines ->
            lines.any { it.startsWith("claudsu ") }
        }
    }.getOrDefault(false)
}
