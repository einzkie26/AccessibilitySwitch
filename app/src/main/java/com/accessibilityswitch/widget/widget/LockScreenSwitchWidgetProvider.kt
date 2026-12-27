package com.accessibilityswitch.widget.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Dedicated Lock Screen & Always On Display (AOD) widget provider for Samsung One UI
 * (One UI 6.1 / 7 / 8) and Android Keyguard widgets. Tapping toggles all accessibility
 * services directly from the lock screen without unlocking once 1-tap permission is granted.
 */
class LockScreenSwitchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        WidgetUpdater.updateAll(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        WidgetUpdater.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        WidgetUpdater.updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            WidgetUpdater.ACTION_TOGGLE_ACCESSIBILITY -> {
                val pendingResult = goAsync()
                WidgetUpdater.handleToggleClick(context, pendingResult = pendingResult)
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                WidgetUpdater.updateAll(context)
            }
        }
    }
}
