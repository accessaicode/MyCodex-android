package com.mycodex.mobile

import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.devices.DeviceSelectionCoordinator
import com.mycodex.mobile.devices.DeviceSelectionState
import com.mycodex.mobile.devices.ManagedDevice
import com.mycodex.mobile.devices.retryConnectionUntilDone
import java.io.Closeable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShellReconnectDecisionTest {
    private class Connection(val host: String) : Closeable { override fun close() = Unit }

    private val reachable = mutableSetOf<String>()
    private val attempts = mutableListOf<String>()
    private val coordinator = DeviceSelectionCoordinator(
        initialDevice = device("A"),
        create = { Connection(it.hostId) },
        verify = { connection, _ -> attempts += connection.host; connection.host in reachable },
        revokeMonitoring = {},
        commit = {},
    )

    @Test fun theCurrentTargetIsStillRetriedAfterAFailedSwitchToAnotherOne() = runTest {
        // A is reconnecting; the user picks B, B fails and restoring A fails too.
        assertFalse(coordinator.select(device("B")) {})
        val afterFailure = coordinator.state.value
        assertEquals("A", afterFailure.currentHostId)
        assertEquals("B", afterFailure.targetHostId)
        assertFalse(afterFailure.connected)
        assertTrue(shouldReconnectInBackground(afterFailure, "A", noticeOpen = false, owned = true))

        // The background loop keeps going until A is reachable again.
        var rounds = 0
        retryConnectionUntilDone {
            if (++rounds == 3) reachable += "A"
            if (!shouldReconnectInBackground(coordinator.state.value, "A", noticeOpen = false, owned = true)) return@retryConnectionUntilDone true
            survivingPreemption { coordinator.select(device("A")) {} }
        }
        assertTrue(coordinator.state.value.connected)
        assertEquals("A", coordinator.state.value.currentHostId)
        assertEquals(3, rounds)
    }

    @Test fun theLoopStopsForAnotherTargetANoticeOrLostAccess() {
        val unconnected = DeviceSelectionState(currentHostId = "A", connected = false, targetHostId = "B")
        assertFalse("B became current", shouldReconnectInBackground(unconnected.copy(currentHostId = "B"), "A", false, true))
        assertFalse(shouldReconnectInBackground(unconnected.copy(connected = true), "A", false, true))
        assertFalse(shouldReconnectInBackground(unconnected.copy(switching = true), "A", false, true))
        assertFalse(shouldReconnectInBackground(unconnected, "A", noticeOpen = true, owned = true))
        assertFalse(shouldReconnectInBackground(unconnected, "A", noticeOpen = false, owned = false))
        assertTrue(shouldReconnectInBackground(unconnected.copy(targetHostId = null), "A", false, true))
    }

    @Test fun onlyComingBackToTheAppWakesTheCurrentTarget() {
        assertTrue(resumeMayWake(leftScreen = true, switching = false, noticeOpen = false, keepsConnection = false))
        assertFalse("reopened with a live connection", resumeMayWake(leftScreen = true, switching = false, noticeOpen = false, keepsConnection = true))
        assertFalse("rebuilt screen", resumeMayWake(leftScreen = false, switching = false, noticeOpen = false, keepsConnection = false))
        assertFalse("another target is starting", resumeMayWake(leftScreen = true, switching = true, noticeOpen = false, keepsConnection = false))
        assertFalse("the notice may be about another computer", resumeMayWake(leftScreen = true, switching = false, noticeOpen = true, keepsConnection = false))
    }

    private fun device(host: String) = ManagedDevice(DeviceBinding(
        relayUrl = "https://relay.example.com", relaySigningPublicKey = "relay-key",
        relaySigningKeyFingerprint = "fingerprint", certificateSha256 = null, tenantId = "tenant",
        hostId = host, hostName = host, deviceId = "phone", hostSigningPublicKey = "host-sign",
        hostAgreementPublicKey = "host-agree", deviceSigningPublicKey = "phone-sign",
        deviceAgreementPublicKey = "phone-agree", hostKeyVersion = 1, deviceKeyVersion = 1, bindingVersion = 1,
    ), createdAtEpochMillis = 1L, lastUsedAtEpochMillis = null)
}
