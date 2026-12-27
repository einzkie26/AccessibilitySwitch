package com.accessibilityswitch.widget.guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.accessibilityswitch.widget.MainActivity
import com.accessibilityswitch.widget.R
import com.accessibilityswitch.widget.core.ControllerFactory
import com.accessibilityswitch.widget.widget.WidgetUpdater

class BankingAutoGuardService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var guardPrefs: SharedPrefsBankingGuardPreferences
    private lateinit var engine: BankingAutoGuardEngine
    private var usageStatsManager: UsageStatsManager? = null

    private var isScreenInteractive = true
    private var lastQueryWallMs = 0L
    private var lastForegroundPackage: String? = null
    private var lastNotificationText: String? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!isScreenInteractive) return
            pollForegroundApp()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    handler.removeCallbacks(pollRunnable)
                }

                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT,
                -> {
                    isScreenInteractive = true
                    lastQueryWallMs = 0L
                    handler.removeCallbacks(pollRunnable)
                    handler.post(pollRunnable)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        guardPrefs = SharedPrefsBankingGuardPreferences(this)
        engine = BankingAutoGuardEngine(
            controller = ControllerFactory.create(this),
            prefs = guardPrefs,
        )
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isScreenInteractive = powerManager?.isInteractive ?: true

        ensureNotificationChannel()
        startForegroundSafe(buildNotification(idleStatusText()))

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val restored = engine.restoreIfAutoPausedNow()
                if (restored is GuardAction.RestoredAfterExit) {
                    WidgetUpdater.updateAll(this)
                }
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_MANUAL_OVERRIDE -> {
                engine.onManualUserToggle()
                updateNotificationIfChanged(idleStatusText())
                return START_STICKY
            }
        }

        if (!guardPrefs.isAutoGuardEnabled() || guardPrefs.getProtectedPackages().isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        updateNotificationIfChanged(idleStatusText())
        handler.removeCallbacks(pollRunnable)
        if (isScreenInteractive) {
            handler.post(pollRunnable)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(pollRunnable)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
            // Receiver may already be unregistered.
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun pollForegroundApp() {
        if (!UsageAccessHelper.hasUsageAccess(this)) {
            updateNotificationIfChanged("Usage Access needed to detect banking apps")
            return
        }

        val protectedPackages = guardPrefs.getProtectedPackages()
        if (protectedPackages.isEmpty()) {
            val action = engine.restoreIfAutoPausedNow()
            if (action is GuardAction.RestoredAfterExit) {
                WidgetUpdater.updateAll(this)
            }
            stopSelf()
            return
        }

        val latestResumed = queryLatestForegroundPackage()
        if (latestResumed != null && !BankingAutoGuardEngine.isTransientSystemOverlay(latestResumed)) {
            lastForegroundPackage = latestResumed
        }

        val action = engine.onPoll(
            foregroundPackage = lastForegroundPackage,
            protectedPackages = protectedPackages,
            nowMs = SystemClock.elapsedRealtime(),
        )

        when (action) {
            is GuardAction.PausedForApp -> {
                val appName = resolveAppLabel(action.packageName)
                WidgetUpdater.updateAll(this)
                updateNotificationIfChanged("Accessibility paused for $appName")
                Toast.makeText(
                    this,
                    "Accessibility OFF for $appName",
                    Toast.LENGTH_SHORT,
                ).show()
            }

            is GuardAction.RestoredAfterExit -> {
                WidgetUpdater.updateAll(this)
                updateNotificationIfChanged(idleStatusText())
                val msg = if (action.restoredCount == 1) {
                    getString(R.string.toast_turned_on_single)
                } else {
                    getString(R.string.toast_turned_on_count, action.restoredCount)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }

            is GuardAction.PermissionMissing -> {
                updateNotificationIfChanged("Grant ADB permission for automatic switching")
            }

            is GuardAction.None -> {
                // Keep existing notification text.
            }
        }
    }

    private fun queryLatestForegroundPackage(): String? {
        val manager = usageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val start = if (lastQueryWallMs == 0L) {
            now - INITIAL_LOOKBACK_MS
        } else {
            (lastQueryWallMs - QUERY_OVERLAP_MS).coerceAtLeast(now - INITIAL_LOOKBACK_MS)
        }
        lastQueryWallMs = now

        val events = try {
            manager.queryEvents(start, now)
        } catch (_: Exception) {
            return null
        } ?: return null

        val event = UsageEvents.Event()
        var latestPkg: String? = null
        var latestTimestamp = -1L

        val targetEventType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            @Suppress("DEPRECATION")
            UsageEvents.Event.MOVE_TO_FOREGROUND
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == targetEventType && event.timeStamp >= latestTimestamp) {
                val pkg = event.packageName
                if (!pkg.isNullOrBlank()) {
                    latestTimestamp = event.timeStamp
                    latestPkg = pkg
                }
            }
        }
        return latestPkg
    }

    private fun idleStatusText(): String {
        val count = guardPrefs.getProtectedPackages().size
        return when {
            guardPrefs.isAutoPausedByGuard() -> "Accessibility paused for banking app"
            count == 1 -> "Watching 1 banking app"
            count > 1 -> "Watching $count banking apps"
            else -> "Banking Auto-Pause active"
        }
    }

    private fun resolveAppLabel(packageName: String): String {
        return try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Banking Auto-Pause Guard",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Monitors selected banking apps to pause and restore accessibility automatically."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            3001,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_accessibility)
            .setContentTitle("Banking Auto-Pause")
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .build()
    }

    private fun updateNotificationIfChanged(contentText: String) {
        if (contentText == lastNotificationText) return
        lastNotificationText = contentText
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "banking_auto_guard_channel"
        private const val NOTIFICATION_ID = 4101
        private const val POLL_INTERVAL_MS = 400L
        private const val INITIAL_LOOKBACK_MS = 60_000L
        private const val QUERY_OVERLAP_MS = 1_000L

        const val ACTION_START = "com.accessibilityswitch.widget.guard.START"
        const val ACTION_STOP = "com.accessibilityswitch.widget.guard.STOP"
        const val ACTION_MANUAL_OVERRIDE = "com.accessibilityswitch.widget.guard.MANUAL_OVERRIDE"

        fun syncRunningState(context: Context) {
            val appContext = context.applicationContext
            val prefs = SharedPrefsBankingGuardPreferences(appContext)
            val shouldRun = prefs.isAutoGuardEnabled() &&
                prefs.getProtectedPackages().isNotEmpty() &&
                UsageAccessHelper.hasUsageAccess(appContext)

            if (shouldRun) {
                val startIntent = Intent(appContext, BankingAutoGuardService::class.java).apply {
                    action = ACTION_START
                }
                ContextCompat.startForegroundService(appContext, startIntent)
            } else {
                val stopIntent = Intent(appContext, BankingAutoGuardService::class.java).apply {
                    action = ACTION_STOP
                }
                try {
                    appContext.startService(stopIntent)
                } catch (_: Exception) {
                    appContext.stopService(Intent(appContext, BankingAutoGuardService::class.java))
                }
            }
        }

        fun notifyManualToggle(context: Context) {
            val appContext = context.applicationContext
            val prefs = SharedPrefsBankingGuardPreferences(appContext)
            if (prefs.isAutoPausedByGuard()) {
                prefs.setAutoPausedByGuard(false)
            }
            if (prefs.isAutoGuardEnabled()) {
                val intent = Intent(appContext, BankingAutoGuardService::class.java).apply {
                    action = ACTION_MANUAL_OVERRIDE
                }
                try {
                    appContext.startService(intent)
                } catch (_: Exception) {
                    // Service may not be running.
                }
            }
        }
    }
}
