package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Two events a few minutes apart each get their own ring. */
class CloseEventsTest {

    private val firstRing = LocalDateTime.of(2026, 11, 9, 8, 0)
    private val secondRing = firstRing.plusMinutes(5)
    private val key = RingKey(RingKind.EVENT, 2)

    private fun event(title: String, ring: LocalDateTime) =
        CalendarEvent("e", title, "", ring.plusHours(1), ring.plusHours(2), false)

    private fun graph(now: LocalDateTime) = EventGraph(
        EventAlarm(id = 2, minutesBefore = 60),
        listOf(event("First", firstRing), event("Second", secondRing)),
        now,
    )

    @Test
    fun `the first ring is for the first event, and the second one follows`() = runBlocking {
        val g = graph(firstRing.plusNanos(50_000_000))
        assertEquals("First", g.handle(key)?.label)
        assertEquals(secondRing, g.scheduler.rings[key])

        g.now = secondRing.plusNanos(50_000_000)
        assertEquals("Second", g.handle(key)?.label)
        assertNull(g.scheduler.rings[key])
    }

    @Test
    fun `an alarm delivered early rings for the event it was set for`() = runBlocking {
        val g = graph(firstRing.minusMinutes(1))
        assertEquals("First", g.handle(key)?.label)
        assertEquals(secondRing, g.scheduler.rings[key])
    }
}
