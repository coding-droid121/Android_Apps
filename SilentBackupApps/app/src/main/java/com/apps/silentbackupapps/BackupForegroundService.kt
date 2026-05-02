package com.apps.silentbackupapps

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * A minimal foreground service required on Samsung One UI to prevent
 * the OS from killing background uploads mid-way.
 *
 * The notification is created but set to IMPORTANCE_MIN so it is:
 * - Not shown on lock screen
 * - No sound or vibration
 * - Hidden from the status bar on most Samsung devices
 * - You won't see or hear anything at 4AM
 */
class BackupForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "silent_backup_channel"
    }

    override fun onCreate() {
        super.onCreate()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            createSilentNotificationChannel()
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Backup")
            .setContentText("Running in background")
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setPriority(NotificationCompat.PRIORITY_MIN)  // as quiet as possible
            .setSilent(true)
            .setOngoing(true)
            .build()
        startForeground(1, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.O)
    private fun createSilentNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Silent Backup",
            NotificationManager.IMPORTANCE_MIN  // silent, no heads-up
        ).apply {
            description = "Background backup notifications"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }
}
