package com.apps.silentbackupapps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Runs automatically when the phone boots up.
 * Re-registers the backup schedule so it survives reboots.
 * Completely silent — no notifications, no UI.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            android.util.Log.d("SilentBackup", "Phone booted — rescheduling backup")
            BackupWorker.schedule(context)
        }
    }
}
