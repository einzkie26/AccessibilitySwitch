package com.accessibilityswitch.widget.core

/**
 * Snapshot of the device's accessibility toggle state.
 */
data class AccessibilityState(
    val isEnabled: Boolean,
    val activeServices: List<String>,
    val savedServices: List<String>,
    val hasWriteSecureSettings: Boolean,
) {
    val activeCount: Int get() = activeServices.size
    val savedCount: Int get() = savedServices.size
}

sealed class ToggleResult {
    data class TurnedOff(val disabledCount: Int) : ToggleResult()
    data class TurnedOn(val restoredCount: Int) : ToggleResult()
    data object PermissionRequired : ToggleResult()
    data object NoSavedServices : ToggleResult()
    data class Error(val message: String) : ToggleResult()
}

interface AccessibilitySettingsGateway {
    fun hasWriteSecureSettings(): Boolean
    fun readEnabledFlag(): Boolean
    fun readEnabledServicesRaw(): String?
    fun writeAccessibilityState(enabled: Boolean, servicesRaw: String): Boolean
    fun listInstalledServiceKeys(): Set<String>
}

interface SavedServicesStore {
    fun getSavedServices(): List<String>
    fun saveServices(services: List<String>)
    fun shouldOpenSettingsWhenUnpermitted(): Boolean
    fun setOpenSettingsWhenUnpermitted(openSettings: Boolean)
}
