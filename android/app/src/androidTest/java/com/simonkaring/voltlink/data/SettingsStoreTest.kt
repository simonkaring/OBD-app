package com.simonkaring.voltlink.data

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsStoreTest {
    @Test
    fun autoTripsPreferenceIsPersistedBeforeTrackerStartup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("voltlink_settings", Context.MODE_PRIVATE)
        val previous = prefs.getBoolean("auto_trips_enabled", true)
        val settings = SettingsStore(context)
        try {
            settings.setAutoTrips(true)
            assertTrue(SettingsStore(context).autoTrips.value)

            settings.setAutoTrips(false)
            assertFalse(SettingsStore(context).autoTrips.value)
        } finally {
            prefs.edit().putBoolean("auto_trips_enabled", previous).commit()
        }
    }
}
