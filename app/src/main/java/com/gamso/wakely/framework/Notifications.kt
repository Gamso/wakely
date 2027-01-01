package com.gamso.wakely.framework

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import com.gamso.wakely.R

object Notifications {
    const val CHANNEL_ALARM = "alarm"
    const val CHANNEL_SUMMARY = "summary"
    const val CHANNEL_MISSED = "missed"
    const val CHANNEL_AWAKE_SKIP = "awake_skip"
    const val CHANNEL_FALLBACK = "alarm_fallback"

    fun createChannels(context: Context) {
        val alarm = NotificationChannel(
            CHANNEL_ALARM,
            context.getString(R.string.notif_channel_alarm),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notif_channel_alarm_desc)
            setSound(null, null) // sound is played by AlarmService
            enableVibration(false)
        }
        val summary = NotificationChannel(
            CHANNEL_SUMMARY,
            context.getString(R.string.notif_channel_summary),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_channel_summary_desc)
        }
        val missed = NotificationChannel(
            CHANNEL_MISSED,
            context.getString(R.string.notif_channel_missed),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_channel_missed_desc)
        }
        val awakeSkip = NotificationChannel(
            CHANNEL_AWAKE_SKIP,
            context.getString(R.string.notif_channel_awake_skip),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notif_channel_awake_skip_desc)
        }
        // The only channel with an alarm sound: nothing else plays one when the ringing service is refused.
        val fallback = NotificationChannel(
            CHANNEL_FALLBACK,
            context.getString(R.string.notif_channel_fallback),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notif_channel_fallback_desc)
            setSound(
                Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/raw/aosp_argon"),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannels(listOf(alarm, summary, missed, awakeSkip, fallback))
    }
}
