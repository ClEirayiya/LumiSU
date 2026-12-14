package me.weishu.claudsu.data.identity

/** Explicit user overrides only. An empty field leaves the system value unchanged. */
data class DeviceIdentityConfig(
    val fingerprint: String = "",
    val brand: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val device: String = "",
    val product: String = "",
    val cpuHardware: String = "",
    val socManufacturer: String = "",
    val socModel: String = "",
    val cpuinfoEnabled: Boolean = false,
) {
    val hasPropertyOverrides: Boolean get() = DeviceIdentityField.entries.any {
        it != DeviceIdentityField.CpuHardware && value(it).isNotEmpty()
    }
    val hasOverrides: Boolean get() = hasPropertyOverrides || (cpuinfoEnabled && cpuHardware.isNotBlank())

    fun value(field: DeviceIdentityField): String = when (field) {
        DeviceIdentityField.Fingerprint -> fingerprint
        DeviceIdentityField.Brand -> brand
        DeviceIdentityField.Manufacturer -> manufacturer
        DeviceIdentityField.Model -> model
        DeviceIdentityField.Device -> device
        DeviceIdentityField.Product -> product
        DeviceIdentityField.CpuHardware -> cpuHardware
        DeviceIdentityField.SocManufacturer -> socManufacturer
        DeviceIdentityField.SocModel -> socModel
    }

    fun withValue(field: DeviceIdentityField, value: String): DeviceIdentityConfig = when (field) {
        DeviceIdentityField.Fingerprint -> copy(fingerprint = value)
        DeviceIdentityField.Brand -> copy(brand = value)
        DeviceIdentityField.Manufacturer -> copy(manufacturer = value)
        DeviceIdentityField.Model -> copy(model = value)
        DeviceIdentityField.Device -> copy(device = value)
        DeviceIdentityField.Product -> copy(product = value)
        DeviceIdentityField.CpuHardware -> copy(cpuHardware = value)
        DeviceIdentityField.SocManufacturer -> copy(socManufacturer = value)
        DeviceIdentityField.SocModel -> copy(socModel = value)
    }
}

enum class DeviceIdentityField(val option: String, val maxBytes: Int = 90) {
    Fingerprint("--fingerprint", 240),
    Brand("--brand"),
    Manufacturer("--manufacturer"),
    Model("--model"),
    Device("--device"),
    Product("--product"),
    CpuHardware("--cpu-hardware"),
    SocManufacturer("--soc-manufacturer"),
    SocModel("--soc-model"),
}

enum class DeviceIdentityValidationError {
    ControlCharacter,
    InvalidUnicode,
    TooLong,
    SurroundingWhitespace,
    FingerprintFormat,
    CpuHardwareRequired,
}

object DeviceIdentityValidator {
    private val fingerprintShape = Regex("[^/:\\s]+/[^/:\\s]+/[^/:\\s]+:[^/:\\s]+/[^/:\\s]+/[^/:\\s]+:[^/:\\s]+/[^/:\\s]+")

    fun validate(config: DeviceIdentityConfig): Map<DeviceIdentityField, DeviceIdentityValidationError> =
        buildMap {
            DeviceIdentityField.entries.forEach { field ->
                val value = config.value(field)
                val error = when {
                    hasControl(value) -> DeviceIdentityValidationError.ControlCharacter
                    !hasValidUnicode(value) -> DeviceIdentityValidationError.InvalidUnicode
                    value.toByteArray(Charsets.UTF_8).size > field.maxBytes -> DeviceIdentityValidationError.TooLong
                    value != value.trim() -> DeviceIdentityValidationError.SurroundingWhitespace
                    field == DeviceIdentityField.Fingerprint && value.isNotEmpty() && !fingerprintShape.matches(value) ->
                        DeviceIdentityValidationError.FingerprintFormat
                    field == DeviceIdentityField.CpuHardware && config.cpuinfoEnabled && value.isBlank() ->
                        DeviceIdentityValidationError.CpuHardwareRequired
                    else -> null
                }
                if (error != null) put(field, error)
            }
        }

    internal fun hasControl(value: String): Boolean = value.any {
        it.isISOControl() || it == '\u2028' || it == '\u2029'
    }

    private fun hasValidUnicode(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val char = value[index++]
            if (char.isHighSurrogate()) {
                if (index == value.length || !value[index++].isLowSurrogate()) return false
            } else if (char.isLowSurrogate()) {
                return false
            }
        }
        return true
    }
}

/** Saved configuration and observed runtime state are deliberately separate. */
data class DeviceIdentityStatus(
    val configured: Boolean,
    val enabled: Boolean,
    val config: DeviceIdentityConfig,
    val propertiesActive: Boolean,
    val cpuinfoActive: Boolean,
    val lastError: String,
    // Optional for older daemons; active alone can mean a partial or residual override.
    val propertiesFullyApplied: Boolean? = null,
    val propertiesResidual: Boolean? = null,
    val cpuinfoMounted: Boolean? = null,
    val cpuinfoHidden: Boolean? = null,
    val cpuinfoRecoveryPending: Boolean? = null,
    val cpuinfoResidual: Boolean? = null,
    val cpuinfoFullyApplied: Boolean? = null,
    val fullyApplied: Boolean? = null,
) {
    val hasResidualEffects: Boolean get() = propertiesResidual == true || cpuinfoResidual == true ||
        cpuinfoHidden == true || cpuinfoRecoveryPending == true
    val hasRuntimeEffects: Boolean get() = propertiesActive || cpuinfoActive ||
        cpuinfoMounted == true || hasResidualEffects
}
