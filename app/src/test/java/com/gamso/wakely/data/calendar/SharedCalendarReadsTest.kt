package com.gamso.wakely.data.calendar

import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.DeviceCalendar
import com.gamso.wakely.domain.repository.CalendarRepository
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCalendarReadsTest {

    private val from = LocalDate.of(2026, 11, 9)
    private val to = from.plusDays(400)
    private val event =
        CalendarEvent("device:1", "Leave", "", from.atStartOfDay(), from.plusDays(1).atStartOfDay(), true)

    private class SlowCalendar(private val events: List<CalendarEvent>) : CalendarRepository {
        var reads = 0
        var answer = CompletableDeferred<Unit>()
        override fun hasPermission() = true
        override suspend fun getCalendars() = emptyList<DeviceCalendar>()
        override suspend fun getEvents(sourceKeys: Set<String>, from: LocalDate, to: LocalDate): List<CalendarEvent> {
            reads++
            answer.await()
            return events
        }
    }

    private val source = SlowCalendar(listOf(event))
    private val shared = SharedCalendarReads(source, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

    private fun CoroutineScope.read(key: String = "device:1") =
        async(start = CoroutineStart.UNDISPATCHED) { runCatching { shared.getEvents(setOf(key), from, to) } }

    @Test
    fun `the same events asked at the same time are read once`() = runBlocking {
        val list = read()
        val reschedule = read()
        source.answer.complete(Unit)
        assertEquals(listOf(event), list.await().getOrThrow())
        assertEquals(listOf(event), reschedule.await().getOrThrow())
        assertEquals(1, source.reads)
    }

    @Test
    fun `nothing is kept once the read is over`() = runBlocking {
        source.answer.complete(Unit)
        read().await()
        read().await()
        assertEquals(2, source.reads)
    }

    @Test
    fun `other calendars are another read`() = runBlocking {
        val reads = listOf(read("device:1"), read("device:2"))
        source.answer.complete(Unit)
        reads.forEach { it.await() }
        assertEquals(2, source.reads)
    }

    @Test
    fun `a caller that leaves does not stop the read for the others`() = runBlocking {
        val list = read()
        val reschedule = read()
        list.cancel()
        source.answer.complete(Unit)
        assertEquals(listOf(event), reschedule.await().getOrThrow())
    }

    @Test
    fun `a failure reaches every caller, and the next read starts again`() = runBlocking {
        val list = read()
        val reschedule = read()
        source.answer.completeExceptionally(IllegalStateException("provider down"))
        assertTrue(list.await().isFailure)
        assertTrue(reschedule.await().isFailure)

        source.answer = CompletableDeferred(Unit)
        assertEquals(listOf(event), read().await().getOrThrow())
    }
}
