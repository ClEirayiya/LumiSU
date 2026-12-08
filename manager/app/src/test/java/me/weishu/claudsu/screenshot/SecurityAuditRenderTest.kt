package me.weishu.claudsu.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import me.weishu.claudsu.ui.UiMode
import me.weishu.claudsu.ui.UiSkin
import me.weishu.claudsu.ui.screen.security.SecurityAuditPanel
import me.weishu.claudsu.ui.screen.security.SecurityAuditUiState
import me.weishu.claudsu.ui.theme.AppSettings
import me.weishu.claudsu.ui.theme.ColorMode
import me.weishu.claudsu.ui.theme.LumiSUTheme
import me.weishu.claudsu.ui.util.Decision
import me.weishu.claudsu.ui.util.EventKind
import me.weishu.claudsu.ui.util.PolicyRule
import me.weishu.claudsu.ui.util.SecurityEvent
import me.weishu.claudsu.ui.util.SecurityMode
import org.junit.Test

/**
 * D1 / D2: the security centre's three states - nothing yet, some decisions, and the
 * whitelist being edited. The events are the same five samples the report quotes.
 */
class SecurityAuditRenderTest : RenderTestBase(widthDp = 424, heightDp = 1400) {
    private val hash = "9f2c8d1e4b6a0f3c5e7d9b1a2c4e6f8091a3b5c7d9e1f3a5b7c9d1e3f5a7b9c1"

    private val events = listOf(
        SecurityEvent(
            1_764_000_000_123, EventKind.MODULE_LOAD, 4312, 10123, "com.example.mod",
            "/data/app/~~x/lib/arm64/libx.so", hash, "vendor_dlkm_foo",
            Decision(allow = false, reason = "not-whitelisted"),
        ),
        SecurityEvent(
            1_764_000_000_456, EventKind.POWER, 990, 0, null, "/system/bin/init", null, "reboot",
            Decision(allow = true, reason = "system"),
        ),
        SecurityEvent(
            1_764_000_000_789, EventKind.MODULE_LOAD, 4500, 10087, "com.example.app",
            "/data/local/tmp/x.ko", hash, "claudsu",
            Decision(allow = true, reason = "whitelisted"),
        ),
        SecurityEvent(
            1_764_000_001_012, EventKind.POWER, 4611, 10456, "com.example.backup",
            "/data/local/tmp/backup.sh", null, "reboot",
            Decision(allow = true, reason = "allowed-once"), interpreter = "/system/bin/sh",
        ),
        SecurityEvent(
            1_764_000_001_345, EventKind.POWER, 4700, 10500, "com.example.tool",
            "/system/bin/sh", null, "poweroff",
            Decision(allow = true, reason = "observed:not-whitelisted"), interpreter = "/system/bin/sh",
        ),
    )

    private val rules = listOf(
        PolicyRule(EventKind.MODULE_LOAD, "claudsu", hash, allow = true),
        PolicyRule(EventKind.MODULE_LOAD, "vendor_dlkm_foo", null, allow = false),
        PolicyRule(EventKind.POWER, "com.example.backup", allow = true, once = true),
        PolicyRule(EventKind.POWER, "com.example.tool", allow = false),
    )

    private fun render(name: String, state: SecurityAuditUiState) {
        paparazzi.at(424, 1400)
        paparazzi.snapshot(name = name) {
            LumiSUTheme(
                appSettings = AppSettings(
                    colorMode = ColorMode.DARK,
                    keyColor = 0,
                    paletteStyle = PaletteStyle.TonalSpot,
                    colorSpec = ColorSpec.SpecVersion.SPEC_2021,
                ),
                uiMode = UiMode.Material,
                skin = UiSkin.Coui,
            ) {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(22.dp),
                ) {
                    SecurityAuditPanel(state, onRevoke = {})
                }
            }
        }
    }

    @Test
    fun empty() {
        render("security_audit_empty_w424", SecurityAuditUiState(mode = SecurityMode.OBSERVE))
    }

    @Test
    fun events() {
        render(
            "security_audit_events_w424",
            SecurityAuditUiState(mode = SecurityMode.OBSERVE, events = events),
        )
    }

    @Test
    fun rules() {
        render(
            "security_audit_rules_w424",
            SecurityAuditUiState(mode = SecurityMode.ENFORCE, events = events.take(2), rules = rules),
        )
    }
}
