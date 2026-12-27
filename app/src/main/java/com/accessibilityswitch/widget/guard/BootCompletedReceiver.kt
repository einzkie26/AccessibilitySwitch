package com.accessibilityswitch.widget.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.accessibilityswitch.widget.widget.WidgetUpdater

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                WidgetUpdater.updateAll(context)
                BankingAutoGuardService.syncRunningState(context)
            }
        }
    }
}
