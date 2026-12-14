package me.weishu.claudsu.ui.screen.deviceidentity

import me.weishu.claudsu.data.identity.DeviceIdentityConfig
import me.weishu.claudsu.data.identity.DeviceIdentityField
import me.weishu.claudsu.data.identity.DeviceIdentityStatus
import me.weishu.claudsu.data.identity.DeviceIdentityValidationError
import me.weishu.claudsu.data.identity.DeviceIdentityValidator

/** Unknown runtime state never becomes a fabricated disabled/successful snapshot. */
data class DeviceIdentityUiState(
    val draft: DeviceIdentityConfig = DeviceIdentityConfig(),
    val status: DeviceIdentityStatus? = null,
    val busy: Boolean = true,
    val error: String? = null,
    val notice: DeviceIdentityNotice? = null,
) {
    val validation: Map<DeviceIdentityField, DeviceIdentityValidationError>
        get() = DeviceIdentityValidator.validate(draft)
    val canEdit: Boolean get() = status != null && !busy
    val canSave: Boolean get() = canEdit && draft.hasOverrides && validation.isEmpty()
    // Restore is independent from the edited form and remains available for invalid drafts.
    val canRestore: Boolean get() = canEdit && status?.let {
        it.configured || it.enabled || it.hasRuntimeEffects
    } == true
    val dirty: Boolean get() = status != null && status.config != draft
}

enum class DeviceIdentityNotice {
    SavedAndReadBack,
    RestoredAndReadBack,
    RuntimeNotConfirmed,
}
