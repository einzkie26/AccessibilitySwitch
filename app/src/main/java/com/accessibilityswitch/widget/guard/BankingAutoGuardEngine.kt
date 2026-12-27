package com.accessibilityswitch.widget.guard

import com.accessibilityswitch.widget.core.AccessibilityToggleController
import com.accessibilityswitch.widget.core.ToggleResult

sealed class GuardAction {
    data object None : GuardAction()
    data class PausedForApp(val packageName: String, val disabledCount: Int) : GuardAction()
    data class RestoredAfterExit(val restoredCount: Int) : GuardAction()
    data object PermissionMissing : GuardAction()
}

/**
 * Pure state machine that decides when to pause accessibility (on entering a protected banking app)
 * and when to restore accessibility (after leaving all protected banking apps for [restoreDebounceMs]).
 *
 * Uses UsageStats foreground package transitions — never an AccessibilityService — so banking apps
 * cannot detect this guard as an active accessibility service.
 */
class BankingAutoGuardEngine(
    private val controller: AccessibilityToggleController,
    private val prefs: BankingGuardPreferences,
    private val restoreDebounceMs: Long = DEFAULT_RESTORE_DEBOUNCE_MS,
) {
    private var activeProtectedPackage: String? = null
    private var pendingRestoreSinceMs: Long? = null

    val currentProtectedPackage: String?
        get() = activeProtectedPackage

    /**
     * Evaluates the latest observed foreground package at [nowMs].
     *
     * @param foregroundPackage The latest resumed package name, or null if no change was detected.
     * @param protectedPackages The user's selected banking app package names.
     * @param nowMs Current monotonic/wall timestamp in milliseconds.
     */
    fun onPoll(
        foregroundPackage: String?,
        protectedPackages: Set<String>,
        nowMs: Long,
    ): GuardAction {
        if (protectedPackages.isEmpty()) {
            return restoreIfAutoPausedNow()
        }

        // Ignore transient biometric prompts, permission dialogs, and system overlays
        // so logging in with fingerprint/face ID does not prematurely re-enable accessibility.
        if (foregroundPackage != null && isTransientSystemOverlay(foregroundPackage)) {
            return GuardAction.None
        }

        val isProtectedForeground = foregroundPackage != null && foregroundPackage in protectedPackages

        if (isProtectedForeground) {
            activeProtectedPackage = foregroundPackage
            pendingRestoreSinceMs = null

            val state = controller.getState()
            if (state.isEnabled) {
                return when (val result = controller.setEnabled(false)) {
                    is ToggleResult.TurnedOff -> {
                        prefs.setAutoPausedByGuard(true)
                        GuardAction.PausedForApp(
                            packageName = foregroundPackage!!,
                            disabledCount = result.disabledCount,
                        )
                    }
                    is ToggleResult.PermissionRequired -> GuardAction.PermissionMissing
                    else -> GuardAction.None
                }
            }
            return GuardAction.None
        }

        // Foreground app is not a protected banking app (or user returned to launcher/another app).
        val currentlyAutoPaused = prefs.isAutoPausedByGuard()
        if (!currentlyAutoPaused) {
            activeProtectedPackage = null
            pendingRestoreSinceMs = null
            return GuardAction.None
        }

        // If we haven't seen a new non-protected foreground package yet (foregroundPackage == null),
        // only proceed with restore if a restore countdown was already started.
        if (foregroundPackage != null) {
            activeProtectedPackage = null
            if (pendingRestoreSinceMs == null) {
                pendingRestoreSinceMs = nowMs
            }
        }

        val pendingSince = pendingRestoreSinceMs ?: return GuardAction.None
        if (nowMs - pendingSince >= restoreDebounceMs) {
            return restoreIfAutoPausedNow()
        }

        return GuardAction.None
    }

    /**
     * Called when the user manually flips the widget or in-app switch so the guard respects
     * manual overrides instead of fighting them.
     */
    fun onManualUserToggle() {
        prefs.setAutoPausedByGuard(false)
        pendingRestoreSinceMs = null
    }

    /**
     * Restores accessibility immediately if it was auto-paused by this guard (for example when the
     * user disables Auto-Pause while currently paused).
     */
    fun restoreIfAutoPausedNow(): GuardAction {
        pendingRestoreSinceMs = null
        activeProtectedPackage = null
        if (!prefs.isAutoPausedByGuard()) {
            return GuardAction.None
        }
        prefs.setAutoPausedByGuard(false)

        val state = controller.getState()
        if (state.isEnabled) {
            return GuardAction.None
        }

        return when (val result = controller.setEnabled(true)) {
            is ToggleResult.TurnedOn -> GuardAction.RestoredAfterExit(result.restoredCount)
            is ToggleResult.PermissionRequired -> GuardAction.PermissionMissing
            else -> GuardAction.None
        }
    }

    companion object {
        const val DEFAULT_RESTORE_DEBOUNCE_MS = 1500L

        private val TRANSIENT_SYSTEM_PACKAGES = setOf(
            "com.android.systemui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.samsung.android.biometrics.app.setting",
            "com.samsung.android.authfw",
            "com.samsung.android.samsungpass",
            "com.samsung.android.samsungpassautofill",
            "com.google.android.gms",
            "android",
        )

        fun isTransientSystemOverlay(packageName: String): Boolean {
            if (packageName in TRANSIENT_SYSTEM_PACKAGES) return true
            if (packageName.contains("inputmethod", ignoreCase = true)) return true
            if (packageName.contains("keyboard", ignoreCase = true)) return true
            if (packageName.contains("honeyboard", ignoreCase = true)) return true
            if (packageName.contains("biometric", ignoreCase = true)) return true
            return false
        }
    }
}
