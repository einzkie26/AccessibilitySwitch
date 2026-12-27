package com.accessibilityswitch.widget.widget

import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.accessibilityswitch.widget.MainActivity
import com.accessibilityswitch.widget.R
import com.accessibilityswitch.widget.core.AccessibilityState
import com.accessibilityswitch.widget.core.ControllerFactory
import com.accessibilityswitch.widget.core.ToggleResult
import com.accessibilityswitch.widget.guard.BankingAutoGuardService
import com.accessibilityswitch.widget.tile.AccessibilityQuickTileService

object WidgetUpdater {

    const val ACTION_TOGGLE_ACCESSIBILITY =
        "com.accessibilityswitch.widget.action.TOGGLE_ACCESSIBILITY"

    private const val PREFS_NAME = "accessibility_switch_prefs"
    private const val KEY_FLIPPER_SIGNATURE = "liquid_flipper_layout_signature"
    private const val KEY_SPLASH_SLOT = "liquid_splash_slot"
    private const val FLIPPER_LAYOUT_VERSION = 4

    fun updateAll(
        context: Context,
        pressPhase: LiquidPressPhase = LiquidPressPhase.IDLE,
    ) {
        val appContext = context.applicationContext
        val state = ControllerFactory.create(appContext).getState()
        val styleStore = SharedPrefsWidgetStyleStore(appContext)
        val style = styleStore.getWidgetStyle()
        val liquidConfig = styleStore.getLiquidGlassConfig()
        val darkMode = isDarkMode(appContext)
        val manager = AppWidgetManager.getInstance(appContext)

        val cardIds = manager.getAppWidgetIds(
            ComponentName(appContext, AccessibilitySwitchWidgetProvider::class.java),
        )
        val miniIds = manager.getAppWidgetIds(
            ComponentName(appContext, MiniSwitchWidgetProvider::class.java),
        )
        val lockIds = manager.getAppWidgetIds(
            ComponentName(appContext, LockScreenSwitchWidgetProvider::class.java),
        )

        if (cardIds.isNotEmpty()) {
            val cardViews = buildCardRemoteViews(appContext, state, style, liquidConfig, pressPhase)
            cardIds.forEach { id -> manager.updateAppWidget(id, cardViews) }
        }

        if (miniIds.isNotEmpty()) {
            val miniViews = buildMiniRemoteViews(appContext, state, style, liquidConfig, pressPhase)
            miniIds.forEach { id -> manager.updateAppWidget(id, miniViews) }
        }

        if (lockIds.isNotEmpty()) {
            val lockViews = buildLockScreenRemoteViews(appContext, state)
            lockIds.forEach { id -> manager.updateAppWidget(id, lockViews) }
        }

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (style == WidgetStyle.LIQUID_GLASS) {
            val signature = computeFlipperSignature(cardIds, miniIds, darkMode, liquidConfig)
            prefs.edit().putString(KEY_FLIPPER_SIGNATURE, signature).apply()
        } else {
            prefs.edit().remove(KEY_FLIPPER_SIGNATURE).apply()
        }

        if (pressPhase == LiquidPressPhase.IDLE) {
            requestTileRefresh(appContext)
        }
    }

    fun handleToggleClick(
        context: Context,
        launchSettingsOrApp: Boolean = true,
        pendingResult: BroadcastReceiver.PendingResult? = null,
    ): ToggleResult {
        val appContext = context.applicationContext
        val controller = ControllerFactory.create(appContext)
        val store = ControllerFactory.createStore(appContext)
        val styleStore = SharedPrefsWidgetStyleStore(appContext)
        val style = styleStore.getWidgetStyle()
        val liquidConfig = styleStore.getLiquidGlassConfig()
        val darkMode = isDarkMode(appContext)
        val isDeviceLocked = isKeyguardLocked(appContext)

        val result = controller.toggle()

        when (result) {
            is ToggleResult.TurnedOff -> {
                BankingAutoGuardService.notifyManualToggle(appContext)
                val msg = if (result.disabledCount > 0) {
                    appContext.getString(R.string.toast_turned_off_count, result.disabledCount)
                } else {
                    appContext.getString(R.string.toast_turned_off_generic)
                }
                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
            }

            is ToggleResult.TurnedOn -> {
                BankingAutoGuardService.notifyManualToggle(appContext)
                val msg = if (result.restoredCount == 1) {
                    appContext.getString(R.string.toast_turned_on_single)
                } else {
                    appContext.getString(R.string.toast_turned_on_count, result.restoredCount)
                }
                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
            }

            is ToggleResult.PermissionRequired -> {
                if (isDeviceLocked) {
                    Toast.makeText(appContext, R.string.toast_unlock_for_setup, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(appContext, R.string.toast_permission_needed, Toast.LENGTH_LONG).show()
                    if (launchSettingsOrApp) {
                        val intent = if (store.shouldOpenSettingsWhenUnpermitted()) {
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        } else {
                            Intent(appContext, MainActivity::class.java)
                        }.apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        appContext.startActivity(intent)
                    }
                }
            }

            is ToggleResult.NoSavedServices -> {
                Toast.makeText(appContext, R.string.toast_no_saved_services, Toast.LENGTH_LONG).show()
                if (launchSettingsOrApp && !isDeviceLocked) {
                    val intent = Intent(appContext, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    appContext.startActivity(intent)
                }
            }

            is ToggleResult.Error -> {
                Toast.makeText(appContext, result.message, Toast.LENGTH_LONG).show()
            }
        }

        val stateFlipped = result is ToggleResult.TurnedOff || result is ToggleResult.TurnedOn
        val nextIsOn = result is ToggleResult.TurnedOn

        if (style == WidgetStyle.LIQUID_GLASS && stateFlipped) {
            val manager = AppWidgetManager.getInstance(appContext)
            val cardIds = manager.getAppWidgetIds(
                ComponentName(appContext, AccessibilitySwitchWidgetProvider::class.java),
            )
            val miniIds = manager.getAppWidgetIds(
                ComponentName(appContext, MiniSwitchWidgetProvider::class.java),
            )
            val lockIds = manager.getAppWidgetIds(
                ComponentName(appContext, LockScreenSwitchWidgetProvider::class.java),
            )
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val expectedSignature = computeFlipperSignature(cardIds, miniIds, darkMode, liquidConfig)
            val savedSignature = prefs.getString(KEY_FLIPPER_SIGNATURE, null)

            if (savedSignature == expectedSignature && (cardIds.isNotEmpty() || miniIds.isNotEmpty())) {
                // Single zero-bitmap partial update per tap (never sends a second delayed partial
                // update so ViewFlipper plays its dense bouncy squish exactly ONCE).
                val nextSplashSlot = if (liquidConfig.droppedLiquidOnPress) {
                    val prev = prefs.getInt(KEY_SPLASH_SLOT, 2)
                    val next = if (prev == 1) 2 else 1
                    prefs.edit().putInt(KEY_SPLASH_SLOT, next).apply()
                    next
                } else {
                    0
                }

                val cardLayout = cardFlipperLayout(liquidConfig.squishyOnPress)
                val miniLayout = miniFlipperLayout(liquidConfig.squishyOnPress)

                if (cardIds.isNotEmpty()) {
                    val partial = RemoteViews(appContext.packageName, cardLayout).apply {
                        if (result is ToggleResult.TurnedOn) {
                            setTextViewText(R.id.on_subtitle, subtitleFor(appContext, true, result.restoredCount))
                        }
                        setDisplayedChild(R.id.liquid_state_flipper, if (nextIsOn) 1 else 0)
                        if (liquidConfig.droppedLiquidOnPress) {
                            setDisplayedChild(R.id.liquid_drop_flipper, nextSplashSlot)
                        }
                    }
                    manager.partiallyUpdateAppWidget(cardIds, partial)
                }

                if (miniIds.isNotEmpty()) {
                    val partial = RemoteViews(appContext.packageName, miniLayout).apply {
                        setDisplayedChild(R.id.liquid_state_flipper, if (nextIsOn) 1 else 0)
                        if (liquidConfig.droppedLiquidOnPress) {
                            setDisplayedChild(R.id.liquid_drop_flipper, nextSplashSlot)
                        }
                    }
                    manager.partiallyUpdateAppWidget(miniIds, partial)
                }

                if (lockIds.isNotEmpty()) {
                    val stateNow = controller.getState()
                    val lockViews = buildLockScreenRemoteViews(appContext, stateNow)
                    lockIds.forEach { id -> manager.updateAppWidget(id, lockViews) }
                }

                requestTileRefresh(appContext)
                pendingResult?.finish()
                return result
            }
        }

        updateAll(appContext, LiquidPressPhase.IDLE)
        pendingResult?.finish()
        return result
    }

    private fun isKeyguardLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isKeyguardLocked == true
    }

    fun buildLockScreenRemoteViews(
        context: Context,
        state: AccessibilityState,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_lockscreen_switch)
        val isOn = state.isEnabled
        views.setInt(
            R.id.lock_widget_pill,
            "setBackgroundResource",
            if (isOn) R.drawable.widget_lock_bg_on else R.drawable.widget_lock_bg_off,
        )
        views.setImageViewResource(
            R.id.lock_widget_icon,
            if (isOn) R.drawable.ic_accessibility_on else R.drawable.ic_accessibility_off,
        )
        views.setTextViewText(
            R.id.lock_widget_label,
            if (isOn) context.getString(R.string.switch_on) else context.getString(R.string.switch_off),
        )
        val togglePendingIntent = buildTogglePendingIntent(
            context,
            LockScreenSwitchWidgetProvider::class.java,
            requestCode = 1003,
        )
        views.setOnClickPendingIntent(R.id.lock_widget_root, togglePendingIntent)
        return views
    }

    private fun computeFlipperSignature(
        cardIds: IntArray,
        miniIds: IntArray,
        darkMode: Boolean,
        config: LiquidGlassConfig,
    ): String {
        val safe = config.normalized()
        return buildString {
            append("v").append(FLIPPER_LAYOUT_VERSION)
            append("|d=").append(darkMode)
            append("|t=").append(safe.transparencyPercent)
            append("|r=").append(safe.reflectivePercent)
            append("|s=").append(safe.squishyOnPress)
            append("|p=").append(safe.droppedLiquidOnPress)
            append("|c=").append(cardIds.sorted().joinToString(","))
            append("|m=").append(miniIds.sorted().joinToString(","))
        }
    }

    private fun cardFlipperLayout(squishy: Boolean): Int {
        return if (squishy) {
            R.layout.widget_liquid_card_flipper
        } else {
            R.layout.widget_liquid_card_flipper_fade
        }
    }

    private fun miniFlipperLayout(squishy: Boolean): Int {
        return if (squishy) {
            R.layout.widget_liquid_mini_flipper
        } else {
            R.layout.widget_liquid_mini_flipper_fade
        }
    }

    private fun requestTileRefresh(appContext: Context) {
        try {
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext, AccessibilityQuickTileService::class.java),
            )
        } catch (_: Exception) {
            // Safe to ignore if Quick Settings tile isn't active.
        }
    }

    data class WidgetStyleResources(
        val cardBgOn: Int,
        val cardBgOff: Int,
        val iconBadgeOn: Int,
        val iconBadgeOff: Int,
        val titleColor: Int,
        val subtitleOnColor: Int,
        val subtitleOffColor: Int,
        val trackOn: Int,
        val trackOff: Int,
        val thumbDrawable: Int,
        val labelOnColor: Int,
        val labelOffColor: Int,
    )

    fun styleResourcesFor(style: WidgetStyle): WidgetStyleResources {
        return when (style) {
            WidgetStyle.SYSTEM_DEFAULT -> WidgetStyleResources(
                cardBgOn = R.drawable.widget_card_bg_on,
                cardBgOff = R.drawable.widget_card_bg_off,
                iconBadgeOn = R.drawable.widget_icon_badge_on,
                iconBadgeOff = R.drawable.widget_icon_badge_off,
                titleColor = R.color.widget_title,
                subtitleOnColor = R.color.widget_subtitle_on,
                subtitleOffColor = R.color.widget_subtitle_off,
                trackOn = R.drawable.widget_switch_track_on,
                trackOff = R.drawable.widget_switch_track_off,
                thumbDrawable = R.drawable.widget_switch_thumb,
                labelOnColor = R.color.switch_label_on,
                labelOffColor = R.color.switch_label_off,
            )

            WidgetStyle.SAMSUNG_FROSTED -> WidgetStyleResources(
                cardBgOn = R.drawable.widget_card_frosted_on,
                cardBgOff = R.drawable.widget_card_frosted_off,
                iconBadgeOn = R.drawable.widget_icon_badge_frosted_on,
                iconBadgeOff = R.drawable.widget_icon_badge_frosted_off,
                titleColor = R.color.frosted_title,
                subtitleOnColor = R.color.frosted_subtitle_on,
                subtitleOffColor = R.color.frosted_subtitle_off,
                trackOn = R.drawable.widget_switch_track_frosted_on,
                trackOff = R.drawable.widget_switch_track_frosted_off,
                thumbDrawable = R.drawable.widget_switch_thumb_frosted,
                labelOnColor = R.color.switch_label_on,
                labelOffColor = R.color.frosted_title,
            )

            WidgetStyle.LIQUID_GLASS -> WidgetStyleResources(
                cardBgOn = R.drawable.widget_card_liquid_on,
                cardBgOff = R.drawable.widget_card_liquid_off,
                iconBadgeOn = R.drawable.widget_icon_badge_liquid_on,
                iconBadgeOff = R.drawable.widget_icon_badge_liquid_off,
                titleColor = R.color.liquid_title,
                subtitleOnColor = R.color.liquid_subtitle_on,
                subtitleOffColor = R.color.liquid_subtitle_off,
                trackOn = R.drawable.widget_switch_track_liquid_on,
                trackOff = R.drawable.widget_switch_track_liquid_off,
                thumbDrawable = R.drawable.widget_switch_thumb_liquid,
                labelOnColor = R.color.switch_label_on,
                labelOffColor = R.color.liquid_title,
            )
        }
    }

    fun isDarkMode(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    fun buildCardRemoteViews(
        context: Context,
        state: AccessibilityState,
        style: WidgetStyle = WidgetStyle.SYSTEM_DEFAULT,
        liquidConfig: LiquidGlassConfig = LiquidGlassConfig(),
        pressPhase: LiquidPressPhase = LiquidPressPhase.IDLE,
    ): RemoteViews {
        if (style == WidgetStyle.LIQUID_GLASS) {
            return buildLiquidCardFlipperRemoteViews(context, state, liquidConfig, pressPhase)
        }

        val views = RemoteViews(context.packageName, R.layout.widget_accessibility_switch)
        val isOn = state.isEnabled
        val res = styleResourcesFor(style)

        views.setViewVisibility(R.id.widget_liquid_bg, View.GONE)
        views.setViewVisibility(R.id.widget_liquid_drop_fx, View.GONE)
        views.setViewVisibility(R.id.switch_track_liquid_bg, View.GONE)
        views.setInt(
            R.id.widget_content,
            "setBackgroundResource",
            if (isOn) res.cardBgOn else res.cardBgOff,
        )
        views.setInt(
            R.id.widget_switch_track,
            "setBackgroundResource",
            if (isOn) res.trackOn else res.trackOff,
        )

        views.setInt(
            R.id.widget_icon_badge,
            "setBackgroundResource",
            if (isOn) res.iconBadgeOn else res.iconBadgeOff,
        )
        views.setImageViewResource(
            R.id.widget_icon,
            if (isOn) R.drawable.ic_accessibility_on else R.drawable.ic_accessibility_off,
        )

        views.setTextColor(R.id.widget_title, ContextCompat.getColor(context, res.titleColor))
        views.setTextViewText(R.id.widget_subtitle, subtitleFor(context, isOn, state.activeCount))
        views.setTextColor(
            R.id.widget_subtitle,
            ContextCompat.getColor(
                context,
                if (isOn) res.subtitleOnColor else res.subtitleOffColor,
            ),
        )

        views.setImageViewResource(R.id.switch_thumb_on, res.thumbDrawable)
        views.setImageViewResource(R.id.switch_thumb_off, res.thumbDrawable)
        views.setTextColor(R.id.switch_label_on, ContextCompat.getColor(context, res.labelOnColor))
        views.setTextColor(R.id.switch_label_off, ContextCompat.getColor(context, res.labelOffColor))
        views.setViewVisibility(R.id.switch_thumb_on, if (isOn) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.switch_label_on, if (isOn) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.switch_thumb_off, if (isOn) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.switch_label_off, if (isOn) View.GONE else View.VISIBLE)

        val togglePendingIntent = buildTogglePendingIntent(
            context,
            AccessibilitySwitchWidgetProvider::class.java,
            requestCode = 1001,
        )
        views.setOnClickPendingIntent(R.id.widget_root, togglePendingIntent)

        return views
    }

    private fun buildLiquidCardFlipperRemoteViews(
        context: Context,
        state: AccessibilityState,
        liquidConfig: LiquidGlassConfig,
        pressPhase: LiquidPressPhase,
    ): RemoteViews {
        val safe = liquidConfig.normalized()
        val darkMode = isDarkMode(context)
        val layoutRes = cardFlipperLayout(safe.squishyOnPress)
        val root = RemoteViews(context.packageName, layoutRes)
        val res = styleResourcesFor(WidgetStyle.LIQUID_GLASS)

        val offCardBitmap = LiquidGlassRenderer.renderCardBackground(
            isOn = false,
            isDarkMode = darkMode,
            config = safe,
            phase = pressPhase,
        )
        val offTrackBitmap = LiquidGlassRenderer.renderSwitchTrack(
            isOn = false,
            isDarkMode = darkMode,
            config = safe,
            phase = pressPhase,
        )
        val onCardBitmap = LiquidGlassRenderer.renderCardBackground(
            isOn = true,
            isDarkMode = darkMode,
            config = safe,
            phase = pressPhase,
        )
        val onTrackBitmap = LiquidGlassRenderer.renderSwitchTrack(
            isOn = true,
            isDarkMode = darkMode,
            config = safe,
            phase = pressPhase,
        )

        val titleColor = ContextCompat.getColor(context, res.titleColor)
        val predictedOnCount = maxOf(state.activeCount, state.savedCount)

        // Bind static OFF pane (child 0)
        root.setImageViewBitmap(R.id.off_liquid_bg, offCardBitmap)
        root.setImageViewBitmap(R.id.off_track_liquid_bg, offTrackBitmap)
        root.setTextColor(R.id.off_title, titleColor)
        root.setTextColor(R.id.off_subtitle, ContextCompat.getColor(context, res.subtitleOffColor))
        root.setTextViewText(R.id.off_subtitle, subtitleFor(context, false, 0))
        root.setTextColor(R.id.off_label, ContextCompat.getColor(context, res.labelOffColor))

        // Bind static ON pane (child 1)
        root.setImageViewBitmap(R.id.on_liquid_bg, onCardBitmap)
        root.setImageViewBitmap(R.id.on_track_liquid_bg, onTrackBitmap)
        root.setTextColor(R.id.on_title, titleColor)
        root.setTextColor(R.id.on_subtitle, ContextCompat.getColor(context, res.subtitleOnColor))
        root.setTextViewText(R.id.on_subtitle, subtitleFor(context, true, predictedOnCount))
        root.setTextColor(R.id.on_label, ContextCompat.getColor(context, res.labelOnColor))

        root.setDisplayedChild(R.id.liquid_state_flipper, if (state.isEnabled) 1 else 0)
        root.setViewVisibility(
            R.id.liquid_drop_flipper,
            if (safe.droppedLiquidOnPress) View.VISIBLE else View.GONE,
        )
        root.setDisplayedChild(R.id.liquid_drop_flipper, 0)

        val togglePendingIntent = buildTogglePendingIntent(
            context,
            AccessibilitySwitchWidgetProvider::class.java,
            requestCode = 1001,
        )
        root.setOnClickPendingIntent(R.id.widget_root, togglePendingIntent)
        return root
    }

    fun buildMiniRemoteViews(
        context: Context,
        state: AccessibilityState,
        style: WidgetStyle = WidgetStyle.SYSTEM_DEFAULT,
        liquidConfig: LiquidGlassConfig = LiquidGlassConfig(),
        pressPhase: LiquidPressPhase = LiquidPressPhase.IDLE,
    ): RemoteViews {
        if (style == WidgetStyle.LIQUID_GLASS) {
            return buildLiquidMiniFlipperRemoteViews(context, state, liquidConfig, pressPhase)
        }

        val views = RemoteViews(context.packageName, R.layout.widget_mini_switch)
        val isOn = state.isEnabled
        val res = styleResourcesFor(style)

        views.setViewVisibility(R.id.mini_track_liquid_bg, View.GONE)
        views.setViewVisibility(R.id.mini_liquid_drop_fx, View.GONE)
        views.setInt(
            R.id.mini_switch_track,
            "setBackgroundResource",
            if (isOn) res.trackOn else res.trackOff,
        )

        views.setInt(R.id.mini_thumb_on, "setBackgroundResource", res.thumbDrawable)
        views.setInt(R.id.mini_thumb_off, "setBackgroundResource", res.thumbDrawable)
        views.setTextColor(R.id.mini_label_on, ContextCompat.getColor(context, res.labelOnColor))
        views.setTextColor(R.id.mini_label_off, ContextCompat.getColor(context, res.labelOffColor))
        views.setViewVisibility(R.id.mini_thumb_on, if (isOn) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.mini_label_on, if (isOn) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.mini_thumb_off, if (isOn) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.mini_label_off, if (isOn) View.GONE else View.VISIBLE)

        val togglePendingIntent = buildTogglePendingIntent(
            context,
            MiniSwitchWidgetProvider::class.java,
            requestCode = 1002,
        )
        views.setOnClickPendingIntent(R.id.mini_widget_root, togglePendingIntent)

        return views
    }

    private fun buildLiquidMiniFlipperRemoteViews(
        context: Context,
        state: AccessibilityState,
        liquidConfig: LiquidGlassConfig,
        pressPhase: LiquidPressPhase,
    ): RemoteViews {
        val safe = liquidConfig.normalized()
        val darkMode = isDarkMode(context)
        val layoutRes = miniFlipperLayout(safe.squishyOnPress)
        val root = RemoteViews(context.packageName, layoutRes)
        val res = styleResourcesFor(WidgetStyle.LIQUID_GLASS)

        val offTrackBitmap = LiquidGlassRenderer.renderSwitchTrack(
            isOn = false,
            isDarkMode = darkMode,
            config = safe,
            phase = pressPhase,
        )
        val onTrackBitmap = LiquidGlassRenderer.renderSwitchTrack(
            isOn = true,
            isDarkMode = darkMode,
            config = safe,
            phase = pressPhase,
        )

        root.setImageViewBitmap(R.id.mini_off_track_liquid_bg, offTrackBitmap)
        root.setTextColor(R.id.mini_off_label, ContextCompat.getColor(context, res.labelOffColor))

        root.setImageViewBitmap(R.id.mini_on_track_liquid_bg, onTrackBitmap)
        root.setTextColor(R.id.mini_on_label, ContextCompat.getColor(context, res.labelOnColor))

        root.setDisplayedChild(R.id.liquid_state_flipper, if (state.isEnabled) 1 else 0)
        root.setViewVisibility(
            R.id.liquid_drop_flipper,
            if (safe.droppedLiquidOnPress) View.VISIBLE else View.GONE,
        )
        root.setDisplayedChild(R.id.liquid_drop_flipper, 0)

        val togglePendingIntent = buildTogglePendingIntent(
            context,
            MiniSwitchWidgetProvider::class.java,
            requestCode = 1002,
        )
        root.setOnClickPendingIntent(R.id.mini_widget_root, togglePendingIntent)
        return root
    }

    private fun subtitleFor(context: Context, isOn: Boolean, activeCount: Int): String {
        return when {
            isOn && activeCount > 1 ->
                context.getString(R.string.widget_status_on_count, activeCount)
            isOn && activeCount == 1 ->
                context.getString(R.string.widget_status_on_single)
            isOn ->
                context.getString(R.string.widget_status_on_generic)
            else ->
                context.getString(R.string.widget_status_off_bank_safe)
        }
    }

    private fun buildTogglePendingIntent(
        context: Context,
        receiverClass: Class<*>,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, receiverClass).apply {
            action = ACTION_TOGGLE_ACCESSIBILITY
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
