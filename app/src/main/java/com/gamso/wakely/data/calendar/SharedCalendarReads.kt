package com.gamso.wakely.data.calendar

import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.repository.CalendarRepository
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Lets callers that ask for the same events at the same time share one read: coming back to the app both refreshes the
 * list and reschedules the alarms, which need the same year of events. Nothing is kept once the read is over, so a
 * later call always sees the calendars as they are. [scope] outlives the callers: one that leaves does not stop the
 * read for the others.
 */
class SharedCalendarReads(private val source: CalendarRepository, private val scope: CoroutineScope) :
    CalendarRepository by source {

    private data class Request(val sourceKeys: Set<String>, val from: LocalDate, val to: LocalDate)

    private val mutex = Mutex()
    private val running = mutableMapOf<Request, Deferred<List<CalendarEvent>>>()

    override suspend fun getEvents(sourceKeys: Set<String>, from: LocalDate, to: LocalDate): List<CalendarEvent> {
        val request = Request(sourceKeys, from, to)
        val read = mutex.withLock { running.getOrPut(request) { scope.async { read(request) } } }
        return read.await()
    }

    private suspend fun read(request: Request): List<CalendarEvent> = try {
        source.getEvents(request.sourceKeys, request.from, request.to)
    } finally {
        withContext(NonCancellable) { mutex.withLock { running.remove(request) } }
    }
}
