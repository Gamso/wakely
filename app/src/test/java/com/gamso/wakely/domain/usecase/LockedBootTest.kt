package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.Alarm
import com.gamso.wakely.domain.model.CalendarCategory
import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.CalendarFilter
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.repository.LockedBootPlan
import com.gamso.wakely.domain.repository.LockedRing
import com.gamso.wakely.domain.repository.TimeProvider
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone that restarts at night rings before anyone unlocks it. */
class LockedBootTest {

    private class FakePlan : LockedBootPlan {
        val next = mutableMapOf<RingKey, LockedRing>()
        val rang = mutableMapOf<RingKey, LockedRing>()
        override fun save(ring: LockedRing) {
            next[ring.info.key] = ring
        }

        override fun remove(key: RingKey) {
            next.remove(key)
        }

        override fun getAll() = next.values.toList()
        override fun markRang(ring: LockedRing) {
            next.remove(ring.info.key)
            rang[ring.info.key] = ring
        }

        override fun getRang() = rang.values.toList()
        override fun clearRang() = rang.clear()
    }

    private val ringAt = LocalDateTime.of(2026, 11, 9, 7, 0) // a Monday
    private val key = RingKey(RingKind.ALARM, 1)
    private val info = RingInfo(key, "Work", null, 10)
    private val plan = FakePlan()
    private val scheduler = FakeScheduler()
    private var now = ringAt.minusHours(3)
    private val rings = LockedRings(plan, scheduler, TimeProvider { now })

    @Test
    fun `the planned rings are scheduled again after a reboot`() {
        plan.save(LockedRing(ringAt, info))
        rings.schedule()
        assertEquals(ringAt, scheduler.rings[key])
    }

    @Test
    fun `a ring already past is not`() {
        plan.save(LockedRing(ringAt, info))
        now = ringAt.plusMinutes(2)
        rings.schedule()
        assertTrue(scheduler.rings.isEmpty())
    }

    @Test
    fun `a due ring sounds once`() {
        plan.save(LockedRing(ringAt, info))
        now = ringAt
        assertEquals(info, rings.fired(key))
        assertNull(rings.fired(key))
    }

    @Test
    fun `a ring that is not due does not sound`() {
        plan.save(LockedRing(ringAt, info))
        assertNull(rings.fired(key))
        now = ringAt.plusMinutes(31)
        assertNull(rings.fired(key))
    }

    @Test
    fun `a snoozed ring sounds again`() {
        plan.save(LockedRing(ringAt, info))
        now = ringAt
        rings.fired(key)
        rings.snooze(key, 10)
        assertEquals(ringAt.plusMinutes(10), scheduler.snoozes[key])
        assertEquals(info, rings.snoozeFired(key))
    }

    @Test
    fun `at the first unlock, a one-shot alarm that rang is turned off`() = runBlocking {
        val once = Alarm(id = 1, time = LocalTime.of(7, 0), days = emptySet())
        val repeating = Alarm(id = 2, time = LocalTime.of(7, 0))
        val waiting = Alarm(id = 3, time = LocalTime.of(9, 0), days = emptySet())
        val alarms = FakeAlarms(listOf(once, repeating, waiting))
        plan.markRang(LockedRing(ringAt, info))
        plan.markRang(LockedRing(ringAt, info.copy(key = RingKey(RingKind.ALARM, 2))))
        SettleLockedRingsUseCase(plan, alarms)()
        assertFalse(alarms.getAlarm(1)!!.enabled)
        assertTrue(alarms.getAlarm(2)!!.enabled)
        assertTrue(alarms.getAlarm(3)!!.enabled)
        assertTrue(plan.getRang().isEmpty())
    }

    @Test
    fun `rescheduling keeps the next ring of each alarm, without the calendar event`() = runBlocking {
        val eventAt = ringAt.plusHours(3)
        val calendar = FakeCalendar(listOf(CalendarEvent("e", "Doctor", "", eventAt, eventAt.plusHours(1), false)))
        val settings = FakeSettings(listOf(CalendarFilter("e", CalendarCategory.EVENTS)))
        RescheduleAlarmsUseCase(
            FakeAlarms(listOf(Alarm(id = 1, time = LocalTime.of(7, 0), label = "Work"))),
            FakeEventAlarms(EventAlarm(id = 2, minutesBefore = 60)),
            settings,
            GetDaysOffUseCase(calendar, NoPublicHolidays, DayOffSources(settings, NoRegion, NoPublicHolidays)),
            GetRuleEventsUseCase(calendar, settings),
            ComputeNextRingUseCase(),
            scheduler,
            TimeProvider { now },
            FakeSkips(),
            plan,
        )()
        assertEquals(ringAt, plan.next[key]?.at)
        assertEquals("Work", plan.next[key]?.info?.label)
        val event = plan.next[RingKey(RingKind.EVENT, 2)]
        assertEquals(eventAt.minusHours(1), event?.at)
        assertEquals("", event?.info?.label)
        assertNull(event?.info?.eventTime)
    }
}
