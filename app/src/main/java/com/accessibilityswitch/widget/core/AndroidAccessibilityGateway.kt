package com.accessibilityswitch.widget.core

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat

data class InstalledAccessibilityService(
    val id: String,
    val canonicalKey: String,
    val label: String,
    val packageName: String,
    val isSystemApp: Boolean,
    val isCurrentlyActive: Boolean,
    val isSavedForRestore: Boolean,
)

class AndroidAccessibilitySettingsGateway(
    private val context: Context,
) : AccessibilitySettingsGateway {

    override fun hasWriteSecureSettings(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun readEnabledFlag(): Boolean {
        return try {
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0,
            ) == 1
        } catch (_: Exception) {
            false
        }
    }

    override fun readEnabledServicesRaw(): String? {
        return try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        } catch (_: Exception) {
            null
        }
    }

    override fun writeAccessibilityState(enabled: Boolean, servicesRaw: String): Boolean {
        val resolver = context.contentResolver
        return if (enabled) {
            val wroteServices = Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                servicesRaw,
            )
            val wroteFlag = Settings.Secure.putInt(
                resolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                1,
            )
            wroteServices && wroteFlag
        } else {
            val wroteServices = Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                "",
            )
            val wroteFlag = Settings.Secure.putInt(
                resolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0,
            )
            wroteServices && wroteFlag
        }
    }

    override fun listInstalledServiceKeys(): Set<String> {
        val keys = LinkedHashSet<String>()
        getInstalledServiceInfos().forEach { info ->
            keys.add(AccessibilityToggleController.canonicalServiceKey(info.id))
        }
        queryPackageManagerAccessibilityServices().forEach { resolveInfo ->
            val si = resolveInfo.serviceInfo ?: return@forEach
            val component = ComponentName(si.packageName, si.name).flattenToString()
            keys.add(AccessibilityToggleController.canonicalServiceKey(component))
        }
        return keys
    }

    fun getInstalledServiceInfos(): List<AccessibilityServiceInfo> {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            ?: return emptyList()
        return manager.installedAccessibilityServiceList ?: emptyList()
    }

    private fun queryPackageManagerAccessibilityServices(): List<ResolveInfo> {
        val pm = context.packageManager
        val intent = Intent(AccessibilityService.SERVICE_INTERFACE)
        val raw = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(
                    intent,
                    PackageManager.ResolveInfoFlags.of(
                        (PackageManager.GET_META_DATA or PackageManager.MATCH_ALL).toLong(),
                    ),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(
                    intent,
                    PackageManager.GET_META_DATA or PackageManager.MATCH_ALL,
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
        return raw.filter { ri ->
            val si = ri.serviceInfo ?: return@filter false
            si.permission == Manifest.permission.BIND_ACCESSIBILITY_SERVICE
        }
    }

    private fun buildDisplayLabel(
        pm: PackageManager,
        resolveInfo: ResolveInfo?,
        fallbackId: String,
    ): String {
        val serviceLabel = resolveInfo?.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val appLabel = resolveInfo?.serviceInfo?.applicationInfo
            ?.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

        return when {
            appLabel != null && serviceLabel != null && !appLabel.equals(serviceLabel, ignoreCase = true) ->
                "$appLabel · $serviceLabel"
            serviceLabel != null -> serviceLabel
            appLabel != null -> appLabel
            else -> fallbackId.substringAfterLast('.')
        }
    }

    private fun isSystemApplication(appInfo: ApplicationInfo?): Boolean {
        if (appInfo == null) return false
        return (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
    }

    fun getInstalledServicesDetailed(
        activeServices: List<String>,
        savedServices: List<String>,
    ): List<InstalledAccessibilityService> {
        val activeKeys = activeServices.map { AccessibilityToggleController.canonicalServiceKey(it) }.toSet()
        val savedKeys = savedServices.map { AccessibilityToggleController.canonicalServiceKey(it) }.toSet()
        val pm = context.packageManager

        val byCanonicalKey = LinkedHashMap<String, InstalledAccessibilityService>()

        // 1. Services reported by AccessibilityManager
        getInstalledServiceInfos().forEach { info ->
            val serviceId = info.id
            val canonical = AccessibilityToggleController.canonicalServiceKey(serviceId)
            val ri = info.resolveInfo
            val pkg = ri?.serviceInfo?.packageName ?: serviceId.substringBefore('/')
            val appInfo = ri?.serviceInfo?.applicationInfo
            byCanonicalKey[canonical] = InstalledAccessibilityService(
                id = serviceId,
                canonicalKey = canonical,
                label = buildDisplayLabel(pm, ri, serviceId),
                packageName = pkg,
                isSystemApp = isSystemApplication(appInfo),
                isCurrentlyActive = canonical in activeKeys,
                isSavedForRestore = canonical in savedKeys,
            )
        }

        // 2. Merge services discovered directly via PackageManager (ensures all downloaded apps appear)
        queryPackageManagerAccessibilityServices().forEach { ri ->
            val si = ri.serviceInfo ?: return@forEach
            val componentId = ComponentName(si.packageName, si.name).flattenToShortString()
            val canonical = AccessibilityToggleController.canonicalServiceKey(componentId)
            if (canonical !in byCanonicalKey) {
                byCanonicalKey[canonical] = InstalledAccessibilityService(
                    id = componentId,
                    canonicalKey = canonical,
                    label = buildDisplayLabel(pm, ri, componentId),
                    packageName = si.packageName,
                    isSystemApp = isSystemApplication(si.applicationInfo),
                    isCurrentlyActive = canonical in activeKeys,
                    isSavedForRestore = canonical in savedKeys,
                )
            }
        }

        // 3. Ensure any active or saved service is always visible in the list
        (activeServices + savedServices).forEach { rawId ->
            val canonical = AccessibilityToggleController.canonicalServiceKey(rawId)
            if (canonical !in byCanonicalKey) {
                val pkg = rawId.substringBefore('/')
                val appInfo = try {
                    pm.getApplicationInfo(pkg, 0)
                } catch (_: Exception) {
                    null
                }
                val appLabel = appInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
                val shortClass = rawId.substringAfterLast('.')
                val label = if (appLabel != null) "$appLabel · $shortClass" else shortClass
                byCanonicalKey[canonical] = InstalledAccessibilityService(
                    id = rawId,
                    canonicalKey = canonical,
                    label = label,
                    packageName = pkg,
                    isSystemApp = isSystemApplication(appInfo),
                    isCurrentlyActive = canonical in activeKeys,
                    isSavedForRestore = canonical in savedKeys,
                )
            }
        }

        return byCanonicalKey.values.sortedWith(
            compareByDescending<InstalledAccessibilityService> { it.isCurrentlyActive }
                .thenByDescending { it.isSavedForRestore }
                .thenBy { it.isSystemApp }
                .thenBy { it.label.lowercase() },
        )
    }
}

class SharedPrefsSavedServicesStore(
    context: Context,
) : SavedServicesStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getSavedServices(): List<String> {
        val raw = prefs.getString(KEY_SAVED_SERVICES, null)
        return AccessibilityToggleController.parseServices(raw)
    }

    override fun saveServices(services: List<String>) {
        val formatted = AccessibilityToggleController.formatServices(services)
        prefs.edit().putString(KEY_SAVED_SERVICES, formatted).apply()
    }

    override fun shouldOpenSettingsWhenUnpermitted(): Boolean {
        return prefs.getBoolean(KEY_OPEN_SETTINGS_FALLBACK, true)
    }

    override fun setOpenSettingsWhenUnpermitted(openSettings: Boolean) {
        prefs.edit().putBoolean(KEY_OPEN_SETTINGS_FALLBACK, openSettings).apply()
    }

    companion object {
        private const val PREFS_NAME = "accessibility_switch_prefs"
        private const val KEY_SAVED_SERVICES = "saved_accessibility_services"
        private const val KEY_OPEN_SETTINGS_FALLBACK = "open_settings_fallback"
    }
}

object ControllerFactory {
    fun create(context: Context): AccessibilityToggleController {
        val appContext = context.applicationContext
        return AccessibilityToggleController(
            gateway = AndroidAccessibilitySettingsGateway(appContext),
            store = SharedPrefsSavedServicesStore(appContext),
        )
    }

    fun createGateway(context: Context): AndroidAccessibilitySettingsGateway {
        return AndroidAccessibilitySettingsGateway(context.applicationContext)
    }

    fun createStore(context: Context): SharedPrefsSavedServicesStore {
        return SharedPrefsSavedServicesStore(context.applicationContext)
    }
}
