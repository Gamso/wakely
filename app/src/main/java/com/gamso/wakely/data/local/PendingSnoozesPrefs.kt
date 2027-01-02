package com.gamso.wakely.data.local

import android.content.Context
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.model.SnoozedEvent
import com.gamso.wakely.domain.repository.PendingSnoozes
import java.time.LocalDateTime
import java.time.LocalTime

/** Keeps the time of each pending snooze under "KIND:id", and its event, if any, under "event|KIND:id". */
class PendingSnoozesPrefs(context: Context) : PendingSnoozes {

    private val prefs = context.getSharedPreferences("pending_snoozes", Context.MODE_PRIVATE)

    override fun save(key: RingKey, at: LocalDateTime, event: SnoozedEvent?) {
        prefs.edit()
            .putString(name(key), at.toString())
            .putString(eventName(key), event?.let { "${it.time}|${it.title}" })
            .apply()
    }

    override fun getEvent(key: RingKey): SnoozedEvent? = prefs.getString(eventName(key), null)?.let { saved ->
        runCatching { SnoozedEvent(saved.substringAfter('|'), LocalTime.parse(saved.substringBefore('|'))) }.getOrNull()
    }

    override fun getAll(): Map<RingKey, LocalDateTime> = prefs.all.mapNotNull { (name, value) ->
        runCatching {
            val (kind, id) = name.split(':')
            RingKey(RingKind.valueOf(kind), id.toLong()) to LocalDateTime.parse(value as String)
        }.getOrNull()
    }.toMap()

    override fun clear(key: RingKey) {
        prefs.edit().remove(name(key)).remove(eventName(key)).apply()
    }

    private fun name(key: RingKey) = "${key.kind.name}:${key.id}"

    private fun eventName(key: RingKey) = "event|${name(key)}"
}
