package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.Alarm
import com.gamso.wakely.domain.model.CalendarFilter
import com.gamso.wakely.domain.model.DayOff
import com.gamso.wakely.domain.model.DayOffMode
import com.gamso.wakely.domain.model.DayPlan
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.EventRing
import com.gamso.wakely.domain.model.PlannedRing
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.model.SkippedRing
import com.gamso.wakely.domain.model.SnoozedEvent
import com.gamso.wakely.domain.model.SummarySettings
import com.gamso.wakely.domain.repository.AlarmRepository
import com.gamso.wakely.domain.repository.AlarmScheduler
import com.gamso.wakely.domain.repository.AwakeSkipNotifier
import com.gamso.wakely.domain.repository.EventAlarmRepository
import com.gamso.wakely.domain.repository.LockedBootPlan
import com.gamso.wakely.domain.repository.LockedRing
import com.gamso.wakely.domain.repository.NoLockedBootPlan
import com.gamso.wakely.domain.repository.SettingsRepository
import com.gamso.wakely.domain.repository.SkippedOccurrences
import com.gamso.wakely.domain.repository.StepBaselineStore
import com.gamso.wakely.domain.repository.StepSensor
import com.gamso.wakely.domain.repository.TimeProvider
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** (Re)schedules every enabled alarm, event rule and the evening summary with the system. */
class RescheduleAlarmsUseCase(
    private val alarmRepository: AlarmRepository,
    private val eventAlarmRepository: EventAlarmRepository,
    private val settingsRepository: SettingsRepository,
    private val getDaysOff: GetDaysOffUseCase,
    private val getRuleEvents: GetRuleEventsUseCase,
    private val computeNextRing: ComputeNextRingUseCase,
    private val scheduler: AlarmScheduler,
    private val time: TimeProvider,
    private val skips: SkippedOccurrences,
    private val lockedBoot: LockedBootPlan = NoLockedBootPlan,
) {
    private val mutex = Mutex()

    /**
     * One at a time: a slower run started before a change would otherwise finish last, and put the old times back.
     *
     * @param fired ring that just fired: it is rescheduled after [firedAt]
     * so the same occurrence does not ring twice.
     */
    suspend operator fun invoke(fired: RingKey? = null, firedAt: LocalDateTime? = null) =
        mutex.withLock { rescheduleAll(fired, firedAt) }

    private suspend fun rescheduleAll(fired: RingKey?, firedAt: LocalDateTime?) {
        val now = time.now()
        val pause = settingsRepository.getPause()
        fun afterFor(key: RingKey) =
            Pause.clamp(if (key == fired && firedAt != null && firedAt > now) firedAt else now, pause)

        skips.prune(now.minusDays(1))
        val skipped = skips.get()
        val daysOff = getDaysOff(now.toLocalDate())
        alarmRepository.getAlarms().forEach { alarm ->
            val key = RingKey(RingKind.ALARM, alarm.id)
            val next = if (alarm.enabled) {
                computeNextRing(alarm, afterFor(key), daysOff, skipped = skipped.timesOf(key))
            } else {
                null
            }
            if (next != null) scheduler.schedule(key, next.at) else scheduler.cancel(key)
            if (next != null) lockedBoot.save(LockedRing(next.at, alarm.ringInfo(key)))
            val ringAt = next?.at?.takeIf { AwakeCheck.appliesTo(alarm, it.toLocalDate(), daysOff) }
            // In the middle of the window, the checks go on from the next one of the grid.
            val checkAt = ringAt?.let { AwakeCheck.nextCheck(it, now) }
            if (ringAt != null && checkAt != null) {
                scheduler.schedulePreCheck(key, checkAt, ringAt)
            } else {
                scheduler.cancelPreCheck(key)
            }
        }

        val rules = eventAlarmRepository.getEventAlarms()
        val ruleEvents = getRuleEvents(now.toLocalDate(), extraSourceKeys = rules.flatMap { it.sourceKeys }.toSet())
        rules.forEach { rule ->
            val key = RingKey(RingKind.EVENT, rule.id)
            // Calendars that could not be read say nothing: the ring already planned is kept, not cancelled.
            if (rule.enabled && ruleEvents.failed) return@forEach
            val next = if (rule.enabled) {
                CalendarLogic.nextEventRing(
                    rule,
                    afterFor(key),
                    ruleEvents.events,
                    ruleEvents.eventFilters,
                    skipped.timesOf(key),
                )
            } else {
                null
            }
            if (next != null) scheduler.schedule(key, next.at) else scheduler.cancel(key)
            if (next != null) lockedBoot.save(LockedRing(next.at, rule.ringInfo(key)))
        }

        val summary = settingsRepository.getSummarySettings()
        scheduler.scheduleSummary(
            if (summary.enabled) {
                val today = now.toLocalDate().atTime(summary.time)
                if (today.isAfter(now)) today else today.plusDays(1)
            } else {
                null
            },
        )
    }

    private fun Alarm.ringInfo(key: RingKey) =
        RingInfo(key, label, sound, snoozeMinutes, volumeRampSeconds = volumeRampSeconds, vibrate = vibrate)

    /** Without the title and the time of the event: see [LockedBootPlan]. */
    private fun EventAlarm.ringInfo(key: RingKey) =
        RingInfo(key, label, sound, snoozeMinutes, volumeRampSeconds = volumeRampSeconds, vibrate = vibrate)
}

class SaveAlarmUseCase(
    private val alarmRepository: AlarmRepository,
    private val reschedule: RescheduleAlarmsUseCase,
    private val skips: SkippedOccurrences,
    private val snoozes: Snoozes,
) {
    /**
     * Editing an alarm forgets its skipped ring and its snooze: the user decided on the old settings. Like the other
     * changes to alarms, it goes on to the end when the screen closes: an alarm saved but not scheduled never rings.
     */
    suspend operator fun invoke(alarm: Alarm): Alarm = withContext(NonCancellable) {
        alarmRepository.save(alarm).also {
            skips.clear(RingKey(RingKind.ALARM, it.id))
            snoozes.cancel(RingKey(RingKind.ALARM, it.id))
            reschedule()
        }
    }
}

class SetAlarmEnabledUseCase(
    private val alarmRepository: AlarmRepository,
    private val reschedule: RescheduleAlarmsUseCase,
    private val snoozes: Snoozes,
) {
    /** Turning an alarm off also cancels its snooze. */
    suspend operator fun invoke(alarm: Alarm, enabled: Boolean) = withContext(NonCancellable) {
        alarmRepository.save(alarm.copy(enabled = enabled))
        if (!enabled) snoozes.cancel(RingKey(RingKind.ALARM, alarm.id))
        reschedule()
    }
}

class DeleteAlarmUseCase(
    private val alarmRepository: AlarmRepository,
    private val scheduler: AlarmScheduler,
    private val skips: SkippedOccurrences,
    private val snoozes: Snoozes,
) {
    suspend operator fun invoke(id: Long) = withContext(NonCancellable) {
        scheduler.cancel(RingKey(RingKind.ALARM, id))
        snoozes.cancel(RingKey(RingKind.ALARM, id))
        skips.clear(RingKey(RingKind.ALARM, id))
        alarmRepository.delete(id)
    }
}

class SaveEventAlarmUseCase(
    private val repository: EventAlarmRepository,
    private val reschedule: RescheduleAlarmsUseCase,
    private val skips: SkippedOccurrences,
    private val snoozes: Snoozes,
) {
    suspend operator fun invoke(alarm: EventAlarm): EventAlarm = withContext(NonCancellable) {
        repository.save(alarm).also {
            skips.clear(RingKey(RingKind.EVENT, it.id))
            snoozes.cancel(RingKey(RingKind.EVENT, it.id))
            reschedule()
        }
    }
}

class SetEventAlarmEnabledUseCase(
    private val repository: EventAlarmRepository,
    private val reschedule: RescheduleAlarmsUseCase,
    private val snoozes: Snoozes,
) {
    suspend operator fun invoke(alarm: EventAlarm, enabled: Boolean) = withContext(NonCancellable) {
        repository.save(alarm.copy(enabled = enabled))
        if (!enabled) snoozes.cancel(RingKey(RingKind.EVENT, alarm.id))
        reschedule()
    }
}

class DeleteEventAlarmUseCase(
    private val repository: EventAlarmRepository,
    private val scheduler: AlarmScheduler,
    private val skips: SkippedOccurrences,
    private val snoozes: Snoozes,
) {
    suspend operator fun invoke(id: Long) = withContext(NonCancellable) {
        scheduler.cancel(RingKey(RingKind.EVENT, id))
        snoozes.cancel(RingKey(RingKind.EVENT, id))
        skips.clear(RingKey(RingKind.EVENT, id))
        repository.delete(id)
    }
}

class UpdateCalendarFiltersUseCase(
    private val settingsRepository: SettingsRepository,
    private val reschedule: RescheduleAlarmsUseCase,
) {
    suspend operator fun invoke(filters: List<CalendarFilter>) {
        settingsRepository.setCalendarFilters(filters)
        reschedule()
    }
}

class UpdateSummarySettingsUseCase(
    private val settingsRepository: SettingsRepository,
    private val reschedule: RescheduleAlarmsUseCase,
) {
    suspend operator fun invoke(settings: SummarySettings) {
        settingsRepository.setSummarySettings(settings)
        reschedule()
    }
}

class SnoozeAlarmUseCase(private val snoozes: Snoozes, private val time: TimeProvider) {
    /** Does nothing when [minutes] is 0 (snooze disabled). [event]: what an event alarm rang for. */
    operator fun invoke(key: RingKey, minutes: Int, event: SnoozedEvent? = null) {
        if (minutes <= 0) return
        snoozes.schedule(key, time.now().plusMinutes(minutes.toLong()), event)
    }
}

/** Builds the ringing info for an alarm or an event rule. */
class GetRingInfoUseCase(
    private val alarmRepository: AlarmRepository,
    private val eventAlarmRepository: EventAlarmRepository,
) {
    /** [event]: the event an event rule rings for, when it is known. */
    suspend operator fun invoke(key: RingKey, event: SnoozedEvent? = null): RingInfo? = when (key.kind) {
        RingKind.ALARM -> alarmRepository.getAlarm(key.id)?.let {
            RingInfo(
                key,
                it.label,
                it.sound,
                it.snoozeMinutes,
                volumeRampSeconds = it.volumeRampSeconds,
                vibrate = it.vibrate,
            )
        }

        RingKind.EVENT -> eventAlarmRepository.getEventAlarm(key.id)?.let {
            RingInfo(
                key,
                event?.title ?: it.label,
                it.sound,
                it.snoozeMinutes,
                eventTime = event?.time,
                volumeRampSeconds = it.volumeRampSeconds,
                vibrate = it.vibrate,
            )
        }
    }
}

/**
 * Called when a snooze fires. A snooze that is far too late (device off, clock change)
 * is dropped instead of ringing hours or days later.
 */
class HandleSnoozeFiredUseCase(
    private val getRingInfo: GetRingInfoUseCase,
    private val time: TimeProvider,
    private val snoozes: Snoozes,
) {
    suspend operator fun invoke(key: RingKey, scheduledAt: LocalDateTime?): RingInfo? {
        val event = snoozes.event(key)
        snoozes.fired(key)
        if (scheduledAt != null && Duration.between(scheduledAt, time.now()) > MAX_DELAY) return null
        return getRingInfo(key, event)
    }

    companion object {
        val MAX_DELAY: Duration = Duration.ofMinutes(30)
    }
}

/**
 * Called when a system alarm fires. Re-checks the calendar (it may have
 * changed since scheduling) and decides whether to ring.
 */
class HandleRingFiredUseCase(
    private val alarmRepository: AlarmRepository,
    private val eventAlarmRepository: EventAlarmRepository,
    private val getDaysOff: GetDaysOffUseCase,
    private val getRuleEvents: GetRuleEventsUseCase,
    private val computeNextRing: ComputeNextRingUseCase,
    private val reschedule: RescheduleAlarmsUseCase,
    private val time: TimeProvider,
    private val stepSensor: StepSensor,
    private val stepBaselines: StepBaselineStore,
    private val skips: SkippedOccurrences,
    private val settingsRepository: SettingsRepository,
    private val awakeSkipNotifier: AwakeSkipNotifier,
) {
    /**
     * @param onRing makes the alarm sound. It is called before the next rings are planned: that reads the calendars,
     * and must neither delay nor prevent the ring.
     * @return what rings, or null.
     */
    suspend operator fun invoke(key: RingKey, onRing: suspend (RingInfo) -> Unit = {}): RingInfo? {
        val now = time.now()
        // During a pause, the next ring is after it: a ring scheduled earlier does not sound.
        val windowStart = Pause.clamp(now.minus(LATE_TOLERANCE), settingsRepository.getPause())
        // A ring the user skipped is passed over, even if the system still fires it.
        val skipped = skips.get().timesOf(key)
        var expectedAt: LocalDateTime? = null
        val info: RingInfo? = when (key.kind) {
            RingKind.ALARM -> {
                val alarm = alarmRepository.getAlarm(key.id)?.takeIf { it.enabled }
                val daysOff = getDaysOff(now.toLocalDate().minusDays(1))
                val expected = alarm?.let { computeNextRing(it, windowStart, daysOff, skipped = skipped) }
                if (alarm != null && expected != null && isDue(now, expected.at)) {
                    expectedAt = expected.at
                    if (!alarm.isRepeating) alarmRepository.save(alarm.copy(enabled = false))
                    val stepsIfUp = stepsIfUp(alarm, key, expected.at, daysOff)
                    if (stepsIfUp != null) {
                        awakeSkipNotifier.notifySkipped(alarm.label, expected.at, stepsIfUp)
                        null
                    } else {
                        RingInfo(
                            key,
                            alarm.label,
                            alarm.sound,
                            alarm.snoozeMinutes,
                            volumeRampSeconds = alarm.volumeRampSeconds,
                            vibrate = alarm.vibrate,
                        )
                    }
                } else {
                    null
                }
            }

            RingKind.EVENT -> {
                val rule = eventAlarmRepository.getEventAlarm(key.id)?.takeIf { it.enabled }
                var unreadable = false
                // Of the rings in the window, the latest: an earlier one already rang when it was due.
                val expected = rule?.let {
                    val data = getRuleEvents(now.toLocalDate().minusDays(1), extraSourceKeys = it.sourceKeys)
                    unreadable = data.failed
                    CalendarLogic.upcomingEventRings(it, windowStart, data.events, data.eventFilters, skipped)
                        .let { rings -> dueRing(rings, now) }
                }
                if (rule != null && expected != null) {
                    expectedAt = expected.at
                    val title = rule.label.ifBlank { expected.event.title }
                    RingInfo(
                        key,
                        title,
                        rule.sound,
                        rule.snoozeMinutes,
                        eventTime = expected.event.start.toLocalTime(),
                        volumeRampSeconds = rule.volumeRampSeconds,
                        vibrate = rule.vibrate,
                    )
                } else if (rule != null && unreadable && canRingBlind(now, windowStart, skipped)) {
                    RingInfo(
                        key,
                        rule.label,
                        rule.sound,
                        rule.snoozeMinutes,
                        volumeRampSeconds = rule.volumeRampSeconds,
                        vibrate = rule.vibrate,
                    )
                } else {
                    null
                }
            }
        }
        if (info != null) onRing(info)
        reschedule(key, expectedAt)
        return info
    }

    /**
     * The steps taken since the step check when the option covers this ring and the user walked enough,
     * or null when the alarm must ring.
     */
    private suspend fun stepsIfUp(
        alarm: Alarm,
        key: RingKey,
        ringAt: LocalDateTime,
        daysOff: Map<LocalDate, DayOff>,
    ): Long? {
        val baseline = stepBaselines.get(key)
        stepBaselines.clear(key)
        if (!AwakeCheck.appliesTo(alarm, ringAt.toLocalDate(), daysOff)) return null
        val current = if (baseline != null && stepSensor.hasPermission()) {
            runCatching { stepSensor.readSteps() }.getOrNull()
        } else {
            null
        }
        val minSteps = settingsRepository.getAwakeSensitivity().minSteps
        return AwakeCheck.stepsSince(baseline, current, ringAt)?.takeIf { it >= minSteps }
    }

    /**
     * Whether an event ring sounds although the calendars cannot be read to check it: it was planned from them, and an
     * alarm that rings is better than a missed one. A pause or a skip still silences it.
     */
    private fun canRingBlind(now: LocalDateTime, windowStart: LocalDateTime, skipped: Set<LocalDateTime>) =
        !windowStart.isAfter(now) && skipped.none { isDue(now, it) }

    /** A ring is due a little early, or late up to [LATE_TOLERANCE]. */
    private fun isDue(now: LocalDateTime, at: LocalDateTime) =
        !at.isAfter(now.plus(TOLERANCE)) && !at.isBefore(now.minus(LATE_TOLERANCE))

    /**
     * The ring the system fired: the latest one reached. One that is only a few minutes ahead counts when no other is
     * due (an alarm delivered early), otherwise it has an alarm of its own.
     */
    private fun dueRing(rings: List<EventRing>, now: LocalDateTime): EventRing? {
        val due = rings.filter { isDue(now, it.at) }
        return due.lastOrNull { !it.at.isAfter(now) } ?: due.firstOrNull()
    }

    companion object {
        private val TOLERANCE: Duration = Duration.ofMinutes(5)

        /**
         * Without the exact alarm permission (Android 12), the system may deliver an alarm late: it still rings, unless
         * it is so late that the user no longer needs it (the same limit as a snooze).
         */
        private val LATE_TOLERANCE: Duration = Duration.ofMinutes(30)
    }
}

/** Lists what will ring on a given day (used by the evening summary). */
class GetDayPlanUseCase(
    private val alarmRepository: AlarmRepository,
    private val eventAlarmRepository: EventAlarmRepository,
    private val getDaysOff: GetDaysOffUseCase,
    private val getRuleEvents: GetRuleEventsUseCase,
    private val computeNextRing: ComputeNextRingUseCase,
    private val time: TimeProvider,
    private val skips: SkippedOccurrences,
    private val settingsRepository: SettingsRepository,
) {
    suspend operator fun invoke(date: LocalDate): DayPlan {
        val now = time.now()
        val dayStart = date.atStartOfDay().minusNanos(1)
        val pause = settingsRepository.getPause()
        val daysOff = getDaysOff(now.toLocalDate())
        val skippedByUser = skips.get()
        val rings = mutableListOf<PlannedRing>()
        val skipped = mutableListOf<SkippedRing>()

        alarmRepository.getAlarms().filter { it.enabled }.forEach { alarm ->
            val after = Pause.clamp(if (alarm.isRepeating) maxOf(dayStart, now) else now, pause)
            val key = RingKey(RingKind.ALARM, alarm.id)
            val next = computeNextRing(alarm, after, daysOff, skipped = skippedByUser.timesOf(key))
            if (next != null && next.at.toLocalDate() == date) {
                rings += PlannedRing(next.at, alarm.label, dayOffReason = next.dayOffReason, key = key)
            } else {
                val off = daysOff[date]?.takeIf { it.covers(alarm.time) }
                val normallyRings = !alarm.isRepeating || date.dayOfWeek in alarm.days
                if (off != null && normallyRings && alarm.dayOffMode == DayOffMode.SKIP) {
                    skipped += SkippedRing(alarm.label, alarm.time, off.reason)
                }
            }
        }

        val rules = eventAlarmRepository.getEventAlarms().filter { it.enabled }
        if (rules.isNotEmpty()) {
            val data = getRuleEvents(now.toLocalDate(), extraSourceKeys = rules.flatMap { it.sourceKeys }.toSet())
            rules.forEach { rule ->
                val key = RingKey(RingKind.EVENT, rule.id)
                CalendarLogic.upcomingEventRings(
                    rule,
                    Pause.clamp(maxOf(dayStart, now), pause),
                    data.events,
                    data.eventFilters,
                    skippedByUser.timesOf(key),
                )
                    .filter { it.at.toLocalDate() == date }
                    .forEach { ring -> rings += PlannedRing(ring.at, rule.label, event = ring.event, key = key) }
            }
        }
        return DayPlan(date, rings.sortedBy { it.at }, skipped, pausedUntil = pause?.takeIf { date <= it })
    }
}
