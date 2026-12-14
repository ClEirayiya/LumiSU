package me.weishu.claudsu.screenshot

import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class DeviceIdentityResourcesTest {
    private fun strings(locale: String): Map<String, String> {
        val path = File("src/main/res/$locale/device_identity.xml")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(path)
        val nodes = root.getElementsByTagName("string")
        return (0 until nodes.length).associate { index ->
            val element = nodes.item(index) as Element
            element.getAttribute("name") to element.textContent
        }
    }
    @Test fun bilingualKeysAndScopeAreExplicitAndNonempty() {
        val english = strings("values")
        val chinese = strings("values-zh-rCN")
        assertEquals(english.keys, chinese.keys)
        assertTrue(english.size >= 40)
        for (locale in listOf(english, chinese)) {
            assertTrue(locale.values.all { it.isNotBlank() })
            val cpu = locale.getValue("device_identity_cpu_scope")
            assertTrue(cpu.contains("HAL"))
            assertTrue(cpu.contains("ABI"))
            assertTrue(cpu.contains("ro.soc.manufacturer/model"))
            assertTrue(locale.getValue("device_identity_cpuinfo_summary").contains("ro.hardware"))
            assertTrue(locale.getValue("device_identity_restore_hint").contains("cpuinfo"))
            assertTrue(locale.getValue("device_identity_cleanup_unknown").contains("Hardware"))
            assertTrue(locale.getValue("device_identity_residual_warning").contains("Hardware"))
            for (key in listOf("fully_applied", "properties_residual", "cpuinfo_mounted", "cpuinfo_hidden",
                "cpuinfo_recovery_pending", "cpuinfo_residual", "error_whitespace")) {
                assertTrue(locale.getValue("device_identity_$key").isNotBlank())
            }
            assertTrue(locale.getValue("device_identity_error_fingerprint").contains("brand/product/device:release/id/incremental:type/tags"))
        }
        assertTrue(english.getValue("device_identity_bytes").contains("%1\$d"))
        assertTrue(chinese.getValue("device_identity_bytes").contains("%2\$d"))
    }
}
