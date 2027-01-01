package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.Alarm
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The alarm sounds before the next rings are planned. */
class RingFirstTest {

    private val ringAt = LocalDateTime.of(2026, 11, 9, 7, 0) // a Monday
    private val key = RingKey(RingKind.ALARM, 1)
    private val alarm = Alarm(id = 1, time = LocalTime.of(7, 0), label = "Work")

    @Test
    fun `the alarm sounds, then the next ring is planned`() = runBlocking {
        val g = Graph(alarm, ringAt)
        val rang = mutableListOf<RingInfo>()
        val info = g.handle(key) {
            assertNull("nothing is planned yet", g.scheduler.rings[key])
            rang += it
        }
        assertEquals(listOf(info), rang)
        assertEquals(ringAt.plusDays(1), g.scheduler.rings[key])
    }

    @Test
    fun `an alarm that must not ring does not sound, and the next one is planned`() = runBlocking {
        val g = Graph(alarm, ringAt.plusHours(1))
        val rang = mutableListOf<RingInfo>()
        assertNull(g.handle(key) { rang += it })
        assertTrue(rang.isEmpty())
        assertEquals(ringAt.plusDays(1), g.scheduler.rings[key])
    }
}
