package com.simonkaring.voltlink.services

import com.simonkaring.voltlink.core.obd.DtcCode
import com.simonkaring.voltlink.core.obd.DtcSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcScannerServiceTest {
    @Test
    fun `single byte response is rejected instead of crashing`() {
        // Service byte only: no count byte to read.
        assertFalse(DtcScannerService.hasValidDtcBuckets("43", 0x43))
    }

    @Test
    fun `response with matching byte count is accepted`() {
        // 43 01 0A 80 = Mode 03, one DTC (P0A80).
        assertTrue(DtcScannerService.hasValidDtcBuckets("43 01 0A 80\r>", 0x43))
    }

    @Test
    fun `response shorter than its count is rejected`() {
        // Count says two DTCs, but only one pair follows.
        assertFalse(DtcScannerService.hasValidDtcBuckets("43 02 0A 80\r>", 0x43))
    }

    @Test
    fun `module fault memory decodes uds records`() {
        // 59 02 <mask> then one record: P0A80, failure 01, status 01.
        val reply = DtcScannerService.decodeModuleFaultMemory("7ED 07 59 02 FF 0A 80 01 01\r>", true)
        assertTrue(reply is ModuleFaultMemory.Codes)
        val codes = (reply as ModuleFaultMemory.Codes).codes
        assertEquals(1, codes.size)
        assertEquals("P0A80", codes.first().saeCode)
        assertEquals(0x01, codes.first().failureType)
        assertEquals(0x01, codes.first().status)
    }

    @Test
    fun `module fault memory retries confirmed only on rejected mask`() {
        // 7F 19 31 = request out of range for the full status mask.
        val retry = DtcScannerService.decodeModuleFaultMemory("7ED 03 7F 19 31\r>", allowMaskRetry = true)
        assertEquals(ModuleFaultMemory.RetryConfirmed, retry)
        val failed = DtcScannerService.decodeModuleFaultMemory("7ED 03 7F 19 31\r>", allowMaskRetry = false)
        assertEquals(ModuleFaultMemory.Failed, failed)
        assertEquals(
            ModuleFaultMemory.Failed,
            DtcScannerService.decodeModuleFaultMemory("NO DATA", allowMaskRetry = true),
        )
    }

    @Test
    fun `same code from two modules is kept once per module`() {
        val emission = DtcCode("P0A80", "t", "Powertrain", DtcSeverity.WARNING, "d")
        val battery = emission.copy(moduleName = "High-voltage battery")
        val batteryAgain = emission.copy(moduleName = "High-voltage battery")
        val drive = emission.copy(moduleName = "Drive unit")
        val merged = DtcScannerService.mergeCodes(listOf(emission, battery), listOf(batteryAgain, drive))
        assertEquals(3, merged.size)
        assertEquals(listOf("P0A80", "High-voltage battery|P0A80", "Drive unit|P0A80"), merged.map { it.id })
    }

    @Test
    fun `freeze frames attach to emission codes only`() {
        val emission = DtcCode("P0A80", "t", "Powertrain", DtcSeverity.WARNING, "d")
        val module = emission.copy(code = "P0DE6-11", moduleName = "Drive unit")
        val frames = mapOf("Engine speed" to "0 rpm")
        val result = DtcScannerService.withFreezeFrames(listOf(emission, module), frames)
        assertEquals(frames, result.first().freezeFrameData)
        assertNull(result.last().freezeFrameData)
    }

    @Test
    fun `module scan notice names skipped modules`() {
        assertNull(DtcScannerService.moduleScanNotice(emptyList()))
        assertEquals(
            "No fault memory from Drive unit, Chassis / vehicle dynamics.",
            DtcScannerService.moduleScanNotice(listOf("Drive unit", "Chassis / vehicle dynamics")),
        )
    }
}
