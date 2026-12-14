package me.weishu.claudsu.data.identity

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** No Android dependencies: the wire contract and shell escaping can be tested on the JVM. */
object DeviceIdentityProtocol {
    fun parseStatus(text: String): DeviceIdentityStatus {
        val obj = Json.parseToJsonElement(text) as? JsonObject
            ?: throw IllegalArgumentException("Expected an identity status object")
        fun string(key: String): String = (obj[key] as? JsonPrimitive)
            ?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("Missing or invalid identity status field: $key")
        fun boolean(key: String): Boolean = (obj[key] as? JsonPrimitive)
            ?.takeIf { !it.isString }?.booleanOrNull
            ?: throw IllegalArgumentException("Missing or invalid identity status field: $key")
        fun optionalBoolean(key: String): Boolean? = if (key in obj) boolean(key) else null
        return DeviceIdentityStatus(
            configured = boolean("configured"),
            enabled = boolean("enabled"),
            config = DeviceIdentityConfig(
                fingerprint = string("fingerprint"),
                brand = string("brand"),
                manufacturer = string("manufacturer"),
                model = string("model"),
                device = string("device"),
                product = string("product"),
                cpuHardware = string("cpu_hardware"),
                socManufacturer = string("soc_manufacturer"),
                socModel = string("soc_model"),
                cpuinfoEnabled = boolean("cpuinfo_enabled"),
            ),
            propertiesActive = boolean("properties_active"),
            cpuinfoActive = boolean("cpuinfo_active"),
            lastError = string("last_error"),
            propertiesFullyApplied = optionalBoolean("properties_fully_applied"),
            propertiesResidual = optionalBoolean("properties_residual"),
            cpuinfoMounted = optionalBoolean("cpuinfo_mounted"),
            cpuinfoHidden = optionalBoolean("cpuinfo_hidden"),
            cpuinfoRecoveryPending = optionalBoolean("cpuinfo_recovery_pending"),
            cpuinfoResidual = optionalBoolean("cpuinfo_residual"),
            cpuinfoFullyApplied = optionalBoolean("cpuinfo_fully_applied"),
            fullyApplied = optionalBoolean("fully_applied"),
        )
    }

    fun setArguments(config: DeviceIdentityConfig): List<String> {
        require(DeviceIdentityValidator.validate(config).isEmpty()) { "Invalid device identity configuration" }
        require(config.hasOverrides) { "No device identity overrides were provided" }
        return buildList {
            add("set")
            // Include empty values too: set replaces the complete config, not just edited fields.
            DeviceIdentityField.entries.forEach { field ->
                add(field.option)
                add(config.value(field))
            }
            if (config.cpuinfoEnabled) add("--cpuinfo")
        }
    }

    fun command(daemonPath: String, arguments: List<String>): String =
        (listOf(daemonPath, "identity") + arguments).joinToString(" ", transform = ::shellQuote)

    fun shellQuote(value: String): String {
        require(!DeviceIdentityValidator.hasControl(value)) { "Control characters are not shell arguments" }
        return "'" + value.replace("'", "'\\''") + "'"
    }
}
