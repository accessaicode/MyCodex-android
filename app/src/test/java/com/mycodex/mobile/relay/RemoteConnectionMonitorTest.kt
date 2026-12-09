package com.mycodex.mobile.relay

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteConnectionMonitorTest {
    @Test
    fun healthyConnectionDoesNotPollAndDisconnectionReconnectsOnce() = runTest {
        val connected = MutableStateFlow(true)
        var attempts = 0
        var reconciliations = 0
        val job = launch {
            monitorRemoteConnection(connected, { true }, {
                attempts++
                connected.value = true
                true
            }, { reconciliations++ }, { error("healthy connection retried") })
        }
        runCurrent()
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(1, reconciliations)
        connected.value = false
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(2, reconciliations)
        job.cancel()
    }

    @Test
    fun failuresBackOffAndSuccessfulConnectionResetsDelay() = runTest {
        val connected = MutableStateFlow(false)
        val attempts = mutableListOf<Long>()
        var succeed = false
        val job = launch {
            monitorRemoteConnection(connected, { true }, {
                attempts += testScheduler.currentTime
                connected.value = succeed
                succeed
            }, {}, {})
        }
        runCurrent()
        advanceTimeBy(136_000)
        runCurrent()
        assertEquals(listOf(0L, 5_000L, 15_000L, 35_000L, 75_000L, 135_000L), attempts)
        succeed = true
        advanceTimeBy(59_000)
        runCurrent()
        assertEquals(195_000L, attempts.last())
        succeed = false
        connected.value = false
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf(195_000L, 200_000L), attempts.takeLast(2))
        job.cancel()
    }
}
