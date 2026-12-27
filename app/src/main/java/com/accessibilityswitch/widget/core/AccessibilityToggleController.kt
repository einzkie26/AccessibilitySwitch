package com.accessibilityswitch.widget.core

/**
 * Coordinates toggling all Android Accessibility Services OFF (e.g. for banking apps)
 * and restoring the exact previously active services when toggled back ON.
 */
class AccessibilityToggleController(
    private val gateway: AccessibilitySettingsGateway,
    private val store: SavedServicesStore,
) {
    fun getState(): AccessibilityState {
        val active = parseServices(gateway.readEnabledServicesRaw())
        val enabledFlag = gateway.readEnabledFlag()
        val isEnabled = enabledFlag || active.isNotEmpty()
        val saved = store.getSavedServices()

        return AccessibilityState(
            isEnabled = isEnabled,
            activeServices = active,
            savedServices = saved,
            hasWriteSecureSettings = gateway.hasWriteSecureSettings(),
        )
    }

    fun toggle(): ToggleResult {
        val state = getState()
        return setEnabled(!state.isEnabled)
    }

    fun setEnabled(targetEnabled: Boolean): ToggleResult {
        if (!gateway.hasWriteSecureSettings()) {
            return ToggleResult.PermissionRequired
        }

        val currentActive = parseServices(gateway.readEnabledServicesRaw())

        return if (!targetEnabled) {
            turnOff(currentActive)
        } else {
            turnOn(currentActive)
        }
    }

    private fun turnOff(currentActive: List<String>): ToggleResult {
        // Preserve non-empty active services so turning back ON restores them exactly.
        if (currentActive.isNotEmpty()) {
            store.saveServices(currentActive)
        }

        val ok = try {
            gateway.writeAccessibilityState(enabled = false, servicesRaw = "")
        } catch (e: SecurityException) {
            return ToggleResult.PermissionRequired
        } catch (e: Exception) {
            return ToggleResult.Error(e.message ?: "Failed to disable accessibility")
        }

        return if (ok) {
            ToggleResult.TurnedOff(disabledCount = currentActive.size)
        } else {
            ToggleResult.Error("System rejected accessibility update")
        }
    }

    private fun turnOn(currentActive: List<String>): ToggleResult {
        val saved = store.getSavedServices()
        val candidates = if (saved.isNotEmpty()) saved else currentActive

        if (candidates.isEmpty()) {
            return ToggleResult.NoSavedServices
        }

        val installedKeys = gateway.listInstalledServiceKeys()
        val toRestore = if (installedKeys.isEmpty()) {
            candidates
        } else {
            candidates.filter { canonicalServiceKey(it) in installedKeys }
        }

        if (toRestore.isEmpty()) {
            return ToggleResult.NoSavedServices
        }

        val raw = formatServices(toRestore)
        val ok = try {
            gateway.writeAccessibilityState(enabled = true, servicesRaw = raw)
        } catch (e: SecurityException) {
            return ToggleResult.PermissionRequired
        } catch (e: Exception) {
            return ToggleResult.Error(e.message ?: "Failed to enable accessibility")
        }

        return if (ok) {
            ToggleResult.TurnedOn(restoredCount = toRestore.size)
        } else {
            ToggleResult.Error("System rejected accessibility restore")
        }
    }

    fun updateSavedServices(services: List<String>) {
        val cleaned = services
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { canonicalServiceKey(it) }
        store.saveServices(cleaned)
    }

    companion object {
        fun parseServices(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            val seen = LinkedHashSet<String>()
            val result = ArrayList<String>()
            raw.split(':').forEach { entry ->
                val trimmed = entry.trim()
                if (trimmed.isNotEmpty()) {
                    val key = canonicalServiceKey(trimmed)
                    if (seen.add(key)) {
                        result.add(trimmed)
                    }
                }
            }
            return result
        }

        fun formatServices(services: List<String>): String {
            return services
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { canonicalServiceKey(it) }
                .joinToString(":")
        }

        /**
         * Normalizes shorthand component names like `com.pkg/.Svc` to `com.pkg/com.pkg.Svc`
         * so comparisons match regardless of Android's representation.
         */
        fun canonicalServiceKey(component: String): String {
            val trimmed = component.trim()
            val slashIndex = trimmed.indexOf('/')
            if (slashIndex <= 0 || slashIndex >= trimmed.lastIndex) return trimmed
            val pkg = trimmed.substring(0, slashIndex)
            val cls = trimmed.substring(slashIndex + 1)
            val fullCls = if (cls.startsWith('.')) "$pkg$cls" else cls
            return "$pkg/$fullCls"
        }
    }
}
