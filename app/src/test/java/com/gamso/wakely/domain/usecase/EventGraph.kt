package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.CalendarCategory
import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.CalendarFilter
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.repository.CalendarRepository
import com.gamso.wakely.domain.repository.TimeProvider
import java.time.LocalDate
import java.time.LocalDateTime

/** The use cases around one event rule, with a calendar ("e") whose reads can fail or last. */
internal class EventGraph(rule: EventAlarm, events: List<CalendarEvent>, var now: LocalDateTime) {
    /** Called by each read of the calendar: it can throw or suspend. */
    var onRead: suspend () -> Unit = {}

    private val calendar = object : CalendarRepository by FakeCalendar(events) {
        override suspend fun getEvents(sourceKeys: Set<String>, from: LocalDate, to: LocalDate): List<CalendarEvent> {
            onRead()
            return events
        }
    }
    private val time = TimeProvider { this.now }
    private val compute = ComputeNextRingUseCase()
    val settings = FakeSettings(listOf(CalendarFilter("e", CalendarCategory.EVENTS)))
    val rules = FakeEventAlarms(rule)
    val scheduler = FakeScheduler()
    val skips = FakeSkips()
    private val getDaysOff =
        GetDaysOffUseCase(calendar, NoPublicHolidays, DayOffSources(settings, NoRegion, NoPublicHolidays))
    private val getRuleEvents = GetRuleEventsUseCase(calendar, settings)
    val reschedule = RescheduleAlarmsUseCase(
        FakeAlarms(emptyList()),
        rules,
        settings,
        getDaysOff,
        getRuleEvents,
        compute,
        scheduler,
        time,
        skips,
    )
    val handle = HandleRingFiredUseCase(
        FakeAlarms(emptyList()),
        rules,
        getDaysOff,
        getRuleEvents,
        compute,
        reschedule,
        time,
        FakeSensor(),
        FakeStore(),
        skips,
        settings,
        FakeAwakeSkipNotifier(),
    )
}
