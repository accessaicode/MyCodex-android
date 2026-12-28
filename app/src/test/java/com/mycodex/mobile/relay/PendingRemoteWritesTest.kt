package com.mycodex.mobile.relay

import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.devices.ManagedDevice
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingRemoteWritesTest {
    private val day = 24L * 60 * 60 * 1000
    private var now = 1_780_000_000_000L
    private val prefs = MemorySharedPreferences()
    private val writes = PendingRemoteWrites(prefs) { now }
    private val binding = binding("host-a")
    private val send = RemoteCommandPayload(commandType = "coding.message.send",
        payload = JSONObject().put("sessionId", "s1").put("text", "继续"))

    @Test fun unansweredWriteKeepsItsIdAcrossRetriesAndRestarts() {
        val first = writes.prepare(binding, send)!!
        writes.acknowledge(first, null)
        writes.acknowledge(first, reply(first, eventType = "system.error", errorCode = "request_timeout"))
        writes.acknowledge(first, reply(first, errorCode = "operation_outcome_unknown"))
        val restarted = PendingRemoteWrites(prefs) { now + day }
        val retry = restarted.prepare(binding, send.copy(requestId = "another-request"))!!
        assertEquals(first.operation, retry.operation)
        assertTrue(Regex("v2\\.${now / 1000}\\.[0-9a-f]{32}").matches(first.operation))
    }

    @Test fun goalWritesReuseOnlyTheSameDeviceAndPayloadAcrossRestarts() {
        for (prefix in listOf("coding", "office")) for (action in listOf("set", "clear")) {
            val command = send.copy(commandType = "$prefix.session.goal.$action")
            val pending = writes.prepare(binding, command)!!
            val resumed = PendingRemoteWrites(prefs) { now + 1000 }
            assertEquals(pending, resumed.prepare(binding, command))
            assertNotEquals(pending, resumed.prepare(binding("host-b"), command))
            assertNotEquals(pending, resumed.prepare(binding, command.copy(payload = JSONObject().put("sessionId", "s2"))))
            assertNull(resumed.prepare(binding, command.copy(commandType = "$prefix.session.goal.get")))
        }
    }

    @Test fun answeredWriteGetsANewIdNextTime() {
        val first = writes.prepare(binding, send)!!
        writes.acknowledge(first, reply(first))
        assertNotEquals(first.operation, writes.prepare(binding, send)!!.operation)
    }

    @Test fun idsAreNeverReusedPastTheHostsThirtyDayLimit() {
        val first = writes.prepare(binding, send)!!
        now += PendingRemoteWrites.RetentionMillis
        assertEquals(first.operation, writes.prepare(binding, send)!!.operation)
        now += 1
        val renewed = writes.prepare(binding, send)!!
        assertNotEquals(first.operation, renewed.operation)
        assertTrue(renewed.operation.startsWith("v2.${now / 1000}."))
    }

    @Test fun expiredEntriesArePrunedWhenAnyWriteIsPrepared() {
        val other = RemoteCommandPayload(commandType = "approval.respond", payload = JSONObject().put("requestId", "r1"))
        writes.prepare(binding, send)!!
        writes.prepare(binding("host-b"), other)!!
        assertEquals(2, prefs.all.size)
        now += 30 * day
        writes.prepare(binding, other)
        assertEquals(1, prefs.all.size)
    }

    @Test fun legacyEntriesAgeByTheTimeInTheirId() {
        val key = writes.prepare(binding, send)!!.key
        val legacy = "v2.${now / 1000 - 2 * day / 1000}.0123456789abcdef0123456789abcdef"
        check(prefs.edit().putString(key, legacy).commit())
        assertEquals(legacy, writes.prepare(binding, send)!!.operation)
        now += 28 * day
        assertNotEquals(legacy, writes.prepare(binding, send)!!.operation)
        check(prefs.edit().putString(key, "not an operation").commit())
        assertTrue(writes.prepare(binding, send)!!.operation.startsWith("v2."))
    }

    @Test fun malformedStoredEntriesAreReplacedInsteadOfBlockingWrites() {
        val key = writes.prepare(binding, send)!!.key
        for (bad in listOf("{\"operation\":\"v2.1780000000.0123456789abcdef0123456789abcdef\"}", "{not json")) {
            check(prefs.edit().putString(key, bad).commit())
            val renewed = writes.prepare(binding, send)!!
            assertTrue(renewed.operation.startsWith("v2.${now / 1000}."))
            assertEquals(renewed.operation, JSONObject(prefs.getString(key, null)!!).getString("operation"))
        }
    }

    @Test fun operationExpiredRetiresTheIdSoTheNextAttemptCanSucceed() {
        val first = writes.prepare(binding, send)!!
        writes.acknowledge(first, reply(first, eventType = "remote.error", errorCode = "operation_expired"))
        val second = writes.prepare(binding, send)!!
        assertNotEquals(first.operation, second.operation)
        writes.acknowledge(second, reply(second, eventType = "remote.error", errorCode = "operation_expired").copy(operationId = null))
        assertNotEquals(second.operation, writes.prepare(binding, send)!!.operation)
    }

    @Test fun conflictKeepsTheIdAndAnotherOperationsReplyDoesNotRetireIt() {
        val first = writes.prepare(binding, send)!!
        writes.acknowledge(first, reply(first, errorCode = "operation_conflict"))
        writes.acknowledge(first, reply(first).copy(operationId = "v2.1.0123456789abcdef0123456789abcdef"))
        assertEquals(first.operation, writes.prepare(binding, send)!!.operation)
    }

    @Test fun forgetLetsADeliberateRepeatBeSentAsANewOperation() {
        val first = writes.prepare(binding, send)!!
        val elsewhere = writes.prepare(binding("host-b"), send)!!
        writes.forget(binding, send.copy(requestId = "history-confirmed", operationId = first.operation))
        assertNotEquals(first.operation, writes.prepare(binding, send)!!.operation)
        assertEquals(elsewhere.operation, writes.prepare(binding("host-b"), send)!!.operation)
    }

    @Test fun anExplicitOperationIdBypassesThePayloadTable() {
        val explicit = send.copy(operationId = PendingRemoteWrites.newOperationId(now))
        assertNull(writes.prepare(binding, explicit))
        assertTrue(prefs.all.isEmpty())
        // The same payload without an ID still gets a durable one from the table.
        assertTrue(writes.prepare(binding, send)!!.operation.startsWith("v2.${now / 1000}."))
        assertEquals(1, prefs.all.size)
    }

    @Test fun connectionManagerSendsAnExplicitOperationIdAsIsAndKeysOnlyTheOthers() = runTest {
        val manager = RelayDeviceConnectionManager(
            ManagedDevice(binding, 1L, null),
            { binding -> RelaySocketRequest(Request.Builder().url("https://relay.example.com/v2/ws").build(), binding) },
            { error("no signing") },
            OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build(),
            writes = writes,
        )
        try {
            val explicit = PendingRemoteWrites.newOperationId(now)
            val failed = manager.sendCommand(send.copy(operationId = explicit))
            assertEquals(explicit, failed?.operationId)
            assertTrue(prefs.all.isEmpty())

            val keyed = manager.sendCommand(send)
            assertEquals(1, prefs.all.size)
            assertNotEquals(explicit, keyed?.operationId)
        } finally {
            manager.close()
        }
    }

    @Test fun operationIdsCarryTheirCreationTime() {
        val id = PendingRemoteWrites.newOperationId(now)
        assertEquals(now / 1000 * 1000, PendingRemoteWrites.operationCreatedAtMillis(id))
        assertNull(PendingRemoteWrites.operationCreatedAtMillis("android-operation-1"))
    }

    @Test fun readsAndOtherCommandsAreNotTracked() {
        assertNull(writes.prepare(binding, RemoteCommandPayload(commandType = "coding.sessions.list")))
        writes.forget(binding, RemoteCommandPayload(commandType = "coding.sessions.list"))
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun connectionManagerForgetsForItsOwnBinding() {
        val manager = RelayDeviceConnectionManager(
            ManagedDevice(binding, 1L, null),
            { error("no ticket") },
            { error("no signing") },
            OkHttpClient.Builder().addInterceptor { error("no network") }.build(),
            writes = writes,
        )
        val first = writes.prepare(binding, send)!!
        manager.forgetPendingWrite(send)
        manager.close()
        assertFalse(prefs.contains(first.key))
    }

    private fun reply(pending: PendingRemoteWrites.Pending, eventType: String = "coding.message.accepted", errorCode: String? = null) =
        RemoteEventPayload("request", pending.operation, eventType, JSONObject(), errorCode)

    private fun binding(host: String) = DeviceBinding(
        "https://api.example.test", "", "", null, "tenant", host, host, "phone",
        "host-sign", "host-agree", "phone-sign", "phone-agree", 1, 1, 1,
    )
}
