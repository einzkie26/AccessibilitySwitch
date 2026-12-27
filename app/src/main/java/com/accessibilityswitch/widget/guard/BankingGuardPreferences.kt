package com.accessibilityswitch.widget.guard

import android.content.Context

interface BankingGuardPreferences {
    fun isAutoGuardEnabled(): Boolean
    fun setAutoGuardEnabled(enabled: Boolean)
    fun getProtectedPackages(): Set<String>
    fun setProtectedPackages(packages: Set<String>)
    fun isAutoPausedByGuard(): Boolean
    fun setAutoPausedByGuard(paused: Boolean)
}

class SharedPrefsBankingGuardPreferences(
    context: Context,
) : BankingGuardPreferences {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun isAutoGuardEnabled(): Boolean {
        return prefs.getBoolean(KEY_AUTO_GUARD_ENABLED, false)
    }

    override fun setAutoGuardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_GUARD_ENABLED, enabled).apply()
    }

    override fun getProtectedPackages(): Set<String> {
        return prefs.getStringSet(KEY_PROTECTED_PACKAGES, emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?: emptySet()
    }

    override fun setProtectedPackages(packages: Set<String>) {
        val cleaned = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        prefs.edit().putStringSet(KEY_PROTECTED_PACKAGES, cleaned).apply()
    }

    override fun isAutoPausedByGuard(): Boolean {
        return prefs.getBoolean(KEY_AUTO_PAUSED, false)
    }

    override fun setAutoPausedByGuard(paused: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_PAUSED, paused).apply()
    }

    companion object {
        private const val PREFS_NAME = "accessibility_switch_prefs"
        private const val KEY_AUTO_GUARD_ENABLED = "banking_auto_guard_enabled"
        private const val KEY_PROTECTED_PACKAGES = "banking_protected_packages"
        private const val KEY_AUTO_PAUSED = "banking_auto_paused_by_guard"
    }
}
