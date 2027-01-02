package com.gamso.wakely.framework

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.gamso.wakely.appContainer
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** An error while planning the next rings is logged: crashing would also stop the alarm that is ringing. */
private val logErrors = CoroutineExceptionHandler { _, error -> Log.e("Wakely", "Background work failed", error) }

private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + logErrors)

private fun BroadcastReceiver.launchAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    receiverScope.launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}

/** Receives system alarms and decides (through the domain) whether to ring. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) =
        if (context.isUserUnlocked) handle(context, intent) else LockedBoot.onAlarm(context, intent)

    private fun handle(context: Context, intent: Intent) {
        val container = context.appContainer
        if (intent.action == ACTION_SUMMARY) {
            launchAsync {
                val tomorrow = container.timeProvider.now().toLocalDate().plusDays(1)
                SummaryNotifier.show(
                    context,
                    container.getDayPlan(tomorrow),
                    container.settingsRepository.getSkipButtons(),
                )
                container.rescheduleAlarms() // schedules the next summary
            }
            return
        }
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        if (id < 0) return
        val kind = runCatching { RingKind.valueOf(intent.getStringExtra(EXTRA_KIND).orEmpty()) }
            .getOrDefault(RingKind.ALARM)
        val key = RingKey(kind, id)
        if (intent.action == ACTION_SKIP) {
            val at = scheduledAt(intent)
            launchAsync {
                container.skipNextRing(key, at)
                // Post the plan again, without the ring that was just skipped.
                val date = at?.toLocalDate() ?: container.timeProvider.now().toLocalDate().plusDays(1)
                SummaryNotifier.show(context, container.getDayPlan(date), container.settingsRepository.getSkipButtons())
            }
            return
        }
        if (intent.action == ACTION_PRECHECK) {
            // An old check without its ring is dropped: the next reschedule plans a new one.
            scheduledAt(intent)?.let { ringAt -> launchAsync { container.stepCheck(key, ringAt) } }
            return
        }
        launchAsync {
            val ring: suspend (RingInfo) -> Unit = { info ->
                AlarmService.start(context, info, askPattern = container.settingsRepository.getUnlockPattern() != null)
            }
            when (intent.action) {
                ACTION_SNOOZE_FIRED -> container.handleSnoozeFired(key, scheduledAt(intent))?.let { ring(it) }
                else -> container.handleRingFired(key, ring)
            }
        }
    }

    private fun scheduledAt(intent: Intent): LocalDateTime? =
        intent.getLongExtra(EXTRA_SCHEDULED_AT, -1L).takeIf { it > 0 }?.let {
            LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault())
        }

    companion object {
        const val ACTION_FIRED = "com.gamso.wakely.action.ALARM_FIRED"
        const val ACTION_SNOOZE_FIRED = "com.gamso.wakely.action.SNOOZE_FIRED"
        const val ACTION_SKIP = "com.gamso.wakely.action.SKIP"
        const val ACTION_PRECHECK = "com.gamso.wakely.action.PRECHECK"
        const val ACTION_SUMMARY = "com.gamso.wakely.action.SUMMARY"
        const val EXTRA_KIND = "kind"
        const val EXTRA_ID = "id"
        const val EXTRA_SCHEDULED_AT = "scheduled_at"
    }
}

/**
 * Boot, app update, time or time-zone change: reschedule everything, pending snoozes included. After a boot, it runs a
 * first time before the phone is unlocked, with the rings kept for that moment, then again once it is.
 */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!context.isUserUnlocked) {
            LockedBoot.schedule(context)
            return
        }
        CalendarWatchJob.schedule(context)
        launchAsync {
            context.appContainer.settleLockedRings()
            context.appContainer.rescheduleAlarms()
            context.appContainer.restoreSnoozes()
        }
    }
}
