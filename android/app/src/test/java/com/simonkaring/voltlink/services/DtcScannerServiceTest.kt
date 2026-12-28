package com.simonkaring.voltlink.services

import org.junit.Assert.assertFalse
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
}
