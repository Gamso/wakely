package com.gamso.wakely.framework

import android.content.Context
import android.os.PowerManager

/**
 * Keeps the phone awake between the receiver that gets the alarm and the service that plays it: the system only does so
 * while the receiver runs, and the phone could fall asleep again before the service starts.
 */
internal object RingWakeLock {
    private const val TAG = "wakely:ring"

    /** A safety net: the service releases the lock as soon as the sound plays. */
    private const val TIMEOUT_MS = 60_000L

    private var lock: PowerManager.WakeLock? = null

    @Synchronized
    fun acquire(context: Context) {
        val current = lock ?: context.applicationContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG)
            .apply { setReferenceCounted(false) }
            .also { lock = it }
        current.acquire(TIMEOUT_MS)
    }

    @Synchronized
    fun release() {
        lock?.takeIf { it.isHeld }?.release()
    }
}
