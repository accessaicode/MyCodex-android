package com.mycodex.mobile.devices

import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceSelectionStatusTest {
    private class Connection(val host: String) : Closeable { override fun close() = Unit }

    private var verify: suspend (String) -> Boolean = { true }
    private val coordinator = DeviceSelectionCoordinator(
        initialDevice = device("A"),
        create = { Connection(it.hostId) },
        verify = { connection, _ -> verify(connection.host) },
        revokeMonitoring = {},
        commit = {},
    )

    @Test fun rollbackNoticeIsClearedOnceTheRestoredTargetIsVerifiedAgain() = runTest {
        verify = { it == "A" }
        assertFalse(coordinator.select(device("B")) {})
        assertTrue(coordinator.state.value.statusText.orEmpty().contains("已恢复与"))
        coordinator.clearStatus("B")
        assertTrue("another host's refresh must not clear it", coordinator.state.value.statusText != null)
        coordinator.clearStatus("A")
        assertNull(coordinator.state.value.statusText)
        assertEquals("A", coordinator.state.value.currentHostId)
        assertTrue(coordinator.state.value.connected)
    }

    @Test fun pendingRefreshFailureIsClearedByALaterSuccess() {
        coordinator.reportError("A", "已连接，但待处理审批未能刷新，请重试连接。")
        val generation = coordinator.state.value.generation
        coordinator.clearStatus("A")
        assertNull(coordinator.state.value.statusText)
        assertEquals(generation, coordinator.state.value.generation)
        coordinator.clearStatus(null)
        assertNull(coordinator.state.value.statusText)
    }

    @Test fun progressOfASwitchIsNeverCleared() = runTest {
        val gate = CompletableDeferred<Boolean>()
        verify = { gate.await() }
        val job = launch { coordinator.select(device("B")) {} }
        runCurrent()
        assertTrue(coordinator.state.value.switching)
        val progress = coordinator.state.value.statusText
        coordinator.clearStatus("A")
        coordinator.clearStatus("B")
        assertEquals(progress, coordinator.state.value.statusText)
        gate.complete(true)
        job.join()
        assertNull(coordinator.state.value.statusText)
    }

    private companion object {
        fun device(host: String) = ManagedDevice(DeviceBinding(
            relayUrl = "https://relay.example.com", relaySigningPublicKey = "relay-key",
            relaySigningKeyFingerprint = "fingerprint", certificateSha256 = null, tenantId = "tenant",
            hostId = host, hostName = host, deviceId = "phone", hostSigningPublicKey = "host-sign",
            hostAgreementPublicKey = "host-agree", deviceSigningPublicKey = "phone-sign",
            deviceAgreementPublicKey = "phone-agree", hostKeyVersion = 1, deviceKeyVersion = 1, bindingVersion = 1,
        ), createdAtEpochMillis = 1L, lastUsedAtEpochMillis = null)
    }
}
