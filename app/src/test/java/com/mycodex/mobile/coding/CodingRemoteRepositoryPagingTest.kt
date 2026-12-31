package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.messageListSingleFlightKey
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Page sizes, host capabilities and the message.send command the app may need to rebuild. */
class CodingRemoteRepositoryPagingTest {
    @Test
    fun tooLargePagesAreRetriedWithFewerMessages() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination, ContentChunks))
        host.messagesList = { command ->
            if (command.payload.getInt("limit") > 20) error("response_too_large") else messages("m1")
        }
        val repository = CodingRemoteRepository(host)

        val page = repository.loadMessagePage("s", beforeCursor = "older")

        assertEquals(CodingLoadState.Loaded, page.state)
        assertEquals(listOf("m1"), page.items.map { it.id })
        assertEquals(listOf(100, 50, 20), host.listCommands.map { it.payload.getInt("limit") })
        assertTrue(host.listCommands.all { it.payload.getString("beforeCursor") == "older" && it.payload.getInt("pagingVersion") == 1 })

        // Later pages of this conversation start at the size that fitted.
        repository.loadMessagePage("s")
        assertEquals(20, host.listCommands.last().payload.getInt("limit"))
        assertEquals(4, host.listCommands.size)
        repository.loadMessagePage("other")
        assertEquals(100, host.listCommands[4].payload.getInt("limit"))
    }

    @Test
    fun aPageTooLargeEvenAtTheSmallestSizeIsReported() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        host.messagesList = { error("response_too_large") }

        val page = CodingRemoteRepository(host).loadMessagePage("s")

        assertEquals(CodingLoadState.Error, page.state)
        assertEquals("response_too_large", page.errorCode)
        assertEquals(3, host.listCommands.size)
    }

    @Test
    fun anchoredPagesStartFullSizeAndReportAMissingAnchorAtASmallerSize() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        host.messagesList = { command ->
            when {
                command.payload.getInt("limit") > 50 -> error("response_too_large")
                // Windows starts an anchored page 50 messages before the anchor, so a smaller page misses it.
                command.payload.has("anchorMessageId") -> messages("m1", "m2").also { it.payload.put("anchorFound", true) }
                else -> messages("m9")
            }
        }
        val repository = CodingRemoteRepository(host)
        repository.loadMessagePage("s")
        assertEquals(listOf(100, 50), host.listCommands.map { it.payload.getInt("limit") })

        val anchored = repository.loadMessagePage("s", anchorMessageId = "m70")

        assertEquals(CodingLoadState.Loaded, anchored.state)
        assertFalse(anchored.anchorFound)
        assertEquals(listOf(100, 50, 100, 50), host.listCommands.map { it.payload.getInt("limit") })
        // Later unanchored pages still start at the size that fitted.
        repository.loadMessagePage("s")
        assertEquals(50, host.listCommands.last().payload.getInt("limit"))
    }

    @Test
    fun anAnchoredPageContainingTheResolvedAnchorKeepsIt() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        host.messagesList = { messages("m1", "m2").also { it.payload.put("resolvedAnchorMessageId", "m2").put("tailMessageId", "m9") } }

        val page = CodingRemoteRepository(host).loadMessagePage("s", anchorMessageId = "old-id")

        assertTrue(page.anchorFound)
        assertEquals("m9", page.tailMessageId)
    }

    @Test
    fun peekingAtTheEndIsOneQuickMessageWithoutACapabilityProbe() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        host.messagesList = { messages("m9").also { it.payload.put("tailMessageId", "m9") } }
        val repository = CodingRemoteRepository(host)

        val first = repository.peekConversationEnd("s")
        assertEquals(0, host.probeCount)
        assertEquals(1, host.listCommands.single().payload.getInt("limit"))
        assertFalse(host.listCommands.single().payload.has("pagingVersion"))
        assertEquals(4_000L, host.listCommands.single().timeoutMillis)
        assertEquals("m9", first.tailMessageId)

        // Once the host is known to page, the peek uses it too.
        repository.loadMessagePage("s")
        repository.peekConversationEnd("s")
        assertEquals(1, host.listCommands.last().payload.getInt("pagingVersion"))
        assertEquals(1, host.probeCount)
    }

    @Test
    fun aSlowHistoryStillRefreshesWithoutExtendingThePreSendWait() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        host.messagesList = { messages("first") }
        val repository = CodingRemoteRepository(host)
        val controller = CodingConversationController("s", repository, this)
        controller.start()
        host.messagesList = { command ->
            if (checkNotNull(command.timeoutMillis) < 6_000L) error("request_timeout") else messages("second")
        }
        controller.checkForUpdates()
        assertEquals("second", controller.state.value.messages.last().id)
        val check = host.listCommands[1]
        assertEquals(1, check.payload.getInt("limit"))
        assertEquals("request_timeout", repository.peekConversationEnd("s").errorCode)
        assertTrue(check.messageListSingleFlightKey() != host.listCommands.last().messageListSingleFlightKey())
        controller.stop()
    }

    @Test
    fun otherErrorsAreNotRetried() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        host.messagesList = { error("session_not_found") }

        val page = CodingRemoteRepository(host).loadMessagePage("s")

        assertEquals("session_not_found", page.errorCode)
        assertEquals(1, host.listCommands.size)
    }

    @Test
    fun aHostListingCapabilitiesWithoutPagingIsLegacyAndNotProbedBeforeEveryPage() = runTest {
        val host = FakeHost(capabilities = listOf("something.else.v1"))
        val repository = CodingRemoteRepository(host)

        val first = repository.loadMessagePage("s")
        repository.loadMessagePage("s")

        assertEquals(RemoteHostCapabilityState.Legacy, first.capabilityState)
        assertEquals(1, host.probeCount)
        assertFalse(host.listCommands.last().payload.has("pagingVersion"))
    }

    @Test
    fun knownCapabilitiesAreProbedAgainAfterAWhile() = runTest {
        var now = 1_000L
        val host = FakeHost(capabilities = listOf("something.else.v1"))
        val repository = CodingRemoteRepository(host, nowMillis = { now })
        repository.loadMessagePage("s")

        // The computer was updated while the connection stayed open.
        host.capabilities = listOf(Pagination)
        now += 11 * 60_000L
        val page = repository.loadMessagePage("s")

        assertEquals(2, host.probeCount)
        assertEquals(RemoteHostCapabilityState.Supported, page.capabilityState)
        assertEquals(1, host.listCommands.last().payload.getInt("pagingVersion"))
    }

    @Test
    fun failedProbesWaitBeforeAskingAgainButTransportFailuresDoNot() = runTest {
        var now = 1_000L
        val host = FakeHost(capabilities = listOf(Pagination))
        host.probeError = "operation_failed"
        val repository = CodingRemoteRepository(host, nowMillis = { now })

        repository.loadMessagePage("s")
        repository.loadMessagePage("s")
        assertEquals(1, host.probeCount)

        now += 61_000L
        host.probeError = "connection_unavailable"
        repository.loadMessagePage("s")
        repository.loadMessagePage("s")
        assertEquals(3, host.probeCount)

        host.probeError = null
        assertEquals(RemoteHostCapabilityState.Supported, repository.loadMessagePage("s").capabilityState)
    }

    @Test
    fun anUpgradeRequiredAnswerProbesAgainAndRetriesAsAPagedRequest() = runTest {
        val host = FakeHost(capabilities = listOf("something.else.v1"))
        host.messagesList = { command ->
            if (command.payload.has("pagingVersion")) messages("m1") else error("mobile_upgrade_required")
        }
        val repository = CodingRemoteRepository(host)

        val first = repository.loadMessagePage("s")
        assertEquals(CodingLoadState.Error, first.state)
        assertEquals("mobile_upgrade_required", first.errorCode)

        host.capabilities = listOf(Pagination)
        val second = repository.loadMessagePage("s")
        assertEquals(CodingLoadState.Loaded, second.state)
        assertEquals(RemoteHostCapabilityState.Supported, second.capabilityState)
    }

    @Test
    fun fullMessageReadsNeedTheContentChunkCapability() = runTest {
        val host = FakeHost(capabilities = listOf(Pagination))
        val repository = CodingRemoteRepository(host)
        assertEquals("operation_not_available", repository.readMessageContent("s", "m", "v", null).errorCode)

        val chunked = FakeHost(capabilities = listOf(ContentChunks))
        val result = CodingRemoteRepository(chunked).readMessageContent("s", "m", "v", null)
        assertEquals(CodingLoadState.Loaded, result.state)
        assertEquals("whole", result.text)
    }

    @Test
    fun messageSendCommandIsTheCommandThatIsSent() = runTest {
        val host = FakeHost(capabilities = emptyList())
        val repository = CodingRemoteRepository(host)
        val attachment = CodingInputAttachment(CodingAttachmentKind.Plugin, "mention", null, "Office", "E:/Plugins/office")
        val ignored = CodingInputAttachment(CodingAttachmentKind.Skill, "", "x", "X", "E:/x")

        repository.sendMessage("s", "  hello \n", listOf(attachment, ignored))
        val rebuilt = repository.messageSendCommand("s", "  hello \n", listOf(attachment, ignored))!!

        val sent = host.sendCommands.first()
        // Without a draft operation the connection keys the write by its payload; with one it is sent as is.
        assertNull(sent.operationId)
        repository.sendMessage("s", "hello", emptyList(), "v2.1780000000.0123456789abcdef0123456789abcdef")
        assertEquals("v2.1780000000.0123456789abcdef0123456789abcdef", host.sendCommands.last().operationId)
        assertEquals(sent.commandType, rebuilt.commandType)
        assertEquals(sent.payload.toString(), rebuilt.payload.toString())
        assertEquals("hello", rebuilt.payload.getString("text"))
        assertEquals(1, rebuilt.payload.getJSONArray("inputItems").length())
        assertNull(repository.messageSendCommand("s", " ", listOf(ignored)))
        assertEquals("office.message.send", CodingRemoteRepository(host, mode = CodingRemoteMode.Office).messageSendCommand("s", "hi", emptyList())!!.commandType)
    }

    @Test
    fun workspaceAndSessionNullsAreNotShownAsText() = runTest {
        for (nullValue in listOf<Any>(JSONObject.NULL, "")) {
            val host = FakeHost(capabilities = emptyList())
            host.other = { command ->
                when (command.commandType) {
                    "coding.workspaces.list" -> RemoteEventPayload("r", null, "coding.workspaces.list.result", JSONObject().put("workspaces", JSONArray()
                        .put(JSONObject().put("id", "w1").put("name", nullValue).put("path", "E:/repo"))
                        .put(JSONObject().put("id", "w2").put("name", nullValue).put("path", nullValue))))
                    else -> RemoteEventPayload("r", null, "coding.sessions.list.result", JSONObject().put("sessions", JSONArray()
                        .put(JSONObject().put("id", "s1").put("title", nullValue).put("workspaceId", nullValue))))
                }
            }
            val repository = CodingRemoteRepository(host)

            val workspaces = repository.loadWorkspaces().items
            assertEquals(listOf("E:/repo", "w2"), workspaces.map { it.name })
            assertEquals(listOf("E:/repo", ""), workspaces.map { it.path })
            val session = repository.loadSessions("w1").items.single()
            assertEquals("s1", session.title)
            assertEquals("", session.workspaceId)
        }
    }

    private class FakeHost(var capabilities: List<String>) : RemoteCommandGateway {
        var probeCount = 0
        var probeError: String? = null
        val listCommands = mutableListOf<RemoteCommandPayload>()
        val sendCommands = mutableListOf<RemoteCommandPayload>()
        var messagesList: (RemoteCommandPayload) -> RemoteEventPayload = { messages() }
        var other: (RemoteCommandPayload) -> RemoteEventPayload = { error("unsupported_command") }

        override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
            return when {
                command.commandType == "host.capabilities.get" -> {
                    probeCount += 1
                    probeError?.let { error(it) }
                        ?: RemoteEventPayload("r", null, "host.capabilities.result", JSONObject().put("capabilities", JSONArray(capabilities)))
                }
                command.commandType.endsWith(".messages.list") -> {
                    listCommands += command
                    messagesList(command)
                }
                command.commandType.endsWith(".message.content.read") ->
                    RemoteEventPayload("r", null, "coding.message.content.result", JSONObject().put("text", "whole").put("complete", true))
                command.commandType.endsWith(".message.send") -> {
                    sendCommands += command
                    RemoteEventPayload("r", null, "coding.message.accepted", JSONObject().put("accepted", true))
                }
                else -> other(command)
            }
        }
    }

    private companion object {
        const val Pagination = "conversation.messages.pagination.v1"
        const val ContentChunks = "conversation.message.contentChunks.v1"

        fun error(code: String) = RemoteEventPayload("r", null, "system.error", JSONObject(), errorCode = code)

        fun messages(vararg ids: String) = RemoteEventPayload(
            "r", null, "coding.messages.list.result",
            JSONObject().put("messages", JSONArray().apply { ids.forEach { put(JSONObject().put("id", it).put("role", "assistant").put("content", it)) } }),
        )
    }
}
