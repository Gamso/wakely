package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.Alarm
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.repository.AlarmRepository
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A screen closed while an alarm is being saved does not leave it saved but not scheduled. */
class ClosedScreenTest {

    private val now = LocalDateTime.of(2026, 11, 8, 20, 0) // a Sunday
    private val alarm = Alarm(id = 1, time = LocalTime.of(7, 0))
    private val key = RingKey(RingKind.ALARM, 1)

    /** Runs [action] and closes its screen while the storage is still writing. */
    private fun closeWhileSaving(g: Graph, action: suspend (AlarmRepository) -> Unit) = runBlocking {
        val written = CompletableDeferred<Unit>()
        val slow = object : AlarmRepository by g.alarms {
            override suspend fun save(alarm: Alarm): Alarm {
                written.await()
                return g.alarms.save(alarm)
            }
        }
        val screen: CoroutineScope = this
        val job = screen.launch(start = CoroutineStart.UNDISPATCHED) { action(slow) }
        job.cancel()
        written.complete(Unit)
        job.join()
    }

    @Test
    fun `a saved alarm is scheduled`() {
        val g = Graph(alarm.copy(time = LocalTime.of(9, 0)), now)
        closeWhileSaving(g) { SaveAlarmUseCase(it, g.reschedule, g.skips, g.snoozes)(alarm) }
        assertEquals(LocalDateTime.of(2026, 11, 9, 7, 0), g.scheduler.rings[key])
    }

    @Test
    fun `an alarm turned on is scheduled, turned off it is cancelled`() {
        val g = Graph(alarm.copy(enabled = false), now)
        closeWhileSaving(g) { SetAlarmEnabledUseCase(it, g.reschedule, g.snoozes)(alarm, true) }
        assertEquals(LocalDateTime.of(2026, 11, 9, 7, 0), g.scheduler.rings[key])
        closeWhileSaving(g) { SetAlarmEnabledUseCase(it, g.reschedule, g.snoozes)(alarm, false) }
        assertNull(g.scheduler.rings[key])
    }
}
