package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.obd.BleConnectionState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoReconnectPolicyTest {
    private fun retry(
        isDemoMode: Boolean = false,
        suppressed: Boolean = false,
        isManualScan: Boolean = false,
        enabled: Boolean = true,
        isBleConnection: Boolean = true,
        lastAdapterAddress: String? = "AA:BB:CC:DD:EE:FF",
        connectionState: BleConnectionState = BleConnectionState.Disconnected,
    ) = AutoReconnectPolicy.shouldRetry(
        isDemoMode = isDemoMode,
        suppressed = suppressed,
        isManualScan = isManualScan,
        enabled = enabled,
        isBleConnection = isBleConnection,
        lastAdapterAddress = lastAdapterAddress,
        connectionState = connectionState,
    )

    @Test
    fun `retries only while disconnected or in error`() {
        assertTrue(retry(connectionState = BleConnectionState.Disconnected))
        assertTrue(retry(connectionState = BleConnectionState.Error("Bluetooth is off")))
        assertFalse(retry(connectionState = BleConnectionState.Ready("iCar")))
        assertFalse(retry(connectionState = BleConnectionState.Connecting("iCar")))
        assertFalse(retry(connectionState = BleConnectionState.Scanning))
        assertFalse(retry(connectionState = BleConnectionState.DemoMode))
    }

    @Test
    fun `stops for demo mode manual scan manual disconnect and the setting`() {
        assertFalse(retry(isDemoMode = true))
        assertFalse(retry(isManualScan = true))
        assertFalse(retry(suppressed = true))
        assertFalse(retry(enabled = false))
    }

    @Test
    fun `needs the BLE connection and a saved adapter address`() {
        assertFalse(retry(isBleConnection = false))
        assertFalse(retry(lastAdapterAddress = null))
    }
}
