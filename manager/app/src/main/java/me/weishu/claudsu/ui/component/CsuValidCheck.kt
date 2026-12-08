package me.weishu.claudsu.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import me.weishu.claudsu.Natives

/**
 * Answers "is the CSU kernel interface usable?" without touching [Natives].
 *
 * Production leaves this null and the answer comes from the JNI library, exactly as before.
 * A render test cannot: `libclaudsu.so` is not on the host JVM's library path, so the first
 * read of [Natives] throws `UnsatisfiedLinkError` from the object's `init` block and takes
 * the whole composition with it. Naming the answer as a composition local keeps the native
 * call in one place instead of teaching every caller of [CsuIsValid] about hosts.
 *
 * `false` is honoured as a real answer, because a screen that hides its controls when the
 * kernel interface is missing is a state worth rendering too.
 */
val LocalCsuAvailability = staticCompositionLocalOf<Boolean?> { null }

@Composable
fun CsuIsValid(
    content: @Composable () -> Unit
) {
    val available = LocalCsuAvailability.current
        ?: (Natives.isManager && Natives.version != null)

    if (available) {
        content()
    }
}
