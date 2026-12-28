package com.mycodex.mobile.devices

import com.mycodex.mobile.cloud.CloudError
import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeviceSelectionCoordinatorTest {
    private class Connection(val host: String, val closed: () -> Unit) : Closeable {
        override fun close() = closed()
    }
    private class Harness {
        val log = mutableListOf<String>()
        var live = 0
        var maxLive = 0
        var commitFailure = false
        var verify: suspend (Connection) -> Boolean = { true }
        val coordinator = DeviceSelectionCoordinator(
            initialDevice = device("A"),
            create = { host ->
                log += "open:${host.id}"
                live++
                maxLive = maxOf(maxLive, live)
                Connection(host.id) { live--; log += "close:${host.id}" }
            },
            verify = { connection, onSecureConnection -> onSecureConnection(); verify(connection) },
            revokeMonitoring = { log += "revoke" },
            commit = { if (commitFailure) error("disk full"); log += "commit:${it.id}" },
        )
    }

    @Test fun membershipDenialRetainsOriginalWithoutTryingItAgain() = runTest {
        val h = Harness()
        h.verify = { throw CloudError(403, "membership_required") }
        assertFalse(h.coordinator.select(device("B")) {})
        assertEquals("A", h.coordinator.state.value.currentHostId)
        assertFalse(h.coordinator.state.value.connected)
        assertEquals(listOf("open:A", "open:B"), h.log.filter { it.startsWith("open:") })
        h.verify = { true }
        assertTrue(h.coordinator.select(device("A")) {})
        assertEquals(listOf("commit:A"), h.log.filter { it.startsWith("commit:") })
    }

    @Test fun reopeningOfflineRecoversTheSavedDeviceAfterNetworkReturns() = runTest {
        val h = Harness()
        var attempts = 0
        h.verify = { ++attempts == 3 }
        retryConnectionUntilDone { h.coordinator.select(device("A")) {} }
        assertTrue(h.coordinator.state.value.connected)
        assertEquals("A", h.coordinator.state.value.currentHostId)
        assertEquals(listOf("commit:A"), h.log.filter { it.startsWith("commit:") })
        assertEquals(3000L, testScheduler.currentTime)
    }

    @Test fun saveAndRevokeCloseBeforeVerifyAndCommit() = runTest {
        val h = Harness()
        val oldGeneration = h.coordinator.state.value.generation
        h.verify = { h.log += "verify:${it.host}"; true }
        assertTrue(h.coordinator.select(device("B")) { h.log += "save:A" })
        assertEquals(listOf("open:A", "save:A", "revoke", "close:A", "open:B", "verify:B", "commit:B"), h.log)
        assertEquals(1, h.maxLive)
        assertFalse(h.coordinator.isCurrent("A", oldGeneration))
        assertFalse(h.coordinator.isCurrent("B", oldGeneration))
        assertTrue(h.coordinator.state.value.connected)
    }

    @Test fun saveFailureKeepsOriginalConnectionAndGeneration() = runTest {
        val h = Harness()
        val before = h.coordinator.state.value
        assertFalse(h.coordinator.select(device("B")) { error("disk full") })
        assertEquals(listOf("open:A"), h.log)
        assertEquals(before.generation, h.coordinator.state.value.generation)
        assertNotNull(h.coordinator.currentConnection("A"))
    }

    @Test fun failedTargetClosesBeforeRestoringOriginalAndRejectsOldTokens() = runTest {
        val h = Harness()
        h.verify = { it.host == "A" }
        assertFalse(h.coordinator.select(device("B")) {})
        assertTrue(h.log.indexOf("close:B") < h.log.lastIndexOf("open:A"))
        assertEquals("A", h.coordinator.state.value.currentHostId)
        assertTrue(h.coordinator.state.value.connected)
        assertTrue(h.coordinator.state.value.statusText.orEmpty().contains("已恢复与"))
        assertEquals(1, h.maxLive)
    }

    @Test fun savedTargetReportsAuthorizationAndVersionFailures() = runTest {
        val h = Harness()
        for ((error, guidance) in listOf(
            CloudError(403, "forbidden") to "配对状态",
            CloudError(426, "host_upgrade_required") to "更新该电脑",
            CloudError(426, "controller_upgrade_required") to "更新 MyCodex 手机版",
        )) {
            h.verify = { throw error }
            assertFalse(h.coordinator.select(device("A")) {})
            val state = h.coordinator.state.value
            assertFalse(state.connected)
            assertTrue(state.statusText.orEmpty().contains(guidance))
        }
    }

    @Test fun savedHostReconnectChecksOnceAndKeepsTheFailureUntilSuccess() = runTest {
        val h = Harness()
        var checks = 0
        h.verify = { checks++; throw CloudError(409, "host_offline") }
        assertFalse(h.coordinator.select(device("A")) {})
        val failed = h.coordinator.state.value
        assertEquals(1, checks)
        assertNull(h.coordinator.currentConnection("A"))
        assertEquals("A", failed.currentHostId)
        assertTrue(failed.statusText.orEmpty().contains("电脑已离线"))
        h.verify = { true }
        assertTrue(h.coordinator.select(device("A")) {})
        val afterTransportLoss = h.coordinator.state.value.copy(connected = false)
        assertNull(afterTransportLoss.statusText)
    }

    @Test fun failedRestorationRetainsOriginalIdentityDisconnected() = runTest {
        val h = Harness()
        h.verify = { false }
        assertFalse(h.coordinator.select(device("B")) {})
        assertEquals("A", h.coordinator.state.value.currentHostId)
        assertFalse(h.coordinator.state.value.connected)
        assertTrue(h.coordinator.state.value.statusText.orEmpty().contains("未连接"))
        assertNull(h.coordinator.currentConnection("A"))
        assertEquals(0, h.live)
    }

    @Test fun cancellationAndDuplicateSelectionCannotOpenSecondConnection() = runTest {
        val h = Harness()
        val verifying = CompletableDeferred<Unit>()
        h.verify = { if (it.host == "B") { verifying.complete(Unit); CompletableDeferred<Boolean>().await() } else true }
        val job = launch { h.coordinator.select(device("B")) {} }
        verifying.await()
        assertFalse(h.coordinator.select(device("C")) {})
        job.cancel()
        runCurrent()
        job.join()
        assertEquals("A", h.coordinator.state.value.currentHostId)
        assertTrue(h.coordinator.state.value.connected)
        assertTrue(h.log.indexOf("close:B") < h.log.lastIndexOf("open:A"))
        assertEquals(1, h.maxLive)
    }

    @Test fun selectionCommitFailureClosesTargetAndRestoresOriginal() = runTest {
        val h = Harness()
        h.commitFailure = true
        assertFalse(h.coordinator.select(device("B")) {})
        assertEquals("A", h.coordinator.state.value.currentHostId)
        assertTrue(h.coordinator.state.value.connected)
        assertEquals(1, h.maxLive)
    }

    @Test fun navigationOrNewNoticeSupersedesSelectionBeforeCommit() = runTest {
        val h = Harness()
        val ready = CompletableDeferred<Boolean>()
        var wanted = true
        h.verify = { if (it.host == "B") ready.await() else true }
        val job = launch { assertFalse(h.coordinator.select(device("B"), { wanted }) {}) }
        runCurrent()
        val switching = h.coordinator.state.value
        assertTrue(switching.switching)
        assertEquals("A", switching.currentHostId)
        assertEquals("B", switching.targetHostId)
        assertTrue(switching.statusText.orEmpty().contains("工作区"))
        wanted = false
        ready.complete(true)
        job.join()
        assertFalse(h.log.contains("commit:B"))
        assertTrue(h.coordinator.state.value.connected)
        assertEquals("A", h.coordinator.state.value.currentHostId)
    }

    @Test fun disconnectDuringVerificationOrRollbackNeverResurrectsPriorDevice() = runTest {
        for (duringRollback in listOf(false, true)) {
            val h = Harness()
            val ready = CompletableDeferred<Boolean>()
            h.verify = { if (duringRollback && it.host == "B") false else ready.await() }
            val job = launch { assertFalse(h.coordinator.select(device("B")) {}) }
            runCurrent()
            assertTrue(h.coordinator.state.value.switching)
            h.coordinator.disconnect()
            val disconnected = h.coordinator.state.value
            ready.complete(true)
            job.join()
            assertEquals(disconnected, h.coordinator.state.value)
            assertFalse(disconnected.switching)
            assertNull(disconnected.currentHostId)
            assertFalse(h.log.contains("commit:B"))
            assertEquals(0, h.live)
        }
    }

    companion object {
        private fun device(host: String) = ManagedDevice(DeviceBinding(
            relayUrl = "https://relay.example.com", relaySigningPublicKey = "relay-key",
            relaySigningKeyFingerprint = "fingerprint", certificateSha256 = null, tenantId = "tenant",
            hostId = host, hostName = host, deviceId = "phone", hostSigningPublicKey = "host-sign",
            hostAgreementPublicKey = "host-agree", deviceSigningPublicKey = "phone-sign",
            deviceAgreementPublicKey = "phone-agree", hostKeyVersion = 1, deviceKeyVersion = 1, bindingVersion = 1,
        ), createdAtEpochMillis = 1L, lastUsedAtEpochMillis = null)
    }
}
