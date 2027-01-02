package com.gamso.wakely.data.local

import android.content.Context
import java.io.File
import java.util.UUID
import org.json.JSONArray

/**
 * Forgets the chosen calendars when the settings come from a backup of another installation. Android numbers calendars
 * phone by phone: on a new phone, the number of the leave calendar can be the one of the birthdays, and alarms would be
 * skipped by mistake. The alarms and the other settings are kept.
 *
 * The same identifier is written in the settings, which are backed up, and in a file that never is.
 */
internal object RestoredCalendars {
    private const val KEY_INSTALLATION = "installation_id"

    /** Must run before the repositories load the settings. */
    fun forgetIfRestored(context: Context) {
        val settings = context.getSharedPreferences(SettingsRepositoryImpl.PREFS, Context.MODE_PRIVATE)
        val marker = File(context.noBackupFilesDir, KEY_INSTALLATION)
        val saved = settings.getString(KEY_INSTALLATION, null)
        // A file that exists but cannot be read is no proof of a restore.
        val local = if (marker.exists()) runCatching { marker.readText() }.getOrDefault(saved) else null
        if (saved != null && saved == local) return

        val editor = settings.edit()
        if (isRestored(saved, local)) {
            editor.remove(SettingsRepositoryImpl.KEY_FILTERS)
            forgetEventAlarmCalendars(context)
        }
        val id = UUID.randomUUID().toString()
        // Without the file, the identifier is not kept either: the next start would take it for a restore.
        val written = runCatching { marker.writeText(id) }.isSuccess
        editor.putString(KEY_INSTALLATION, id.takeIf { written }).commit()
    }

    /** No [saved] identifier means a first start, or an update from a version that had none: nothing to forget. */
    fun isRestored(saved: String?, local: String?): Boolean = saved != null && saved != local

    /** The event alarms go back to the default: every calendar used for events, once the user has chosen some. */
    private fun forgetEventAlarmCalendars(context: Context) {
        val prefs = context.getSharedPreferences(EventAlarmRepositoryImpl.PREFS, Context.MODE_PRIVATE)
        runCatching {
            val rules = JSONArray(prefs.getString(EventAlarmRepositoryImpl.KEY_RULES, "[]"))
            for (i in 0 until rules.length()) rules.getJSONObject(i).put("sources", JSONArray())
            prefs.edit().putString(EventAlarmRepositoryImpl.KEY_RULES, rules.toString()).commit()
        }
    }
}
