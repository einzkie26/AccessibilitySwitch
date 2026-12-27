package com.accessibilityswitch.widget.tile

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.accessibilityswitch.widget.MainActivity
import com.accessibilityswitch.widget.R
import com.accessibilityswitch.widget.core.ControllerFactory
import com.accessibilityswitch.widget.core.ToggleResult
import com.accessibilityswitch.widget.widget.WidgetUpdater

class AccessibilityQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val result = WidgetUpdater.handleToggleClick(this, launchSettingsOrApp = false)
        syncTileState()

        if (result is ToggleResult.PermissionRequired) {
            val store = ControllerFactory.createStore(this)
            val intent = if (store.shouldOpenSettingsWhenUnpermitted()) {
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            } else {
                Intent(this, MainActivity::class.java)
            }.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchFromTile(intent)
        } else if (result is ToggleResult.NoSavedServices) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchFromTile(intent)
        }
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val state = ControllerFactory.create(this).getState()

        tile.icon = Icon.createWithResource(this, R.drawable.ic_accessibility)
        tile.label = getString(R.string.tile_label)
        tile.state = if (state.isEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                state.isEnabled && state.activeCount > 0 -> "${state.activeCount} active"
                state.isEnabled -> "ON"
                else -> "Bank safe"
            }
        }
        tile.updateTile()
    }

    @Suppress("DEPRECATION")
    private fun launchFromTile(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                2001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
