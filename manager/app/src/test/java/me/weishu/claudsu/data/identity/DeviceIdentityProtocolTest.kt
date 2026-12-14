package me.weishu.claudsu.data.identity

import org.junit.Assert.*
import org.junit.Test

class DeviceIdentityProtocolTest {
    @Test fun statusIsStrictlyTypedAndKeepsRuntimeSeparateFromEnabled() {
        val value = DeviceIdentityProtocol.parseStatus(identityJson())
        assertTrue(value.enabled)
        assertFalse(value.propertiesActive)
        assertFalse(value.cpuinfoActive)
        assertEquals("model", value.config.model)
        for (invalid in listOf("{}", "[]", "true", identityJson().replace("\"enabled\":true", "\"enabled\":\"true\""),
            identityJson().replace("\"model\":\"model\"", "\"model\":null"),
            identityJson().replace("\"last_error\":\"\"", "\"last_error\":false"))) {
            assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.parseStatus(invalid) }
        }
    }

    @Test fun optionalFullReadbackNeverConfusesResidualActiveWithCompleteSuccess() {
        assertNull(DeviceIdentityProtocol.parseStatus(identityJson()).propertiesFullyApplied)
        val trueJson = identityJson().dropLast(1) + ",\"properties_fully_applied\":true}"
        val falseJson = trueJson.replace("\"properties_fully_applied\":true", "\"properties_fully_applied\":false")
        assertEquals(true, DeviceIdentityProtocol.parseStatus(trueJson).propertiesFullyApplied)
        assertEquals(false, DeviceIdentityProtocol.parseStatus(falseJson).propertiesFullyApplied)
        for (value in listOf("\"true\"", "null", "1", "{}")) {
            val invalid = identityJson().dropLast(1) + ",\"properties_fully_applied\":" + value + "}"
            assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.parseStatus(invalid) }
        }
    }

    @Test fun everyOptionalRuntimeFlagIsStrictAndAbsentRemainsUnknown() {
        val flags: Map<String, (DeviceIdentityStatus) -> Boolean?> = mapOf(
            "properties_residual" to { it.propertiesResidual },
            "cpuinfo_mounted" to { it.cpuinfoMounted },
            "cpuinfo_hidden" to { it.cpuinfoHidden },
            "cpuinfo_recovery_pending" to { it.cpuinfoRecoveryPending },
            "cpuinfo_residual" to { it.cpuinfoResidual },
            "cpuinfo_fully_applied" to { it.cpuinfoFullyApplied },
            "fully_applied" to { it.fullyApplied },
        )
        for ((key, get) in flags) {
            assertNull(key, get(DeviceIdentityProtocol.parseStatus(identityJson())))
            for (value in listOf(true, false)) {
                assertEquals(key, value, get(DeviceIdentityProtocol.parseStatus(identityJsonWith("\"$key\":$value"))))
            }
            for (invalid in listOf("\"true\"", "null", "1", "{}", "[]")) {
                assertThrows(key, IllegalArgumentException::class.java) {
                    DeviceIdentityProtocol.parseStatus(identityJsonWith("\"$key\":$invalid"))
                }
            }
        }
    }

    @Test fun surroundingWhitespaceIsRejectedWithoutTrimmingUserData() {
        for (field in DeviceIdentityField.entries) {
            val value = if (field == DeviceIdentityField.Fingerprint) "brand/product/device:14/ID/123:user/release-keys" else "User supplied value"
            for (bad in listOf(" $value", "$value ", "\u00a0$value", "$value\u3000", " ")) {
                val config = DeviceIdentityConfig(model = "model").withValue(field, bad)
                assertEquals(field.name, DeviceIdentityValidationError.SurroundingWhitespace,
                    DeviceIdentityValidator.validate(config)[field])
                assertEquals(bad, config.value(field))
                assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.setArguments(config) }
            }
        }
        assertTrue(DeviceIdentityValidator.validate(DeviceIdentityConfig(model = "User supplied value")).isEmpty())
        assertTrue(DeviceIdentityValidator.validate(DeviceIdentityConfig()).isEmpty())
    }

    @Test fun commandQuotesEveryArgumentIncludingDaemonAndEmptyValues() {
        assertEquals("''", DeviceIdentityProtocol.shellQuote(""))
        assertEquals("'a'\\''b'", DeviceIdentityProtocol.shellQuote("a'b"))
        val danger = "O'Reilly; " + '$' + "(id) & \"value\""
        val config = DeviceIdentityConfig(model = danger)
        val args = DeviceIdentityProtocol.setArguments(config)
        assertEquals(listOf("set", "--fingerprint", "", "--brand", "", "--manufacturer", "", "--model", danger,
            "--device", "", "--product", "", "--cpu-hardware", "", "--soc-manufacturer", "", "--soc-model", ""), args)
        val command = DeviceIdentityProtocol.command("/data/app/a'b/libcsud.so", args)
        assertTrue(command.startsWith("'/data/app/a'\\''b/libcsud.so' 'identity' 'set'"))
        assertTrue(command.contains(DeviceIdentityProtocol.shellQuote(danger)))
        assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.shellQuote("a\nb") }
        assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.shellQuote("a\u0000b") }
    }

    @Test fun validationUsesUtf8BytesAndRejectsControlOrMalformedFingerprints() {
        assertTrue(DeviceIdentityValidator.validate(DeviceIdentityConfig(model = "\u4e2d".repeat(30))).isEmpty())
        assertEquals(DeviceIdentityValidationError.TooLong,
            DeviceIdentityValidator.validate(DeviceIdentityConfig(model = "\u4e2d".repeat(31)))[DeviceIdentityField.Model])
        for (control in listOf("\n", "\r", "\t", "\u0000", "\u007f", "\u0085", "\u2028", "\u2029")) {
            assertEquals(DeviceIdentityValidationError.ControlCharacter,
                DeviceIdentityValidator.validate(DeviceIdentityConfig(model = "a" + control))[DeviceIdentityField.Model])
        }
        assertEquals(DeviceIdentityValidationError.InvalidUnicode,
            DeviceIdentityValidator.validate(DeviceIdentityConfig(model = "\uD800"))[DeviceIdentityField.Model])
        assertTrue(DeviceIdentityValidator.validate(DeviceIdentityConfig(fingerprint = "brand/product/device:14/ID/123:user/release-keys")).isEmpty())
        for (bad in listOf("arbitrary model", "brand/product/device:14/ID/123:user", "brand/product/device:14/ID/123:user/release keys")) {
            assertEquals(DeviceIdentityValidationError.FingerprintFormat,
                DeviceIdentityValidator.validate(DeviceIdentityConfig(fingerprint = bad))[DeviceIdentityField.Fingerprint])
        }
    }

    @Test fun cpuinfoIsExplicitAndEmptyConfigurationsCannotApply() {
        assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.setArguments(DeviceIdentityConfig()) }
        assertThrows(IllegalArgumentException::class.java) { DeviceIdentityProtocol.setArguments(DeviceIdentityConfig(cpuHardware = "Hardware")) }
        assertEquals(DeviceIdentityValidationError.CpuHardwareRequired,
            DeviceIdentityValidator.validate(DeviceIdentityConfig(cpuinfoEnabled = true))[DeviceIdentityField.CpuHardware])
        val config = DeviceIdentityConfig(cpuHardware = "User supplied Hardware", cpuinfoEnabled = true)
        assertFalse(config.hasPropertyOverrides)
        assertTrue(config.hasOverrides)
        assertEquals("--cpuinfo", DeviceIdentityProtocol.setArguments(config).last())
    }
}

internal fun identityJsonWith(fields: String): String = identityJson().dropLast(1) + "," + fields + "}"

internal fun identityJson(): String = """{"configured":true,"enabled":true,"fingerprint":"","brand":"","manufacturer":"","model":"model","device":"","product":"","cpu_hardware":"","soc_manufacturer":"","soc_model":"","cpuinfo_enabled":false,"properties_active":false,"cpuinfo_active":false,"last_error":""}"""
