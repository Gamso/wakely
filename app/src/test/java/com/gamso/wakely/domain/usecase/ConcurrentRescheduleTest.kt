package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Two reschedules at the same time (a calendar change and an edit) end with the latest settings. */
class ConcurrentRescheduleTest {

    private val eventAt = LocalDateTime.of(2026, 11, 9, 10, 0)
    private val event = CalendarEvent("e", "Meeting", "", eventAt, eventAt.plusHours(1), false)
    private val rule = EventAlarm(id = 2, minutesBefore = 60)
    private val key = RingKey(RingKind.EVENT, 2)

    @Test
    fun `a slow reschedule does not put the old time back`() = runBlocking {
        val g = EventGraph(rule, listOf(event), eventAt.minusHours(5))
        val calendarAnswers = CompletableDeferred<Unit>()
        g.onRead = { calendarAnswers.await() }
        val slow = launch(start = CoroutineStart.UNDISPATCHED) { g.reschedule() }

        g.onRead = {}
        g.rules.save(rule.copy(minutesBefore = 30))
        val afterEdit = launch(start = CoroutineStart.UNDISPATCHED) { g.reschedule() }

        calendarAnswers.complete(Unit)
        joinAll(slow, afterEdit)
        assertEquals(eventAt.minusMinutes(30), g.scheduler.rings[key])
    }
}
