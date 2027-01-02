package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.model.SkippedOccurrence
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A calendar that cannot be read for a moment does not silence the event alarms. */
class CalendarFailureTest {

    private val ringAt = LocalDateTime.of(2026, 11, 9, 9, 0)
    private val eventAt = ringAt.plusHours(1)
    private val event = CalendarEvent("e", "Meeting", "", eventAt, eventAt.plusHours(1), false)
    private val rule = EventAlarm(id = 2, label = "Work", minutesBefore = 60)
    private val key = RingKey(RingKind.EVENT, 2)

    /** The ring is planned, then the calendars stop answering. */
    private suspend fun failing(): EventGraph = EventGraph(rule, listOf(event), ringAt.minusHours(1)).also {
        it.reschedule()
        assertEquals(ringAt, it.scheduler.rings[key])
        it.onRead = { error("provider down") }
    }

    @Test
    fun `the planned ring is kept`() = runBlocking {
        val g = failing()
        g.reschedule()
        assertEquals(ringAt, g.scheduler.rings[key])
    }

    @Test
    fun `a rule turned off is still cancelled`() = runBlocking {
        val g = failing()
        g.rules.save(rule.copy(enabled = false))
        g.reschedule()
        assertNull(g.scheduler.rings[key])
    }

    @Test
    fun `the planned ring sounds without its event`() = runBlocking {
        val g = failing()
        g.now = ringAt
        val info = g.handle(key)
        assertNotNull(info)
        assertEquals("Work", info?.label)
        assertNull(info?.eventTime)
    }

    @Test
    fun `a skipped ring stays silent`() = runBlocking {
        val g = failing()
        g.skips.add(SkippedOccurrence(key, ringAt))
        g.now = ringAt
        assertNull(g.handle(key))
    }

    @Test
    fun `a paused ring stays silent`() = runBlocking {
        val g = failing()
        g.settings.setPause(ringAt.toLocalDate())
        g.now = ringAt
        assertNull(g.handle(key))
    }

    @Test
    fun `without an event any more, the ring is cancelled as before`() = runBlocking {
        val g = EventGraph(rule, emptyList(), ringAt.minusHours(1))
        g.scheduler.schedule(key, ringAt)
        g.reschedule()
        assertNull(g.scheduler.rings[key])
    }
}
