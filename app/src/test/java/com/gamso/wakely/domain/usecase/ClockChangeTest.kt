package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.Alarm
import com.gamso.wakely.domain.model.CalendarCategory
import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.CalendarFilter
import com.gamso.wakely.domain.model.EventAlarm
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** In France the clocks jump from 02:00 to 03:00 in the night of 28 March 2027. */
class ClockChangeTest {

    private val paris = ZoneId.of("Europe/Paris")
    private val compute = ComputeNextRingUseCase { paris }
    private val sunday = LocalDate.of(2027, 3, 28)
    private val alarm = Alarm(id = 1, time = LocalTime.of(2, 30), days = DayOfWeek.entries.toSet())

    private fun next(alarm: Alarm, after: LocalDateTime) = compute(alarm, after, emptyMap())?.at

    @Test
    fun `an alarm at a skipped time rings one hour later on the clock`() {
        assertEquals(sunday.atTime(3, 30), next(alarm, sunday.atStartOfDay()))
    }

    @Test
    fun `it is still found when it fires, up to 30 minutes late`() {
        assertEquals(sunday.atTime(3, 30), next(alarm, sunday.atTime(3, 0)))
    }

    @Test
    fun `it does not ring twice, and the next day is back to normal`() {
        assertEquals(sunday.plusDays(1).atTime(2, 30), next(alarm, sunday.atTime(3, 30)))
    }

    @Test
    fun `other times are not moved`() {
        val morning = alarm.copy(time = LocalTime.of(7, 0))
        assertEquals(sunday.atTime(7, 0), next(morning, sunday.atStartOfDay()))
        // The clocks go back on 31 October: 02:30 exists twice, once is enough.
        val autumn = LocalDate.of(2027, 10, 31)
        assertEquals(autumn.atTime(2, 30), next(alarm, autumn.atStartOfDay()))
    }

    @Test
    fun `an event alarm counts real minutes across the change`() {
        val start = sunday.atTime(3, 30)
        val event = CalendarEvent("e", "Flight", "", start, start.plusHours(1), false)
        val rings = CalendarLogic.upcomingEventRings(
            EventAlarm(id = 2, minutesBefore = 60),
            sunday.atStartOfDay(),
            listOf(event),
            listOf(CalendarFilter("e", CalendarCategory.EVENTS)),
            zone = paris,
        )
        assertEquals(listOf(sunday.atTime(1, 30)), rings.map { it.at })
    }
}
