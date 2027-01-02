package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.model.SnoozedEvent
import com.gamso.wakely.domain.repository.TimeProvider
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A snoozed event alarm still names its event when it rings again. */
class SnoozedEventTest {

    private val now = LocalDateTime.of(2026, 11, 9, 8, 0)
    private val key = RingKey(RingKind.EVENT, 2)
    private val rules = FakeEventAlarms(EventAlarm(id = 2))
    private val store = FakePendingSnoozes()
    private val snoozes = Snoozes(store, FakeScheduler())

    private fun snoozeThenRing(event: SnoozedEvent?): RingInfo? = runBlocking {
        SnoozeAlarmUseCase(snoozes, TimeProvider { now })(key, 10, event)
        val ringAt = now.plusMinutes(10)
        HandleSnoozeFiredUseCase(
            GetRingInfoUseCase(FakeAlarms(emptyList()), rules),
            TimeProvider { ringAt },
            snoozes,
        )(key, ringAt)
    }

    @Test
    fun `the event and its time are shown again`() {
        val info = snoozeThenRing(SnoozedEvent("Dentist", LocalTime.of(9, 0)))
        assertEquals("Dentist", info?.label)
        assertEquals(LocalTime.of(9, 0), info?.eventTime)
        assertNull("nothing is kept once it rang", store.getEvent(key))
    }

    @Test
    fun `without an event, the label of the alarm is used`() {
        val info = snoozeThenRing(null)
        assertEquals("", info?.label)
        assertNull(info?.eventTime)
    }
}
