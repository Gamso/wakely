package com.gamso.wakely.data.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoredCalendarsTest {

    @Test
    fun `a first start or an update is not a restore`() {
        assertFalse(RestoredCalendars.isRestored(saved = null, local = null))
        assertFalse(RestoredCalendars.isRestored(saved = null, local = "a"))
    }

    @Test
    fun `the same installation is not a restore`() {
        assertFalse(RestoredCalendars.isRestored(saved = "a", local = "a"))
    }

    @Test
    fun `settings of another installation are a restore`() {
        assertTrue(RestoredCalendars.isRestored(saved = "a", local = null))
        assertTrue(RestoredCalendars.isRestored(saved = "a", local = "b"))
    }
}
