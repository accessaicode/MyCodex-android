package com.mycodex.mobile.relay

import androidx.test.platform.app.InstrumentationRegistry
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.devices.ManagedDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class LostRemoteReplyTest {
    private suspend fun connectionFactory(): () -> RelayDeviceConnectionManager {
        val targetId = InstrumentationRegistry.getArguments().getString("retryTarget")
        assumeTrue(targetId != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MyCodexApplication
        check(app.packageName.endsWith(".dev"))
        val target = app.cloudDirectory.targets().single { it.id == targetId }
        check(target.grant == "approved")
        val device = ManagedDevice(requireNotNull(app.cloudDirectory.select(target)), System.currentTimeMillis(), null)
        val prefs = app.getSharedPreferences("v2_pending_writes", 0)
        return { RelayDeviceConnectionManager(device, app.cloudDirectory::socketRequest,
            app.deviceIdentityStore::sign, writes = PendingRemoteWrites(prefs)) }
    }

    @Test
    fun reconnectReplaysTheCreatedSessionAndAcknowledgementAllowsANewOne() {
        val workspace = "qa-project-windows"
        val title = "qa-retry-" + UUID.randomUUID()
        runBlocking {
            val connect = connectionFactory()

            suspend fun sessions(connection: RelayDeviceConnectionManager): List<String> {
                val list = RemoteCommandPayload(commandType = "coding.sessions.list",
                    payload = JSONObject().put("workspaceId", workspace))
                val response = requireNotNull(connection.sendCommand(list))
                assertEquals("coding.sessions.list.result", response.eventType)
                val rows = response.payload.getJSONArray("sessions")
                return (0 until rows.length()).map(rows::getJSONObject)
                    .filter { it.getString("title") == title }.map { it.getString("id") }
            }

            val create = RemoteCommandPayload(commandType = "coding.session.create",
                payload = JSONObject().put("workspaceId", workspace).put("title", title))
            val firstSession = connect().use { connection ->
                assertTrue(connection.connectForForegroundEvents())
                assertTrue(sessions(connection).isEmpty())
                // The encrypted request is sent normally. Stop awaiting before the reply is delivered.
                val timedOut = connection.sendCommand(create.copy(timeoutMillis = 0, keepConnectionOnTimeout = true))
                assertEquals("request_timeout", timedOut?.errorCode)
                withTimeout(12_000) {
                    var found = sessions(connection)
                    while (found.isEmpty()) {
                        delay(100)
                        found = sessions(connection)
                    }
                    found.single()
                }
            }

            connect().use { connection ->
                val retry = RemoteCommandPayload(commandType = create.commandType,
                    payload = JSONObject().put("title", title).put("workspaceId", workspace))
                val replay = requireNotNull(connection.sendCommand(retry))
                assertEquals(retry.requestId, replay.requestId)
                assertEquals("coding.session.created", replay.eventType)
                assertEquals(firstSession, replay.payload.getJSONObject("session").getString("id"))
                assertEquals(listOf(firstSession), sessions(connection))

                val deliberate = requireNotNull(connection.sendCommand(retry.copy(requestId = newRemoteRequestId())))
                assertEquals("coding.session.created", deliberate.eventType)
                assertNotEquals(replay.operationId, deliberate.operationId)
                val secondSession = deliberate.payload.getJSONObject("session").getString("id")
                assertNotEquals(firstSession, secondSession)
                val saved = sessions(connection)
                assertEquals(2, saved.size)
                assertEquals(setOf(firstSession, secondSession), saved.toSet())
            }
        }
    }

    @Test
    fun messageAndApprovalSurviveAProcessRestart() {
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("retryPhase")
        assumeTrue(phase in setOf("send", "retry"))
        val id = "qa-retry-" + UUID.fromString(args.getString("retryRun")).toString()
        runBlocking {
            connectionFactory()().use { connection ->
                assertTrue(connection.connectForForegroundEvents())
                val message = RemoteCommandPayload(commandType = "coding.message.send",
                    payload = JSONObject().put("sessionId", id).put("text", id))
                val approval = RemoteCommandPayload(commandType = "approval.respond",
                    payload = JSONObject().put("requestId", id).put("decision", "deny"))
                if (phase == "send") {
                    for (command in listOf(message, approval)) {
                        val lost = connection.sendCommand(command.copy(timeoutMillis = 0, keepConnectionOnTimeout = true))
                        assertEquals("request_timeout", lost?.errorCode)
                    }
                    // The host processes frames in order. Wait for the next read response before disconnecting.
                    val barrier = RemoteCommandPayload(commandType = "coding.sessions.list",
                        payload = JSONObject().put("workspaceId", "qa-project-windows"))
                    assertEquals("coding.sessions.list.result", connection.sendCommand(barrier)?.eventType)
                } else {
                    val accepted = requireNotNull(connection.sendCommand(message))
                    assertEquals("coding.message.accepted", accepted.eventType)
                    assertEquals(message.requestId, accepted.requestId)
                    assertEquals(id, accepted.payload.getString("sessionId"))
                    assertTrue(accepted.payload.getBoolean("accepted"))
                    val completed = requireNotNull(connection.sendCommand(approval))
                    assertEquals("approval.response.result", completed.eventType)
                    assertEquals(approval.requestId, completed.requestId)
                    assertEquals(id, completed.payload.getString("requestId"))
                    assertEquals("deny", completed.payload.getString("decision"))
                    assertTrue(completed.payload.getBoolean("completed"))
                }
            }
        }
    }
}
