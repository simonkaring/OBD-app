package com.simonkaring.voltlink

import android.Manifest
import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.simonkaring.voltlink.core.shortcuts.AppShortcuts
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class ShortcutConfirmationTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
    )

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Test
    fun cancelAndRecreateDoesNotStartOrReplayTrip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, MainActivity::class.java).setAction(AppShortcuts.ACTION_START_TRIP)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val tracker = (context.applicationContext as VoltLinkApplication).tripTracker
            compose.onNodeWithText(context.getString(R.string.external_start_trip_title)).assertExists()
            assertFalse(tracker.state.value.isRecording)
            compose.onNodeWithText(context.getString(R.string.charging_cancel)).performClick()
            scenario.recreate()
            compose.onNodeWithText(context.getString(R.string.external_start_trip_title)).assertDoesNotExist()
            assertFalse(tracker.state.value.isRecording)
        }
    }
}
