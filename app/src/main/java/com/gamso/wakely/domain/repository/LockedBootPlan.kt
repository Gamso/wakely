package com.gamso.wakely.domain.repository

import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import java.time.LocalDateTime

/** A ring with everything needed to sound it, so that no alarm, setting or calendar has to be read. */
data class LockedRing(val at: LocalDateTime, val info: RingInfo)

/**
 * The next ring of each alarm, kept where it can be read before the first unlock after a reboot: until then, the system
 * keeps the alarms and the settings encrypted. It holds no calendar event, as this storage is less protected.
 */
interface LockedBootPlan {
    fun save(ring: LockedRing)
    fun remove(key: RingKey)
    fun getAll(): List<LockedRing>

    /** The ring sounded before the first unlock: it leaves the plan, and is remembered until [clearRang]. */
    fun markRang(ring: LockedRing)
    fun getRang(): List<LockedRing>
    fun clearRang()
}

/** Keeps nothing: the alarms then wait for the first unlock. */
object NoLockedBootPlan : LockedBootPlan {
    override fun save(ring: LockedRing) = Unit
    override fun remove(key: RingKey) = Unit
    override fun getAll() = emptyList<LockedRing>()
    override fun markRang(ring: LockedRing) = Unit
    override fun getRang() = emptyList<LockedRing>()
    override fun clearRang() = Unit
}
