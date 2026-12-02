package pt.felipe.logbook.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps the logbook running while an update downloads, so leaving the app (or the phone locking) doesn't stop
 * the download. The download itself is [Updater.start]; this only holds the app awake and shows the progress
 * in a notification (hidden when notifications are off for the app). Same as Compras.
 */
class UpdateService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(this, 0)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 42
        private const val CHANNEL = "update"

        private fun notification(ctx: Context, percent: Int): Notification {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Downloading the new version")
                .setContentText("Android asks to install it next.")
                .setProgress(100, percent, percent == 0)
                .setOngoing(true)
                .build()
        }

        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, UpdateService::class.java)) }

        /** Updates the progress shown; does nothing when notifications are off. */
        fun progress(ctx: Context, percent: Int) {
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(ID, notification(ctx, percent)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, UpdateService::class.java)) }
    }
}
