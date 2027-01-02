package com.gamso.wakely.domain.usecase

import com.gamso.wakely.domain.model.Alarm
import com.gamso.wakely.domain.model.DayOff
import com.gamso.wakely.domain.model.DayOffMode
import com.gamso.wakely.domain.model.NextRing
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * This time as the clocks of [zone] show it. A time skipped when they go forward (02:30 in the night of March) moves on
 * by the same hour (03:30): that is when the system fires an alarm set for it.
 */
fun LocalDateTime.existingIn(zone: ZoneId): LocalDateTime = atZone(zone).toLocalDateTime()

/** Pure logic: computes an alarm's next ring, taking days off into account. */
class ComputeNextRingUseCase(private val zone: () -> ZoneId = { ZoneId.systemDefault() }) {

    operator fun invoke(
        alarm: Alarm,
        after: LocalDateTime,
        daysOff: Map<LocalDate, DayOff>,
        horizonDays: Int = HORIZON_DAYS,
        /** Ring times the user skipped: they are passed over. */
        skipped: Set<LocalDateTime> = emptySet(),
    ): NextRing? {
        val skippedDaysOff = mutableListOf<DayOff>()
        var date = after.toLocalDate()
        repeat(horizonDays) {
            if (!alarm.isRepeating || date.dayOfWeek in alarm.days) {
                // A partial day off only replaces the ring when it is already running at the alarm's normal time.
                val off = if (alarm.dayOffMode == DayOffMode.IGNORE) {
                    null
                } else {
                    daysOff[date]?.takeIf { it.covers(alarm.time) }
                }
                when {
                    off == null -> {
                        val at = date.atTime(alarm.time).existingIn(zone())
                        if (at.isAfter(after) && at !in skipped) return NextRing(alarm.id, at, null, skippedDaysOff)
                    }

                    alarm.dayOffMode == DayOffMode.SKIP -> {
                        if (date.atTime(alarm.time).isAfter(after)) skippedDaysOff += off
                    }

                    else -> {
                        val at = date.atTime(alarm.dayOffTime).existingIn(zone())
                        if (at.isAfter(after) && at !in skipped) {
                            return NextRing(alarm.id, at, off.reason, skippedDaysOff)
                        }
                    }
                }
            }
            date = date.plusDays(1)
        }
        return null
    }

    companion object {
        const val HORIZON_DAYS = 400
    }
}
