package com.simonkaring.voltlink.services

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryPollingLoopTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `failed route group stays blocked across cycles while working group polls`() = runTest {
        val sent = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val loop = TelemetryPollingLoop(backgroundScope)
        loop.commands = {
            listOf("AT CRA 5A4", "AT SH 624", "22010A", "AT CRA 7EA", "AT SH 7E2", "222001")
        }
        loop.isConnected = { true }
        loop.send = { command ->
            sent += command
            Result.success(if (command == "AT CRA 5A4") "?" else "OK")
        }
        loop.handleControl = { command, result ->
            command != "AT CRA 5A4" && result.getOrNull() == "OK"
        }
        loop.handleControlFailure = { failures += it }
        loop.handleRead = { _, _ -> true }

        loop.start()
        advanceTimeBy(400)

        assertTrue("the refused route is reported", failures.isNotEmpty())
        assertEquals("reads in the failed contiguous route group stay blocked", 0, sent.count { it == "22010A" })
        assertTrue("the independent route group keeps polling", sent.contains("222001"))
        assertTrue(loop.isRunning)
        loop.stop()
        assertEquals(listOf("AT CRA 5A4"), failures.distinct())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `restart begins at the first command`() = runTest {
        val sent = mutableListOf<String>()
        val loop = TelemetryPollingLoop(backgroundScope)
        loop.commands = { listOf("FIRST", "SECOND") }
        loop.isConnected = { true }
        loop.send = { command -> sent += command; Result.success("OK") }
        loop.handleRead = { _, _ -> true }

        loop.start()
        advanceTimeBy(10)
        loop.stop()
        loop.start()
        advanceTimeBy(1)

        assertEquals("FIRST", sent.last())
        loop.stop()
    }
}
