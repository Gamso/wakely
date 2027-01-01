package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.repository.AlarmRepository
import com.gamso.wakely.domain.repository.AlarmScheduler
import com.gamso.wakely.domain.repository.LockedBootPlan
import com.gamso.wakely.domain.repository.TimeProvider
import java.time.Duration

/**
 * Rings between a reboot and the first unlock, from the [plan] alone: days off, pauses and skipped rings were already
 * taken into account when it was written.
 */
class LockedRings(
    private val plan: LockedBootPlan,
    private val scheduler: AlarmScheduler,
    private val time: TimeProvider,
) {
    /** The system forgot every alarm (reboot), or the clock changed. A ring already past waits for the next one. */
    fun schedule() {
        val now = time.now()
        plan.getAll().filter { it.at.isAfter(now) }.forEach { scheduler.schedule(it.info.key, it.at) }
    }

    /** @return what to ring, or null when the plan has nothing due for [key]. */
    fun fired(key: RingKey): RingInfo? {
        val now = time.now()
        val ring = plan.getAll().firstOrNull { it.info.key == key } ?: return null
        val due = !ring.at.isAfter(now.plus(EARLY)) && Duration.between(ring.at, now) <= MAX_DELAY
        if (!due) return null
        plan.markRang(ring)
        return ring.info
    }

    fun snooze(key: RingKey, minutes: Int) {
        if (minutes > 0) scheduler.scheduleSnooze(key, time.now().plusMinutes(minutes.toLong()))
    }

    fun snoozeFired(key: RingKey): RingInfo? = plan.getRang().lastOrNull { it.info.key == key }?.info

    private companion object {
        /** The same limits as the rings of an unlocked phone. */
        val EARLY: Duration = Duration.ofMinutes(5)
        val MAX_DELAY: Duration = Duration.ofMinutes(30)
    }
}

/**
 * At the first unlock, turns off the one-shot alarms that already rang: the settings could not be written before.
 * Must run before the alarms are rescheduled, or they would ring again the next day.
 */
class SettleLockedRingsUseCase(private val plan: LockedBootPlan, private val alarmRepository: AlarmRepository) {
    suspend operator fun invoke() {
        plan.getRang().filter { it.info.key.kind == RingKind.ALARM }.forEach { ring ->
            val alarm = alarmRepository.getAlarm(ring.info.key.id)
            if (alarm != null && alarm.enabled && !alarm.isRepeating) alarmRepository.save(alarm.copy(enabled = false))
        }
        plan.clearRang()
    }
}
