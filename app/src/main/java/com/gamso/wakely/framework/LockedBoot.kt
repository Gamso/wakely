package com.gamso.wakely.framework

import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.gamso.wakely.data.local.LockedBootPrefs
import com.gamso.wakely.data.scheduler.AndroidAlarmScheduler
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.repository.TimeProvider
import com.gamso.wakely.domain.usecase.LockedRings
import java.time.LocalDateTime

/** False between a reboot and the first unlock: the alarms and the settings cannot be read yet. */
internal val Context.isUserUnlocked: Boolean
    get() = getSystemService(UserManager::class.java).isUserUnlocked

/**
 * Rings before the first unlock after a reboot (an update installed at night, for instance). Nothing here may touch the
 * dependency container: it reads storages that are still encrypted.
 */
internal object LockedBoot {

    private fun rings(context: Context): LockedRings {
        val plan = LockedBootPrefs(context)
        return LockedRings(plan, AndroidAlarmScheduler(context, plan), TimeProvider { LocalDateTime.now() })
    }

    fun schedule(context: Context) = rings(context).schedule()

    /** No pattern is asked to stop the alarm: it cannot be read yet. */
    fun onAlarm(context: Context, intent: Intent) {
        val kind = runCatching { RingKind.valueOf(intent.getStringExtra(AlarmReceiver.EXTRA_KIND).orEmpty()) }
            .getOrNull() ?: return
        val key = RingKey(kind, intent.getLongExtra(AlarmReceiver.EXTRA_ID, -1L))
        val info = when (intent.action) {
            AlarmReceiver.ACTION_FIRED -> rings(context).fired(key)
            AlarmReceiver.ACTION_SNOOZE_FIRED -> rings(context).snoozeFired(key)
            else -> null
        }
        if (info != null) AlarmService.start(context, info, askPattern = false)
    }

    fun snooze(context: Context, ringing: RingingAlarm) = rings(context).snooze(ringing.key, ringing.snoozeMinutes)
}
