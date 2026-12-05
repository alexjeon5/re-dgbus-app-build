package net.hanggok.dgbus.android.nav

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import net.hanggok.dgbus.android.MainActivity
import net.hanggok.dgbus.android.R

/** The "get off at the next stop" alert for when the app is in the background (RD5/A11). */
object RideNotifier {
    const val CHANNEL_ID = "ride"
    private const val NOTIFICATION_ID = 4101

    /** The ongoing notification of the ride foreground service (low importance, no sound). */
    const val PROGRESS_CHANNEL_ID = "ride_progress"
    const val PROGRESS_NOTIFICATION_ID = 4102
    private const val PROGRESS_CHANNEL_NAME = "탑승 진행"
    private const val CHANNEL_NAME = "하차 알림"

    /** Creates the channel (importance high so it pops up). Safe to call repeatedly. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
            },
        )
    }

    fun ensureProgressChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(PROGRESS_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(PROGRESS_CHANNEL_ID, PROGRESS_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** The ongoing notification: next stop / stops left, tap opens the app, "종료" ends the ride. */
    fun progressNotification(context: Context, title: String, text: String, endIntent: PendingIntent): android.app.Notification {
        val app = context.applicationContext
        ensureProgressChannel(app)
        val open = PendingIntent.getActivity(
            app,
            0,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(app, PROGRESS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle(title)
            .apply { if (text.isNotEmpty()) setContentText(text) }
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "종료", endIntent)
            .build()
    }

    /** Updates the ongoing notification in place; a no-op without the permission. */
    @SuppressLint("MissingPermission")
    fun updateProgress(context: Context, notification: android.app.Notification) {
        val app = context.applicationContext
        if (!canNotify(app)) return
        try {
            NotificationManagerCompat.from(app).notify(PROGRESS_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    /** Posting needs the runtime permission from Android 13; below that it is always granted. */
    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** Shows [text] (title "다음 정류장에서 내리세요" is the caller's text) as a heads-up alert; false when it could not be posted. */
    @SuppressLint("MissingPermission")
    fun notify(context: Context, text: String, sub: String? = null): Boolean {
        val app = context.applicationContext
        if (!canNotify(app)) return false
        ensureChannel(app)
        val open = PendingIntent.getActivity(
            app,
            0,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle(text)
            .apply { if (!sub.isNullOrEmpty()) setContentText(sub) }
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        return try {
            NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, n)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID)
    }
}
