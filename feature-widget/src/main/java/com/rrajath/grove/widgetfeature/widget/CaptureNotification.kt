package com.rrajath.grove.widgetfeature.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.rrajath.grove.widgetfeature.R

/**
 * Optional persistent "Capture" notification (PRD §8): a low-priority,
 * silent, ongoing notification whose tap opens the capture flow.
 */
object CaptureNotification {

    private const val CHANNEL_ID = "capture-shortcut"
    private const val NOTIFICATION_ID = 200

    // Below API 33 POST_NOTIFICATIONS isn't a runtime permission, and
    // checkSelfPermission always reports it denied, so the notification could
    // never be shown there.
    fun canShow(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED

    fun show(context: Context) {
        if (!canShow(context)) return
        val host = context.widgetHostOrNull() ?: return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.widget_capture_channel), NotificationManager.IMPORTANCE_MIN)
            )
        }
        val pending = PendingIntent.getActivity(
            context, 1, host.mainIntent(WidgetLinks.capture()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(host.notificationMarkColor.value)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.widget_capture_notification_text))
            .setContentIntent(pending)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    fun hide(context: Context) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
    }
}
