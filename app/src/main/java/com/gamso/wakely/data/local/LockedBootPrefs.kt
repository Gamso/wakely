package com.gamso.wakely.data.local

import android.content.Context
import com.gamso.wakely.domain.model.RingInfo
import com.gamso.wakely.domain.model.RingKey
import com.gamso.wakely.domain.model.RingKind
import com.gamso.wakely.domain.repository.LockedBootPlan
import com.gamso.wakely.domain.repository.LockedRing
import java.time.LocalDateTime
import org.json.JSONObject

/** [LockedBootPlan] in the device-protected storage, as one JSON object per ring: "next:KIND:id" and "rang:KIND:id". */
class LockedBootPrefs(context: Context) : LockedBootPlan {

    private val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun save(ring: LockedRing) {
        prefs.edit().putString(NEXT + name(ring.info.key), ring.toJson()).apply()
    }

    override fun remove(key: RingKey) {
        prefs.edit().remove(NEXT + name(key)).apply()
    }

    override fun getAll(): List<LockedRing> = read(NEXT)

    override fun markRang(ring: LockedRing) {
        val name = name(ring.info.key)
        prefs.edit().remove(NEXT + name).putString(RANG + name, ring.toJson()).apply()
    }

    override fun getRang(): List<LockedRing> = read(RANG)

    override fun clearRang() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(RANG) }.forEach(editor::remove)
        editor.apply()
    }

    private fun read(prefix: String): List<LockedRing> = prefs.all.mapNotNull { (name, value) ->
        if (name.startsWith(prefix)) (value as? String)?.let(::parse) else null
    }

    private fun name(key: RingKey) = "${key.kind.name}:${key.id}"

    private fun LockedRing.toJson(): String = JSONObject()
        .put("at", at.toString())
        .put("kind", info.key.kind.name)
        .put("id", info.key.id)
        .put("label", info.label)
        .put("sound", info.sound?.toJson())
        .put("snooze", info.snoozeMinutes)
        .put("ramp", info.volumeRampSeconds)
        .put("vibrate", info.vibrate)
        .toString()

    private fun parse(json: String): LockedRing? = runCatching {
        val ring = JSONObject(json)
        LockedRing(
            LocalDateTime.parse(ring.getString("at")),
            RingInfo(
                key = RingKey(RingKind.valueOf(ring.getString("kind")), ring.getLong("id")),
                label = ring.optString("label"),
                sound = ring.optJSONObject("sound")?.toAlarmSound(),
                snoozeMinutes = ring.optInt("snooze"),
                volumeRampSeconds = ring.optInt("ramp"),
                vibrate = ring.optBoolean("vibrate", true),
            ),
        )
    }.getOrNull()

    private companion object {
        const val PREFS = "locked_boot"
        const val NEXT = "next:"
        const val RANG = "rang:"
    }
}
