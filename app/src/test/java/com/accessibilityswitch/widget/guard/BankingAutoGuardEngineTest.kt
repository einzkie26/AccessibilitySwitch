package com.accessibilityswitch.widget.guard

import com.accessibilityswitch.widget.core.AccessibilitySettingsGateway
import com.accessibilityswitch.widget.core.AccessibilityToggleController
import com.accessibilityswitch.widget.core.SavedServicesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankingAutoGuardEngineTest {

    private class FakeGateway(
        var hasPermission: Boolean = true,
        var enabledFlag: Boolean = true,
        var enabledServicesRaw: String? = "com.bitwarden/.Accessibility:com.tasker/.TaskerSvc",
        var installedKeys: Set<String> = setOf(
            "com.bitwarden/com.bitwarden.Accessibility",
            "com.tasker/com.tasker.TaskerSvc",
        ),
    ) : AccessibilitySettingsGateway {
        override fun hasWriteSecureSettings(): Boolean = hasPermission
        override fun readEnabledFlag(): Boolean = enabledFlag
        override fun readEnabledServicesRaw(): String? = enabledServicesRaw
        override fun listInstalledServiceKeys(): Set<String> = installedKeys
        override fun writeAccessibilityState(enabled: Boolean, servicesRaw: String): Boolean {
            enabledFlag = enabled
            enabledServicesRaw = servicesRaw
            return true
        }
    }

    private class FakeStore : SavedServicesStore {
        private var saved: List<String> = emptyList()
        private var openSettings: Boolean = true
        override fun getSavedServices(): List<String> = saved
        override fun saveServices(services: List<String>) {
            saved = services
        }

        override fun shouldOpenSettingsWhenUnpermitted(): Boolean = openSettings
        override fun setOpenSettingsWhenUnpermitted(openSettings: Boolean) {
            this.openSettings = openSettings
        }
    }

    private class FakeGuardPrefs(
        private var enabled: Boolean = true,
        private var packages: Set<String> = setOf("com.globe.gcash.android", "com.bpi.ng.mobilebanking"),
        private var autoPaused: Boolean = false,
    ) : BankingGuardPreferences {
        override fun isAutoGuardEnabled(): Boolean = enabled
        override fun setAutoGuardEnabled(enabled: Boolean) {
            this.enabled = enabled
        }

        override fun getProtectedPackages(): Set<String> = packages
        override fun setProtectedPackages(packages: Set<String>) {
            this.packages = packages
        }

        override fun isAutoPausedByGuard(): Boolean = autoPaused
        override fun setAutoPausedByGuard(paused: Boolean) {
            this.autoPaused = paused
        }
    }

    @Test
    fun openingBankingAppPausesAccessibilityAndClosingRestoresAfterDebounce() {
        val gateway = FakeGateway()
        val store = FakeStore()
        val guardPrefs = FakeGuardPrefs()
        val controller = AccessibilityToggleController(gateway, store)
        val engine = BankingAutoGuardEngine(controller, guardPrefs, restoreDebounceMs = 1500L)
        val protectedApps = guardPrefs.getProtectedPackages()

        // User opens GCash
        val pauseAction = engine.onPoll("com.globe.gcash.android", protectedApps, nowMs = 1000L)
        assertEquals(GuardAction.PausedForApp("com.globe.gcash.android", disabledCount = 2), pauseAction)
        assertFalse(gateway.enabledFlag)
        assertTrue(guardPrefs.isAutoPausedByGuard())

        // User exits to launcher (t = 5000ms) -> starts debounce, not restored yet
        val earlyExit = engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 5000L)
        assertEquals(GuardAction.None, earlyExit)
        assertFalse(gateway.enabledFlag)

        // 1000ms later -> still within 1500ms debounce
        val midExit = engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 6000L)
        assertEquals(GuardAction.None, midExit)
        assertFalse(gateway.enabledFlag)

        // 1500ms after leaving -> automatically restores accessibility!
        val restored = engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 6500L)
        assertEquals(GuardAction.RestoredAfterExit(restoredCount = 2), restored)
        assertTrue(gateway.enabledFlag)
        assertEquals("com.bitwarden/.Accessibility:com.tasker/.TaskerSvc", gateway.enabledServicesRaw)
        assertFalse(guardPrefs.isAutoPausedByGuard())
    }

    @Test
    fun biometricAndSystemOverlaysDoNotRestoreAccessibilityPrematurely() {
        val gateway = FakeGateway()
        val store = FakeStore()
        val guardPrefs = FakeGuardPrefs()
        val controller = AccessibilityToggleController(gateway, store)
        val engine = BankingAutoGuardEngine(controller, guardPrefs, restoreDebounceMs = 1500L)
        val protectedApps = guardPrefs.getProtectedPackages()

        engine.onPoll("com.globe.gcash.android", protectedApps, nowMs = 1000L)
        assertFalse(gateway.enabledFlag)

        // Samsung biometric prompt appears for 5 seconds
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.samsung.android.biometrics.app.setting", protectedApps, nowMs = 2000L),
        )
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.android.systemui", protectedApps, nowMs = 7000L),
        )
        assertFalse(gateway.enabledFlag)
        assertTrue(guardPrefs.isAutoPausedByGuard())
    }

    @Test
    fun switchingBetweenTwoProtectedBankingAppsKeepsAccessibilityOff() {
        val gateway = FakeGateway()
        val store = FakeStore()
        val guardPrefs = FakeGuardPrefs()
        val controller = AccessibilityToggleController(gateway, store)
        val engine = BankingAutoGuardEngine(controller, guardPrefs, restoreDebounceMs = 1500L)
        val protectedApps = guardPrefs.getProtectedPackages()

        engine.onPoll("com.globe.gcash.android", protectedApps, nowMs = 1000L)
        assertFalse(gateway.enabledFlag)

        // User briefly touches launcher then opens BPI within debounce
        engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 2000L)
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.bpi.ng.mobilebanking", protectedApps, nowMs = 2600L),
        )
        assertFalse(gateway.enabledFlag)

        // Still inside BPI long past original debounce -> stays OFF
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.bpi.ng.mobilebanking", protectedApps, nowMs = 10000L),
        )
        assertFalse(gateway.enabledFlag)
    }

    @Test
    fun manuallyOffAccessibilityIsNotTurnedOnAfterClosingBankingApp() {
        val gateway = FakeGateway(enabledFlag = false, enabledServicesRaw = "")
        val store = FakeStore().apply { saveServices(listOf("com.bitwarden/.Accessibility")) }
        val guardPrefs = FakeGuardPrefs()
        val controller = AccessibilityToggleController(gateway, store)
        val engine = BankingAutoGuardEngine(controller, guardPrefs, restoreDebounceMs = 1500L)
        val protectedApps = guardPrefs.getProtectedPackages()

        // Banking app opens while accessibility is already OFF
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.globe.gcash.android", protectedApps, nowMs = 1000L),
        )
        assertFalse(guardPrefs.isAutoPausedByGuard())

        // Banking app closes -> accessibility stays OFF
        engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 2000L)
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 5000L),
        )
        assertFalse(gateway.enabledFlag)
    }

    @Test
    fun manualUserToggleClearsAutoPausedState() {
        val gateway = FakeGateway()
        val store = FakeStore()
        val guardPrefs = FakeGuardPrefs()
        val controller = AccessibilityToggleController(gateway, store)
        val engine = BankingAutoGuardEngine(controller, guardPrefs, restoreDebounceMs = 1500L)
        val protectedApps = guardPrefs.getProtectedPackages()

        engine.onPoll("com.globe.gcash.android", protectedApps, nowMs = 1000L)
        assertTrue(guardPrefs.isAutoPausedByGuard())

        // User manually overrides via widget
        engine.onManualUserToggle()
        assertFalse(guardPrefs.isAutoPausedByGuard())

        // Leaving banking app does not auto-restore because user took manual control
        engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 2000L)
        assertEquals(
            GuardAction.None,
            engine.onPoll("com.sec.android.app.launcher", protectedApps, nowMs = 5000L),
        )
    }
}
