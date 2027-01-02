package com.gamso.wakely.framework

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.gamso.wakely.R
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.presentation.MainActivity
import com.gamso.wakely.presentation.common.DatePatterns
import java.time.LocalTime

/**
 * Rings through a notification when the system refuses [AlarmService]: its channel plays an alarm sound, again and
 * again until the notification is opened or dismissed. No snooze, gradual volume or chosen sound, but the alarm is
 * heard.
 */
object FallbackAlarmNotifier {
    private const val NOTIFICATION_ID = 5
    private const val TIMEOUT_MS = 10 * 60 * 1000L

    fun show(context: Context, info: RingInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val time = LocalTime.now().format(DatePatterns.timeFormatter(context))
        val name = info.label.ifBlank { context.getString(R.string.notif_ring_text_default) }
        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_FALLBACK)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(context.getString(R.string.notif_ring_title, time))
            .setContentText(name)
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.notif_fallback_text, name)))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .build()
        // Repeats the sound of the channel until the user reacts.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }
}
