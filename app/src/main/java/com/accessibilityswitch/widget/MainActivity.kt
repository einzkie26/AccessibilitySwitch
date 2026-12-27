package com.accessibilityswitch.widget

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.accessibilityswitch.widget.core.AccessibilityState
import com.accessibilityswitch.widget.core.AccessibilityToggleController
import com.accessibilityswitch.widget.core.AndroidAccessibilitySettingsGateway
import com.accessibilityswitch.widget.core.ControllerFactory
import com.accessibilityswitch.widget.core.InstalledAccessibilityService
import com.accessibilityswitch.widget.core.ToggleResult
import com.accessibilityswitch.widget.databinding.ActivityMainBinding
import com.accessibilityswitch.widget.guard.BankingAutoGuardService
import com.accessibilityswitch.widget.guard.SharedPrefsBankingGuardPreferences
import com.accessibilityswitch.widget.guard.UsageAccessHelper
import com.accessibilityswitch.widget.widget.AccessibilitySwitchWidgetProvider
import com.accessibilityswitch.widget.widget.LiquidGlassRenderer
import com.accessibilityswitch.widget.widget.MiniSwitchWidgetProvider
import com.accessibilityswitch.widget.widget.SharedPrefsWidgetStyleStore
import com.accessibilityswitch.widget.widget.WidgetStyle
import com.accessibilityswitch.widget.widget.WidgetUpdater
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var controller: AccessibilityToggleController
    private lateinit var gateway: AndroidAccessibilitySettingsGateway
    private lateinit var guardPrefs: SharedPrefsBankingGuardPreferences
    private lateinit var styleStore: SharedPrefsWidgetStyleStore

    private var suppressSwitchListener = false
    private var previewOverrideOn: Boolean? = null
    private var previewShowMini = false
    private var userToggledAdbDrawer: Boolean? = null
    private var lastAccessibilityState: AccessibilityState? = null
    private var sliderRenderPending = false

    private lateinit var cardSquishController: SquishSpringController
    private lateinit var miniSquishController: SquishSpringController
    private lateinit var adbCommand: String

    private val settingsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshUi()
            WidgetUpdater.updateAll(this@MainActivity)
        }
    }

    /**
     * Smooth, dense, weighted spring squish controller using persistent AndroidX SpringForce
     * instances: solid compression on finger-down, then ONE crisp bouncy rebound and clean settle.
     */
    private class SquishSpringController(private val target: View) {

        private val pendingRebound = Runnable { launchDenseBounce() }

        private val scaleXSpring = SpringAnimation(target, DynamicAnimation.SCALE_X, 1f).apply {
            minimumVisibleChange = 0.002f
            spring = SpringForce(1f).setStiffness(380f).setDampingRatio(0.52f)
        }

        private val scaleYSpring = SpringAnimation(target, DynamicAnimation.SCALE_Y, 1f).apply {
            minimumVisibleChange = 0.002f
            spring = SpringForce(1f).setStiffness(380f).setDampingRatio(0.52f)
        }

        fun pressDown() {
            target.removeCallbacks(pendingRebound)
            target.parent?.requestDisallowInterceptTouchEvent(true)
            target.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

            scaleXSpring.spring.stiffness = 650f
            scaleXSpring.spring.dampingRatio = 0.82f
            scaleYSpring.spring.stiffness = 650f
            scaleYSpring.spring.dampingRatio = 0.82f

            scaleXSpring.animateToFinalPosition(0.90f)
            scaleYSpring.animateToFinalPosition(1.07f)
        }

        fun releaseBounce() {
            target.removeCallbacks(pendingRebound)
            target.parent?.requestDisallowInterceptTouchEvent(false)

            if (target.scaleX > 0.95f) {
                scaleXSpring.spring.stiffness = 720f
                scaleXSpring.spring.dampingRatio = 0.85f
                scaleYSpring.spring.stiffness = 720f
                scaleYSpring.spring.dampingRatio = 0.85f
                scaleXSpring.animateToFinalPosition(0.90f)
                scaleYSpring.animateToFinalPosition(1.07f)
                target.postDelayed(pendingRebound, 50L)
            } else {
                launchDenseBounce()
            }
        }

        fun playDemoBounce() {
            target.removeCallbacks(pendingRebound)
            scaleXSpring.spring.stiffness = 650f
            scaleXSpring.spring.dampingRatio = 0.82f
            scaleYSpring.spring.stiffness = 650f
            scaleYSpring.spring.dampingRatio = 0.82f
            scaleXSpring.animateToFinalPosition(0.90f)
            scaleYSpring.animateToFinalPosition(1.07f)
            target.postDelayed(pendingRebound, 70L)
        }

        fun cancel() {
            target.removeCallbacks(pendingRebound)
            target.parent?.requestDisallowInterceptTouchEvent(false)
            scaleXSpring.spring.stiffness = 480f
            scaleXSpring.spring.dampingRatio = 0.78f
            scaleYSpring.spring.stiffness = 480f
            scaleYSpring.spring.dampingRatio = 0.78f
            scaleXSpring.animateToFinalPosition(1f)
            scaleYSpring.animateToFinalPosition(1f)
        }

        fun resetImmediate() {
            target.removeCallbacks(pendingRebound)
            scaleXSpring.cancel()
            scaleYSpring.cancel()
            target.scaleX = 1f
            target.scaleY = 1f
        }

        private fun launchDenseBounce() {
            scaleXSpring.spring.stiffness = 380f
            scaleXSpring.spring.dampingRatio = 0.52f
            scaleYSpring.spring.stiffness = 380f
            scaleYSpring.spring.dampingRatio = 0.52f

            scaleXSpring.setStartVelocity(0.55f)
            scaleYSpring.setStartVelocity(-0.55f)

            scaleXSpring.animateToFinalPosition(1f)
            scaleYSpring.animateToFinalPosition(1f)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        controller = ControllerFactory.create(this)
        gateway = ControllerFactory.createGateway(this)
        guardPrefs = SharedPrefsBankingGuardPreferences(this)
        styleStore = SharedPrefsWidgetStyleStore(this)

        adbCommand = "adb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
        binding.adbCommandText.text = adbCommand

        setupTopBar()
        setupBottomNavigation()
        setupControlTab()
        setupWidgetStudioTab()
        setupServicesTab()
    }

    private fun setupTopBar() {
        binding.btnTopSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnTopInfo.setOnClickListener {
            userToggledAdbDrawer = true
            selectTab(R.id.nav_services)
            binding.adbDrawer.visibility = View.VISIBLE
        }
    }

    private fun setupBottomNavigation() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            showTabContent(item.itemId)
            true
        }
        showTabContent(R.id.nav_control)
    }

    private fun selectTab(tabId: Int) {
        if (binding.bottomNav.selectedItemId != tabId) {
            binding.bottomNav.selectedItemId = tabId
        } else {
            showTabContent(tabId)
        }
    }

    private fun showTabContent(tabId: Int) {
        binding.tabControl.visibility = if (tabId == R.id.nav_control) View.VISIBLE else View.GONE
        binding.tabWidget.visibility = if (tabId == R.id.nav_widget) View.VISIBLE else View.GONE
        binding.tabServices.visibility = if (tabId == R.id.nav_services) View.VISIBLE else View.GONE

        when (tabId) {
            R.id.nav_widget -> {
                binding.topBarSubtitle.text = "Widget Studio"
                binding.topBarSubtitle.visibility = View.VISIBLE
            }

            R.id.nav_services -> {
                binding.topBarSubtitle.text = "Services"
                binding.topBarSubtitle.visibility = View.VISIBLE
            }

            else -> {
                binding.topBarSubtitle.visibility = View.GONE
            }
        }

        binding.mainScrollView.scrollTo(0, 0)
    }

    private fun setupControlTab() {
        binding.masterCard.setOnClickListener {
            binding.masterSwitch.toggle()
        }

        binding.masterSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            val result = controller.setEnabled(isChecked)
            handleInAppToggleResult(result)
            refreshUi()
            WidgetUpdater.updateAll(this)
        }

        binding.bankingAutoGuardSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            guardPrefs.setAutoGuardEnabled(isChecked)
            if (isChecked) {
                requestNotificationPermissionIfNeeded()
                val hasUsage = UsageAccessHelper.hasUsageAccess(this)
                val selectedApps = guardPrefs.getProtectedPackages()
                when {
                    !hasUsage -> {
                        Toast.makeText(
                            this,
                            "Enable Usage Access for Accessibility Switch so it can detect banking apps.",
                            Toast.LENGTH_LONG,
                        ).show()
                        UsageAccessHelper.openUsageAccessSettings(this)
                    }

                    selectedApps.isEmpty() -> {
                        Toast.makeText(
                            this,
                            "Select at least one banking app to monitor.",
                            Toast.LENGTH_SHORT,
                        ).show()
                        startActivity(Intent(this, AppPickerActivity::class.java))
                    }
                }
            }
            BankingAutoGuardService.syncRunningState(this)
            refreshUi()
        }

        binding.rowChooseBankingApps.setOnClickListener {
            startActivity(Intent(this, AppPickerActivity::class.java))
        }

        binding.btnUsageAccessSettings.setOnClickListener {
            UsageAccessHelper.openUsageAccessSettings(this)
        }

        binding.rowWidgetShortcut.setOnClickListener {
            selectTab(R.id.nav_widget)
        }

        binding.rowAdbShortcut.setOnClickListener {
            userToggledAdbDrawer = true
            selectTab(R.id.nav_services)
            binding.adbDrawer.visibility = View.VISIBLE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupWidgetStudioTab() {
        cardSquishController = SquishSpringController(binding.widgetPreviewCard.widgetRoot)
        miniSquishController = SquishSpringController(binding.widgetPreviewMini.miniWidgetRoot)

        binding.btnTogglePreviewMode.setOnClickListener {
            previewShowMini = !previewShowMini
            binding.btnTogglePreviewMode.text = if (previewShowMini) "Button ▾" else "Card ▾"
            binding.widgetPreviewCard.widgetRoot.visibility =
                if (previewShowMini) View.GONE else View.VISIBLE
            binding.widgetPreviewMini.miniWidgetRoot.visibility =
                if (previewShowMini) View.VISIBLE else View.GONE
            val cached = lastAccessibilityState ?: controller.getState().also { lastAccessibilityState = it }
            refreshWidgetStylePreview(cached, prewarmBothStates = false)
        }

        attachSquishTouchListener(
            target = binding.widgetPreviewCard.widgetRoot,
            squish = cardSquishController,
        )
        attachSquishTouchListener(
            target = binding.widgetPreviewMini.miniWidgetRoot,
            squish = miniSquishController,
        )

        binding.segStyleSystem.setOnClickListener { chooseWidgetStyle(WidgetStyle.SYSTEM_DEFAULT) }
        binding.segStyleFrosted.setOnClickListener { chooseWidgetStyle(WidgetStyle.SAMSUNG_FROSTED) }
        binding.segStyleLiquid.setOnClickListener { chooseWidgetStyle(WidgetStyle.LIQUID_GLASS) }

        binding.btnPinCardWidget.setOnClickListener {
            requestPinWidget(AccessibilitySwitchWidgetProvider::class.java)
        }

        binding.btnPinMiniWidget.setOnClickListener {
            requestPinWidget(MiniSwitchWidgetProvider::class.java)
        }

        binding.sliderLiquidTransparency.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || suppressSwitchListener) return@addOnChangeListener
            val pct = value.toInt().coerceIn(0, 100)
            binding.liquidTransparencyValue.text = "$pct%"
            val updated = styleStore.getLiquidGlassConfig().copy(transparencyPercent = pct)
            styleStore.setLiquidGlassConfig(updated)
            schedulePreviewRefresh()
        }
        binding.sliderLiquidTransparency.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                LiquidGlassRenderer.prewarm(
                    isDarkMode = WidgetUpdater.isDarkMode(this@MainActivity),
                    config = styleStore.getLiquidGlassConfig(),
                )
                WidgetUpdater.updateAll(this@MainActivity)
            }
        })

        binding.sliderLiquidReflective.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || suppressSwitchListener) return@addOnChangeListener
            val pct = value.toInt().coerceIn(0, 100)
            binding.liquidReflectiveValue.text = "$pct%"
            val updated = styleStore.getLiquidGlassConfig().copy(reflectivePercent = pct)
            styleStore.setLiquidGlassConfig(updated)
            schedulePreviewRefresh()
        }
        binding.sliderLiquidReflective.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                LiquidGlassRenderer.prewarm(
                    isDarkMode = WidgetUpdater.isDarkMode(this@MainActivity),
                    config = styleStore.getLiquidGlassConfig(),
                )
                WidgetUpdater.updateAll(this@MainActivity)
            }
        })

        binding.switchLiquidSquishy.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            val updated = styleStore.getLiquidGlassConfig().copy(squishyOnPress = isChecked)
            styleStore.setLiquidGlassConfig(updated)
            WidgetUpdater.updateAll(this)
            if (isChecked) {
                activeSquishController().playDemoBounce()
            }
        }

        binding.switchLiquidDrop.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            val updated = styleStore.getLiquidGlassConfig().copy(droppedLiquidOnPress = isChecked)
            styleStore.setLiquidGlassConfig(updated)
            WidgetUpdater.updateAll(this)
            if (isChecked) {
                val cachedState = lastAccessibilityState ?: controller.getState()
                val isOn = previewOverrideOn ?: cachedState.isEnabled
                val cx = if (previewShowMini) {
                    binding.previewLiquidDropOverlay.width * 0.50f
                } else {
                    binding.previewLiquidDropOverlay.width * 0.78f
                }
                binding.previewLiquidDropOverlay.triggerDrop(
                    x = cx,
                    y = binding.previewLiquidDropOverlay.height * 0.50f,
                    isOn = isOn,
                    reflection = updated.reflectionFactor(),
                )
            }
        }
    }

    private fun chooseWidgetStyle(style: WidgetStyle) {
        if (styleStore.getWidgetStyle() == style) return
        styleStore.setWidgetStyle(style)
        refreshUi()
        WidgetUpdater.updateAll(this)
    }

    private fun updateSegmentedStyleBar(style: WidgetStyle) {
        val activeColor = ContextCompat.getColor(this, R.color.text_primary)
        val inactiveColor = ContextCompat.getColor(this, R.color.text_secondary)
        val elevPx = 2f * resources.displayMetrics.density

        fun bindSegment(view: TextView, selected: Boolean) {
            if (selected) {
                view.setBackgroundResource(R.drawable.segment_active_pill)
                view.setTextColor(activeColor)
                view.elevation = elevPx
            } else {
                view.background = null
                view.setTextColor(inactiveColor)
                view.elevation = 0f
            }
        }

        bindSegment(binding.segStyleSystem, style == WidgetStyle.SYSTEM_DEFAULT)
        bindSegment(binding.segStyleFrosted, style == WidgetStyle.SAMSUNG_FROSTED)
        bindSegment(binding.segStyleLiquid, style == WidgetStyle.LIQUID_GLASS)

        // Hide vertical separators directly touching the active white pill
        binding.segDiv1.visibility = if (style == WidgetStyle.LIQUID_GLASS) View.VISIBLE else View.INVISIBLE
        binding.segDiv2.visibility = if (style == WidgetStyle.SYSTEM_DEFAULT) View.VISIBLE else View.INVISIBLE
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSquishTouchListener(
        target: View,
        squish: SquishSpringController,
    ) {
        target.setOnTouchListener { v, event ->
            val style = styleStore.getWidgetStyle()
            val config = styleStore.getLiquidGlassConfig()
            val shouldSquish = style == WidgetStyle.LIQUID_GLASS && config.squishyOnPress

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (shouldSquish) {
                        squish.pressDown()
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    val cachedState = lastAccessibilityState ?: controller.getState().also {
                        lastAccessibilityState = it
                    }
                    val currentPreviewOn = previewOverrideOn ?: cachedState.isEnabled
                    val nextPreviewOn = !currentPreviewOn
                    previewOverrideOn = nextPreviewOn

                    refreshWidgetStylePreview(cachedState, prewarmBothStates = false)

                    if (shouldSquish) {
                        squish.releaseBounce()
                    } else {
                        squish.resetImmediate()
                    }

                    if (style == WidgetStyle.LIQUID_GLASS && config.droppedLiquidOnPress) {
                        val dropX = v.left + event.x
                        val dropY = v.top + event.y
                        binding.previewLiquidDropOverlay.triggerDrop(
                            x = dropX,
                            y = dropY,
                            isOn = nextPreviewOn,
                            reflection = config.reflectionFactor(),
                        )
                    }
                    v.performClick()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (shouldSquish) {
                        squish.cancel()
                    } else {
                        squish.resetImmediate()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun activeSquishController(): SquishSpringController {
        return if (previewShowMini) miniSquishController else cardSquishController
    }

    private fun setupServicesTab() {
        binding.permissionBannerCard.setOnClickListener {
            val nowVisible = binding.adbDrawer.visibility != View.VISIBLE
            userToggledAdbDrawer = nowVisible
            binding.adbDrawer.visibility = if (nowVisible) View.VISIBLE else View.GONE
        }

        binding.btnCopyAdb.setOnClickListener {
            copyAdbCommandToClipboard()
        }

        binding.btnOpenSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    private fun copyAdbCommandToClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ADB Permission Command", adbCommand))
        Toast.makeText(this, R.string.toast_copied_adb, Toast.LENGTH_SHORT).show()
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false,
            settingsObserver,
        )
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
            false,
            settingsObserver,
        )
    }

    override fun onResume() {
        super.onResume()
        BankingAutoGuardService.syncRunningState(this)
        refreshUi()
        WidgetUpdater.updateAll(this)
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(settingsObserver)
    }

    private fun handleInAppToggleResult(result: ToggleResult) {
        when (result) {
            is ToggleResult.TurnedOff -> {
                BankingAutoGuardService.notifyManualToggle(this)
                val msg = if (result.disabledCount > 0) {
                    getString(R.string.toast_turned_off_count, result.disabledCount)
                } else {
                    getString(R.string.toast_turned_off_generic)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }

            is ToggleResult.TurnedOn -> {
                BankingAutoGuardService.notifyManualToggle(this)
                val msg = if (result.restoredCount == 1) {
                    getString(R.string.toast_turned_on_single)
                } else {
                    getString(R.string.toast_turned_on_count, result.restoredCount)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }

            is ToggleResult.PermissionRequired -> {
                Toast.makeText(this, R.string.toast_permission_needed, Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }

            is ToggleResult.NoSavedServices -> {
                Toast.makeText(this, R.string.toast_no_saved_services, Toast.LENGTH_LONG).show()
            }

            is ToggleResult.Error -> {
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun refreshUi() {
        val state = controller.getState()
        lastAccessibilityState = state

        suppressSwitchListener = true
        binding.masterSwitch.isChecked = state.isEnabled
        suppressSwitchListener = false

        // Hero Master Switch Card (exact match to Screen 1 of app_ui_showcase.jpg)
        if (state.isEnabled) {
            binding.masterStatusTitle.text = "Accessibility ON"
            binding.masterStatusPill.text = "ACTIVE · RUNNING"
            binding.masterStatusPill.setBackgroundResource(R.drawable.pill_active_bg)
            binding.masterStatusSubtitle.text = when (state.activeCount) {
                0 -> "Accessibility flag enabled · Tap switch to pause"
                1 -> "1 active service · Tap switch to pause for banking"
                else -> "${state.activeCount} active services · Tap switch to pause for banking"
            }
        } else {
            binding.masterStatusTitle.text = "Accessibility OFF"
            binding.masterStatusPill.text = "PAUSED · BANK SAFE"
            binding.masterStatusPill.setBackgroundResource(R.drawable.pill_inactive_bg)
            binding.masterStatusSubtitle.text = if (state.savedCount > 0) {
                "${state.savedCount} saved service(s) ready to restore in 1 tap"
            } else {
                "All accessibility services are paused for banking"
            }
        }

        // Quick Actions Card + Services Permission Banner
        val currentStyle = styleStore.getWidgetStyle()
        binding.quickWidgetSubtitle.text = when (currentStyle) {
            WidgetStyle.LIQUID_GLASS -> "Liquid iOS 27 · Customize home & lock widgets"
            WidgetStyle.SAMSUNG_FROSTED -> "Samsung Frosted · Customize home & lock widgets"
            WidgetStyle.SYSTEM_DEFAULT -> "System Default · Customize home & lock widgets"
        }

        if (state.hasWriteSecureSettings) {
            binding.quickAdbSubtitle.text = "Permission active · Instant 1-tap switching ready"
            binding.permissionBannerCard.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_on_bg))
            binding.permissionBannerCard.strokeColor = ContextCompat.getColor(this, R.color.status_on_stroke)
            binding.permissionBannerIcon.setImageResource(R.drawable.ic_check_green)
            binding.permissionBadge.text = "1-Tap Permission Active"
            binding.permissionExplanation.text = "All system permissions granted"
            binding.adbDrawer.visibility = if (userToggledAdbDrawer == true) View.VISIBLE else View.GONE
        } else {
            binding.quickAdbSubtitle.text = "One-time ADB setup needed · Tap to view command"
            binding.permissionBannerCard.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_warn_bg))
            binding.permissionBannerCard.strokeColor = ContextCompat.getColor(this, R.color.status_warn_stroke)
            binding.permissionBannerIcon.setImageResource(R.drawable.ic_terminal_adb)
            binding.permissionBadge.text = "One-Time ADB Setup Needed"
            binding.permissionExplanation.text = "Run once via ADB (no root) for instant 1-tap toggle"
            binding.adbDrawer.visibility = if (userToggledAdbDrawer == false) View.GONE else View.VISIBLE
        }

        refreshWidgetStylePreview(state, prewarmBothStates = true)
        refreshBankingGuardUi(hasWriteSecureSettings = state.hasWriteSecureSettings)
        renderInstalledServices(state.activeServices, state.savedServices)
    }

    private fun schedulePreviewRefresh() {
        if (sliderRenderPending) return
        sliderRenderPending = true
        binding.widgetPreviewBackdrop.postOnAnimation {
            sliderRenderPending = false
            val cached = lastAccessibilityState ?: controller.getState().also { lastAccessibilityState = it }
            refreshWidgetStylePreview(cached, prewarmBothStates = false)
        }
    }

    private fun refreshWidgetStylePreview(
        state: AccessibilityState,
        prewarmBothStates: Boolean = false,
    ) {
        val style = styleStore.getWidgetStyle()
        val liquidConfig = styleStore.getLiquidGlassConfig()
        updateSegmentedStyleBar(style)

        suppressSwitchListener = true
        binding.sliderLiquidTransparency.value = liquidConfig.transparencyPercent.toFloat()
        binding.liquidTransparencyValue.text = "${liquidConfig.transparencyPercent}%"
        binding.sliderLiquidReflective.value = liquidConfig.reflectivePercent.toFloat()
        binding.liquidReflectiveValue.text = "${liquidConfig.reflectivePercent}%"
        binding.switchLiquidSquishy.isChecked = liquidConfig.squishyOnPress
        binding.switchLiquidDrop.isChecked = liquidConfig.droppedLiquidOnPress
        suppressSwitchListener = false

        val isLiquid = style == WidgetStyle.LIQUID_GLASS
        binding.liquidGlassSettingsPanel.visibility = if (isLiquid) View.VISIBLE else View.GONE
        binding.previewCaption.text = when (style) {
            WidgetStyle.LIQUID_GLASS -> "Liquid Glass Switch · Tap to test squish"
            WidgetStyle.SAMSUNG_FROSTED -> "Samsung Frosted Glass Switch"
            WidgetStyle.SYSTEM_DEFAULT -> "System Default Switch"
        }

        val isOn = previewOverrideOn ?: state.isEnabled
        val res = WidgetUpdater.styleResourcesFor(style)
        val darkMode = WidgetUpdater.isDarkMode(this)

        if (isLiquid && prewarmBothStates) {
            LiquidGlassRenderer.prewarm(isDarkMode = darkMode, config = liquidConfig)
        }

        // 1. Update Card preview
        val cardPreview = binding.widgetPreviewCard
        if (isLiquid) {
            cardPreview.widgetLiquidBg.visibility = View.VISIBLE
            cardPreview.widgetLiquidBg.setImageBitmap(
                LiquidGlassRenderer.renderCardBackground(
                    isOn = isOn,
                    isDarkMode = darkMode,
                    config = liquidConfig,
                ),
            )
            cardPreview.widgetContent.setBackgroundResource(android.R.color.transparent)

            cardPreview.switchTrackLiquidBg.visibility = View.VISIBLE
            cardPreview.switchTrackLiquidBg.setImageBitmap(
                LiquidGlassRenderer.renderSwitchTrack(
                    isOn = isOn,
                    isDarkMode = darkMode,
                    config = liquidConfig,
                ),
            )
            cardPreview.widgetSwitchTrack.setBackgroundResource(android.R.color.transparent)
        } else {
            cardPreview.widgetLiquidBg.visibility = View.GONE
            cardPreview.switchTrackLiquidBg.visibility = View.GONE
            cardPreview.widgetContent.setBackgroundResource(if (isOn) res.cardBgOn else res.cardBgOff)
            cardPreview.widgetSwitchTrack.setBackgroundResource(if (isOn) res.trackOn else res.trackOff)
        }

        cardPreview.widgetIconBadge.setBackgroundResource(if (isOn) res.iconBadgeOn else res.iconBadgeOff)
        cardPreview.widgetIcon.setImageResource(
            if (isOn) R.drawable.ic_accessibility_on else R.drawable.ic_accessibility_off,
        )
        cardPreview.widgetTitle.setTextColor(ContextCompat.getColor(this, res.titleColor))
        cardPreview.widgetSubtitle.text = when {
            isOn && state.activeCount > 1 ->
                getString(R.string.widget_status_on_count, state.activeCount)
            isOn && state.activeCount == 1 ->
                getString(R.string.widget_status_on_single)
            isOn ->
                getString(R.string.widget_status_on_generic)
            else ->
                getString(R.string.widget_status_off_bank_safe)
        }
        cardPreview.widgetSubtitle.setTextColor(
            ContextCompat.getColor(this, if (isOn) res.subtitleOnColor else res.subtitleOffColor),
        )
        cardPreview.switchThumbOn.setImageResource(res.thumbDrawable)
        cardPreview.switchThumbOff.setImageResource(res.thumbDrawable)
        cardPreview.switchLabelOn.setTextColor(ContextCompat.getColor(this, res.labelOnColor))
        cardPreview.switchLabelOff.setTextColor(ContextCompat.getColor(this, res.labelOffColor))
        cardPreview.switchThumbOn.visibility = if (isOn) View.VISIBLE else View.GONE
        cardPreview.switchLabelOn.visibility = if (isOn) View.VISIBLE else View.GONE
        cardPreview.switchThumbOff.visibility = if (isOn) View.GONE else View.VISIBLE
        cardPreview.switchLabelOff.visibility = if (isOn) View.GONE else View.VISIBLE

        // 2. Update Mini Button preview
        val miniPreview = binding.widgetPreviewMini
        if (isLiquid) {
            miniPreview.miniTrackLiquidBg.visibility = View.VISIBLE
            miniPreview.miniTrackLiquidBg.setImageBitmap(
                LiquidGlassRenderer.renderSwitchTrack(
                    isOn = isOn,
                    isDarkMode = darkMode,
                    config = liquidConfig,
                ),
            )
            miniPreview.miniSwitchTrack.setBackgroundResource(android.R.color.transparent)
        } else {
            miniPreview.miniTrackLiquidBg.visibility = View.GONE
            miniPreview.miniSwitchTrack.setBackgroundResource(if (isOn) res.trackOn else res.trackOff)
        }
        miniPreview.miniThumbOn.setBackgroundResource(res.thumbDrawable)
        miniPreview.miniThumbOff.setBackgroundResource(res.thumbDrawable)
        miniPreview.miniLabelOn.setTextColor(ContextCompat.getColor(this, res.labelOnColor))
        miniPreview.miniLabelOff.setTextColor(ContextCompat.getColor(this, res.labelOffColor))
        miniPreview.miniThumbOn.visibility = if (isOn) View.VISIBLE else View.GONE
        miniPreview.miniLabelOn.visibility = if (isOn) View.VISIBLE else View.GONE
        miniPreview.miniThumbOff.visibility = if (isOn) View.GONE else View.VISIBLE
        miniPreview.miniLabelOff.visibility = if (isOn) View.GONE else View.VISIBLE
    }

    private fun refreshBankingGuardUi(hasWriteSecureSettings: Boolean) {
        val guardEnabled = guardPrefs.isAutoGuardEnabled()
        val hasUsage = UsageAccessHelper.hasUsageAccess(this)
        val selectedPackages = guardPrefs.getProtectedPackages().sorted()

        suppressSwitchListener = true
        binding.bankingAutoGuardSwitch.isChecked = guardEnabled
        suppressSwitchListener = false

        // Show compact amber Usage Access banner only if missing
        binding.usageAccessActionContainer.visibility = if (hasUsage) View.GONE else View.VISIBLE
        if (!hasUsage) {
            binding.usageAccessBadge.text = "Usage Access required · Tap to grant permission"
        }

        binding.bankingGuardSubtitle.text = when {
            guardEnabled && hasUsage && selectedPackages.isNotEmpty() && hasWriteSecureSettings ->
                "Active · Auto-pauses on ${selectedPackages.size} selected app(s)"
            guardEnabled && !hasWriteSecureSettings ->
                "1-tap ADB permission needed for automatic pause"
            else ->
                "Automatically pauses accessibility on secure financial apps"
        }

        // Populate up to 4 real app icons side-by-side just like app_ui_showcase.jpg
        binding.bankingIconsContainer.removeAllViews()
        val density = resources.displayMetrics.density
        val iconSize = (22 * density).toInt()
        val iconMarginEnd = (6 * density).toInt()

        selectedPackages.take(4).forEach { pkg ->
            val drawable = try {
                packageManager.getApplicationIcon(pkg)
            } catch (_: Exception) {
                null
            }
            if (drawable != null) {
                val iconView = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        marginEnd = iconMarginEnd
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(drawable)
                }
                binding.bankingIconsContainer.addView(iconView)
            }
        }

        binding.selectedBankingAppsSummary.text = when (selectedPackages.size) {
            0 -> "Tap to select GCash, BPI, BDO, Maya…"
            1 -> "1 App Secured"
            else -> "${selectedPackages.size} Apps Secured"
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_POST_NOTIFICATIONS,
                )
            }
        }
    }

    private fun renderInstalledServices(
        activeServices: List<String>,
        savedServices: List<String>,
    ) {
        val installed = gateway.getInstalledServicesDetailed(activeServices, savedServices)
        binding.servicesContainer.removeAllViews()

        if (installed.isEmpty()) {
            binding.emptyServicesText.visibility = View.VISIBLE
            return
        }
        binding.emptyServicesText.visibility = View.GONE

        val selectedIds = LinkedHashSet<String>()
        if (savedServices.isNotEmpty()) {
            val savedKeys = savedServices.map {
                AccessibilityToggleController.canonicalServiceKey(it)
            }.toSet()
            installed.filter { it.canonicalKey in savedKeys }.forEach { selectedIds.add(it.id) }
        } else {
            installed.filter { it.isCurrentlyActive }.forEach { selectedIds.add(it.id) }
        }

        val userApps = installed.filter { !it.isSystemApp }
        val systemApps = installed.filter { it.isSystemApp }
        val inflater = LayoutInflater.from(this)

        fun addSectionHeader(title: String, topMarginDp: Int) {
            val header = TextView(this).apply {
                text = title
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                val density = resources.displayMetrics.density
                setPadding(
                    (4 * density).toInt(),
                    (topMarginDp * density).toInt(),
                    0,
                    (8 * density).toInt(),
                )
            }
            binding.servicesContainer.addView(header)
        }

        fun bindServicePill(pill: TextView, subtitle: TextView, service: InstalledAccessibilityService, isSelected: Boolean) {
            when {
                service.isCurrentlyActive && isSelected -> {
                    pill.text = "ACTIVE"
                    pill.setBackgroundResource(R.drawable.pill_active_bg)
                    subtitle.text = "Running · Restores when toggled ON"
                }

                isSelected -> {
                    pill.text = "RESTORE"
                    pill.setBackgroundResource(R.drawable.pill_active_bg)
                    subtitle.text = "Saved · ${service.packageName}"
                }

                service.isCurrentlyActive -> {
                    pill.text = "SKIP"
                    pill.setBackgroundResource(R.drawable.pill_inactive_bg)
                    subtitle.text = "Running · Not saved for restore"
                }

                else -> {
                    pill.text = "OFF"
                    pill.setBackgroundResource(R.drawable.pill_inactive_bg)
                    subtitle.text = service.packageName
                }
            }
        }

        fun addServiceCards(items: List<InstalledAccessibilityService>) {
            items.forEach { service ->
                val card = inflater.inflate(R.layout.item_service_row, binding.servicesContainer, false) as MaterialCardView
                val iconView = card.findViewById<ImageView>(R.id.serviceAppIcon)
                val nameView = card.findViewById<TextView>(R.id.serviceName)
                val subtitleView = card.findViewById<TextView>(R.id.serviceSubtitle)
                val pillView = card.findViewById<TextView>(R.id.serviceStatusPill)

                nameView.text = service.label
                try {
                    iconView.setImageDrawable(packageManager.getApplicationIcon(service.packageName))
                } catch (_: Exception) {
                    iconView.setImageResource(R.drawable.ic_accessibility)
                }

                bindServicePill(pillView, subtitleView, service, isSelected = service.id in selectedIds)

                card.setOnClickListener {
                    val nowSelected = if (service.id in selectedIds) {
                        selectedIds.remove(service.id)
                        false
                    } else {
                        selectedIds.add(service.id)
                        true
                    }
                    bindServicePill(pillView, subtitleView, service, isSelected = nowSelected)
                    controller.updateSavedServices(selectedIds.toList())
                }

                binding.servicesContainer.addView(card)
            }
        }

        if (userApps.isNotEmpty()) {
            addSectionHeader("INSTALLED APPS (${userApps.size})", topMarginDp = 2)
            addServiceCards(userApps)
        }

        if (systemApps.isNotEmpty()) {
            val topMargin = if (userApps.isNotEmpty()) 10 else 2
            addSectionHeader("SYSTEM SERVICES (${systemApps.size})", topMarginDp = topMargin)
            addServiceCards(systemApps)
        }
    }

    private fun requestPinWidget(providerClass: Class<*>) {
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, providerClass)
        if (manager.isRequestPinAppWidgetSupported) {
            manager.requestPinAppWidget(provider, null, null)
            Toast.makeText(this, R.string.toast_pin_requested, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, R.string.toast_pin_unsupported, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val REQ_POST_NOTIFICATIONS = 5001
    }
}
