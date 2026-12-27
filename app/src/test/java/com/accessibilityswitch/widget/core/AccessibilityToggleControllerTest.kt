package com.accessibilityswitch.widget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityToggleControllerTest {

    private class FakeGateway(
        var hasPermission: Boolean = true,
        var enabledFlag: Boolean = false,
        var enabledServicesRaw: String? = null,
        var installedKeys: Set<String> = emptySet(),
        var throwSecurityOnWrite: Boolean = false,
    ) : AccessibilitySettingsGateway {
        override fun hasWriteSecureSettings(): Boolean = hasPermission
        override fun readEnabledFlag(): Boolean = enabledFlag
        override fun readEnabledServicesRaw(): String? = enabledServicesRaw
        override fun listInstalledServiceKeys(): Set<String> = installedKeys

        override fun writeAccessibilityState(enabled: Boolean, servicesRaw: String): Boolean {
            if (throwSecurityOnWrite) throw SecurityException("Missing WRITE_SECURE_SETTINGS")
            enabledFlag = enabled
            enabledServicesRaw = servicesRaw
            return true
        }
    }

    private class FakeStore(
        private var saved: List<String> = emptyList(),
        private var openSettings: Boolean = true,
    ) : SavedServicesStore {
        override fun getSavedServices(): List<String> = saved
        override fun saveServices(services: List<String>) {
            saved = services
        }

        override fun shouldOpenSettingsWhenUnpermitted(): Boolean = openSettings
        override fun setOpenSettingsWhenUnpermitted(openSettings: Boolean) {
            this.openSettings = openSettings
        }
    }

    @Test
    fun toggleOffSnapshotsServicesAndClearsSystemSettings() {
        val gateway = FakeGateway(
            enabledFlag = true,
            enabledServicesRaw = "com.bitwarden/.Accessibility:com.tasker/com.tasker.MyService",
            installedKeys = setOf(
                "com.bitwarden/com.bitwarden.Accessibility",
                "com.tasker/com.tasker.MyService",
            ),
        )
        val store = FakeStore()
        val controller = AccessibilityToggleController(gateway, store)

        val result = controller.toggle()

        assertEquals(ToggleResult.TurnedOff(disabledCount = 2), result)
        assertFalse(gateway.enabledFlag)
        assertEquals("", gateway.enabledServicesRaw)
        assertEquals(
            listOf("com.bitwarden/.Accessibility", "com.tasker/com.tasker.MyService"),
            store.getSavedServices(),
        )
        assertFalse(controller.getState().isEnabled)
    }

    @Test
    fun toggleOnRestoresExactPreviouslyActiveServices() {
        val gateway = FakeGateway(
            enabledFlag = true,
            enabledServicesRaw = "com.bitwarden/.Accessibility:com.auto/.ClickService",
            installedKeys = setOf(
                "com.bitwarden/com.bitwarden.Accessibility",
                "com.auto/com.auto.ClickService",
            ),
        )
        val store = FakeStore()
        val controller = AccessibilityToggleController(gateway, store)

        controller.toggle() // OFF
        val restoreResult = controller.toggle() // ON

        assertEquals(ToggleResult.TurnedOn(restoredCount = 2), restoreResult)
        assertTrue(gateway.enabledFlag)
        assertEquals(
            "com.bitwarden/.Accessibility:com.auto/.ClickService",
            gateway.enabledServicesRaw,
        )
        assertTrue(controller.getState().isEnabled)
    }

    @Test
    fun repeatedTurnOffDoesNotEraseSavedSnapshot() {
        val gateway = FakeGateway(
            enabledFlag = false,
            enabledServicesRaw = "",
        )
        val store = FakeStore(saved = listOf("com.bitwarden/.Accessibility"))
        val controller = AccessibilityToggleController(gateway, store)

        val result = controller.setEnabled(false)

        assertEquals(ToggleResult.TurnedOff(disabledCount = 0), result)
        assertEquals(listOf("com.bitwarden/.Accessibility"), store.getSavedServices())
    }

    @Test
    fun toggleOnSkipsUninstalledServicesDuringRestore() {
        val gateway = FakeGateway(
            enabledFlag = false,
            enabledServicesRaw = "",
            installedKeys = setOf("com.bitwarden/com.bitwarden.Accessibility"),
        )
        val store = FakeStore(
            saved = listOf(
                "com.bitwarden/.Accessibility",
                "com.removed/.OldService",
            ),
        )
        val controller = AccessibilityToggleController(gateway, store)

        val result = controller.toggle()

        assertEquals(ToggleResult.TurnedOn(restoredCount = 1), result)
        assertEquals("com.bitwarden/.Accessibility", gateway.enabledServicesRaw)
    }

    @Test
    fun toggleWithoutPermissionReturnsPermissionRequiredWithoutModifyingSettings() {
        val gateway = FakeGateway(
            hasPermission = false,
            enabledFlag = true,
            enabledServicesRaw = "com.bitwarden/.Accessibility",
        )
        val store = FakeStore()
        val controller = AccessibilityToggleController(gateway, store)

        val result = controller.toggle()

        assertEquals(ToggleResult.PermissionRequired, result)
        assertTrue(gateway.enabledFlag)
        assertEquals("com.bitwarden/.Accessibility", gateway.enabledServicesRaw)
    }

    @Test
    fun toggleOnWithNoSavedServicesReturnsNoSavedServices() {
        val gateway = FakeGateway(
            hasPermission = true,
            enabledFlag = false,
            enabledServicesRaw = "",
        )
        val store = FakeStore(saved = emptyList())
        val controller = AccessibilityToggleController(gateway, store)

        val result = controller.toggle()

        assertEquals(ToggleResult.NoSavedServices, result)
        assertFalse(gateway.enabledFlag)
    }

    @Test
    fun parseServicesDeduplicatesShorthandAndFullClassNames() {
        val parsed = AccessibilityToggleController.parseServices(
            "com.pkg/.MySvc : com.pkg/com.pkg.MySvc : : com.other/.Svc ",
        )
        assertEquals(listOf("com.pkg/.MySvc", "com.other/.Svc"), parsed)
    }
}
