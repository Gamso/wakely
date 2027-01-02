package com.gamso.wakely

import android.app.Application
import android.content.Context
import com.gamso.wakely.di.AppContainer
import com.gamso.wakely.framework.CalendarWatchJob
import com.gamso.wakely.framework.Notifications
import com.gamso.wakely.framework.RingingStateHolder
import com.gamso.wakely.framework.isUserUnlocked
import kotlinx.coroutines.launch

class WakelyApp : Application() {
    /** Outside the container: an alarm can ring before the first unlock. */
    val ringingState = RingingStateHolder()

    /** Reads the alarms and the settings: it must not be used before the first unlock after a reboot. */
    val container: AppContainer by lazy {
        AppContainer(this).also { it.applicationScope.launch { it.migrateEventCalendars() } }
    }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        // Started to ring before the first unlock: the rest is done when the system tells the phone is unlocked.
        if (!isUserUnlocked) return
        CalendarWatchJob.schedule(this)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as WakelyApp).container

val Context.ringingState: RingingStateHolder
    get() = (applicationContext as WakelyApp).ringingState
