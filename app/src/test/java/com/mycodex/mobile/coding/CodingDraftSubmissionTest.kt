package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.PendingRemoteWrites
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message send's operation ID belongs to the draft submission, so it survives the controller and the process. */
@OptIn(ExperimentalCoroutinesApi::class)
class CodingDraftSubmissionTest {
    private val day = 24L * 60 * 60 * 1000
    private val start = 1_780_000_000_000L
    private val first = CodingMessage("a1", CodingMessageRole.Assistant, "ready", null)

    @Test fun cancellationBeforeDispatchReleasesTracking() = runTest {
        val host = Host(listOf(first))
        val controller = controller(host)
        var sent: Boolean? = null
        controller.sendDraft(draft("继续"), "继续", emptyList(), start, onUnconfirmed = { sent = it }) { }
        controller.stop()
        advanceUntilIdle()
        assertEquals(false, sent)
        assertTrue(host.operations.isEmpty())
    }

    @Test fun trackingStartsBeforeTheSendAndStopsOnlyForDefiniteRejection() = runTest {
        for (error in listOf("rejected", "operation_outcome_unknown")) {
            val host = Host(listOf(first))
            host.results += CodingSendResult(CodingSendState.Error, errorCode = error)
            val controller = controller(host)
            var monitoring = false
            controller.sendDraft(draft("继续"), "继续", emptyList(), start,
                onPreparing = { monitoring = true }, onRejected = { monitoring = false }) { error("unexpected acceptance") }
            assertTrue(monitoring)
            assertTrue(host.operations.isEmpty())
            advanceUntilIdle()
            assertEquals(error != "rejected", monitoring)
            controller.stop()
        }
    }

    @Test
    fun resendingTheSameUncertainDraftReusesItsOperationEvenAfterARestart() = runTest {
        val host = Host(listOf(first))
        repeat(2) { host.results += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout") }
        val draft = draft("继续")
        val controller = controller(host)
        controller.sendDraft(draft, "继续", emptyList(), start) { draft.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        val operation = host.operations.single()!!
        assertEquals(operation, draft.submission?.operationId)
        assertTrue(draft.uncertainSend)

        // Same controller: the retry keeps the operation.
        controller.sendDraft(draft, "继续", emptyList(), start + 1_000) { draft.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertEquals(listOf(operation, operation), host.operations)
        controller.stop()

        // A restart restores the draft from its saved snapshot; sending it untouched is still the same message.
        host.results += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val restored = CodingDraftViewModel().apply { restore(JSONObject(draft.snapshot().toString())) }
        assertTrue(restored.uncertainSend)
        val afterRestart = controller(host).also { it.resumeDraftSubmission(restored); it.start() }
        advanceUntilIdle()
        afterRestart.sendDraft(restored, "继续", emptyList(), start + day) { restored.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertEquals(operation, host.operations.last())
        afterRestart.stop()
    }

    @Test
    fun aDeliberateIdenticalMessageAfterAConfirmedUncertainSendIsANewOperation() = runTest {
        val host = Host(listOf(first))
        host.results += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val draft = draft("继续")
        controller(host).apply {
            sendDraft(draft, "继续", emptyList(), start) { draft.clearAccepted("继续", emptyList()) }
            advanceUntilIdle()
            stop()
        }
        val operation = host.operations.single()

        // The app restarts; the host had run the message after all.
        val restored = CodingDraftViewModel().apply { restore(JSONObject(draft.snapshot().toString())) }
        host.history = listOf(first, CodingMessage("u1", CodingMessageRole.User, "继续", null))
        val afterRestart = controller(host) { restored.confirmSubmission(it.operationId, it.text, it.attachments) }
        afterRestart.resumeDraftSubmission(restored)
        afterRestart.start()
        advanceUntilIdle()
        assertNull(restored.submission)
        assertFalse(restored.uncertainSend)
        assertEquals("", restored.text)
        assertTrue(afterRestart.state.value.messages.none { it.id.startsWith("local-user-") })

        // Days later the same words are typed again on purpose: the host must run them again.
        restored.text = "继续"
        afterRestart.sendDraft(restored, "继续", emptyList(), start + 3 * day) { restored.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertNotEquals(operation, host.operations.last())
        afterRestart.stop()
    }

    @Test
    fun clearingAnUncertainDraftAndTypingTheSameTextIsANewOperation() = runTest {
        val host = Host(listOf(first))
        host.results += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val draft = draft("继续")
        val controller = controller(host)
        controller.sendDraft(draft, "继续", emptyList(), start) { }
        advanceUntilIdle()
        controller.stop()

        val restored = CodingDraftViewModel().apply { restore(JSONObject(draft.snapshot().toString())) }
        restored.text = ""
        assertNull(restored.submission)
        restored.text = "继续"
        val afterRestart = controller(host).also { it.start() }
        advanceUntilIdle()
        afterRestart.sendDraft(restored, "继续", emptyList(), start + 60_000) { }
        advanceUntilIdle()
        assertNotEquals(host.operations.first(), host.operations.last())
        afterRestart.stop()
    }

    @Test
    fun acceptedAndRejectedSendsEndTheSubmission() = runTest {
        val host = Host(listOf(first))
        val draft = draft("hello")
        val controller = controller(host)
        controller.sendDraft(draft, "hello", emptyList(), start) { draft.clearAccepted("hello", emptyList()) }
        advanceUntilIdle()
        assertNull(draft.submission)
        assertFalse(draft.uncertainSend)

        host.results += CodingSendResult(CodingSendState.Error, errorCode = "session_busy")
        draft.text = "again"
        controller.sendDraft(draft, "again", emptyList(), start + 1) { }
        advanceUntilIdle()
        assertNull(draft.submission)
        assertEquals("again", draft.text)

        // Sending the same words after a definite answer is a new message.
        controller.sendDraft(draft, "again", emptyList(), start + 2) { }
        advanceUntilIdle()
        assertEquals(3, host.operations.toSet().size)
        controller.stop()
    }

    @Test
    fun anUnresolvedOperationIsOnlyReusedWithinTheHostsLimit() {
        val draft = draft("继续")
        val operation = draft.beginSubmission("继续", emptyList(), start).operationId
        assertEquals(start, PendingRemoteWrites.operationCreatedAtMillis(operation))
        assertEquals(operation, draft.beginSubmission("继续", emptyList(), start + PendingRemoteWrites.RetentionMillis).operationId)
        val renewed = draft.beginSubmission("继续", emptyList(), start + PendingRemoteWrites.RetentionMillis + 1).operationId
        assertNotEquals(operation, renewed)
        assertNotEquals(renewed, draft.beginSubmission(" 继续 \n", listOf(attachment()), start + 2 * day).operationId)
    }

    @Test
    fun theSubmissionAndItsPositionRoundTripThroughTheSnapshot() {
        val draft = draft("继续")
        val submission = draft.beginSubmission("继续", listOf(attachment()), start)
        draft.attachments = listOf(attachment())
        draft.recordSubmissionPosition(submission.operationId, CodingHistoryPosition("a9"))
        draft.recordSubmissionPosition(submission.operationId, CodingHistoryPosition("later"))

        val restored = CodingDraftViewModel().apply { restore(JSONObject(draft.snapshot().toString())) }

        assertEquals(draft.submission, restored.submission)
        assertEquals(CodingHistoryPosition("a9"), restored.submission?.position)
        assertTrue(restored.uncertainSend)
        // Unknown and "empty conversation" positions stay distinct.
        val empty = draft("x").apply {
            val id = beginSubmission("x", emptyList(), start).operationId
            recordSubmissionPosition(id, CodingHistoryPosition(null))
        }
        assertEquals(CodingHistoryPosition(null), CodingDraftViewModel().apply { restore(empty.snapshot()) }.submission?.position)
        val unknown = draft("y").apply { beginSubmission("y", emptyList(), start) }
        assertNull(CodingDraftViewModel().apply { restore(unknown.snapshot()) }.submission?.position)
    }

    @Test
    fun unreadableSavedSubmissionsAreDroppedWithoutLosingTheDraft() {
        val saved = draft("继续").snapshot()
            .put("submission", JSONObject().put("operationId", "android-operation-1").put("text", "继续").put("createdAt", start))
        val restored = CodingDraftViewModel().apply { restore(saved) }
        assertNull(restored.submission)
        assertEquals("继续", restored.text)
        assertNotNull(CodingDraftViewModel().apply { restore(draft("a").snapshot()) })
    }

    @Test
    fun openingAnotherSessionKeepsTheUnresolvedSendForWhenTheUserComesBack() = runTest {
        val host = Host(listOf(first))
        repeat(2) { host.results += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout") }
        val draft = draft("继续")
        controller(host).apply {
            sendDraft(draft, "继续", emptyList(), start) { draft.clearAccepted("继续", emptyList()) }
            advanceUntilIdle()
            stop()
        }
        val operation = host.operations.single()

        draft.bindConversation("device:Coding:w:session_b", start + 1_000)
        assertNull(draft.submission)
        assertEquals("", draft.text)
        draft.text = "在 B 里写的"
        // The parked send survives the autosave and a restart.
        val restored = CodingDraftViewModel().apply { restore(JSONObject(draft.snapshot().toString())) }
        assertEquals("在 B 里写的", restored.text)

        restored.bindConversation("device:Coding:w:session_a", start + 2_000)
        assertEquals("继续", restored.text)
        assertTrue(restored.uncertainSend)
        assertEquals(operation, restored.submission?.operationId)
        val back = controller(host)
        back.resumeDraftSubmission(restored)
        back.start()
        advanceUntilIdle()
        assertEquals(1, back.state.value.messages.count { it.id.startsWith("local-user-") })

        back.sendDraft(restored, "继续", emptyList(), start + 3_000) { restored.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertEquals(operation, host.operations.last())
        back.stop()
    }

    @Test
    fun parkedSendsAreBoundedAndExpire() {
        val draft = CodingDraftViewModel()
        for (index in 0 until 25) {
            draft.bindConversation("c$index", start + index)
            draft.text = "m$index"
            draft.beginSubmission("m$index", emptyList(), start + index)
        }
        draft.bindConversation("elsewhere", start + 30)
        val parked = draft.snapshot().getJSONArray("parkedSubmissions")
        assertEquals(20, parked.length())
        // The oldest ones went first.
        draft.bindConversation("c0", start + 40)
        assertEquals("", draft.text)
        draft.bindConversation("c24", start + 50)
        assertEquals("m24", draft.text)
        // An operation the host would refuse as expired is not brought back.
        draft.bindConversation("elsewhere", start + 60)
        draft.bindConversation("c23", start + PendingRemoteWrites.RetentionMillis + 100)
        assertEquals("", draft.text)
        assertNull(draft.submission)
    }

    @Test
    fun aConfirmationEndsOnlyTheSubmissionWithItsOperationId() {
        val draft = draft("继续")
        val current = draft.beginSubmission("继续", emptyList(), start)
        draft.confirmSubmission("v2.1.0123456789abcdef0123456789abcdef", "继续", emptyList())
        assertEquals(current, draft.submission)
        assertEquals("继续", draft.text)
        draft.confirmSubmission(current.operationId, "继续", emptyList())
        assertNull(draft.submission)
        assertEquals("", draft.text)
    }

    @Test
    fun aSendLeftUncertainByTheEarlierBuildIsResentWithoutAnExplicitId() = runTest {
        // The shipped build saved only the flag; its message.send ID is in the connection's payload-keyed table.
        val legacy = CodingDraftViewModel().apply {
            restore(JSONObject().put("conversation", "device:Coding:w:session_a").put("text", "继续").put("uncertainSend", true))
        }
        assertTrue(legacy.tableKeyedUncertainSend)
        val host = Host(listOf(first))
        host.results += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val controller = controller(host).also { it.start() }
        advanceUntilIdle()

        controller.sendDraft(legacy, "继续", emptyList(), start) { legacy.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertNull(host.operations.single())
        assertTrue(legacy.tableKeyedUncertainSend)

        controller.sendDraft(legacy, "继续", emptyList(), start + 1) { legacy.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertNull(host.operations.last())
        assertFalse(legacy.uncertainSend)

        // Afterwards sends carry their draft's ID again.
        legacy.text = "下一步"
        controller.sendDraft(legacy, "下一步", emptyList(), start + 2) { legacy.clearAccepted("下一步", emptyList()) }
        advanceUntilIdle()
        assertNotNull(host.operations.last())
        controller.stop()
    }

    @Test
    fun editingAnEarlierBuildsUncertainDraftMakesItANewMessage() {
        val legacy = CodingDraftViewModel().apply {
            restore(JSONObject().put("conversation", "c").put("text", "继续").put("uncertainSend", true))
        }
        legacy.text = "继续吧"
        assertFalse(legacy.tableKeyedUncertainSend)
        assertFalse(legacy.uncertainSend)
    }

    @Test
    fun aClockSetBackStillReusesTheUnresolvedOperation() {
        val draft = draft("继续")
        val operation = draft.beginSubmission("继续", emptyList(), start).operationId
        assertEquals(operation, draft.beginSubmission("继续", emptyList(), start - day).operationId)
    }

    @Test
    fun aSendFromAChatOpenedWithoutItsWorkspaceIsFoundWhenOpenedFromTheWorkspace() {
        val draft = CodingDraftViewModel()
        // A notice opens chat X without knowing its workspace.
        draft.bindConversation("h:Coding:null:X", start, sessionKey = "h:Coding:X")
        draft.text = "继续"
        val sent = draft.beginSubmission("继续", emptyList(), start)
        draft.bindConversation("h:Coding:W:Y", start + 1, sessionKey = "h:Coding:Y")

        draft.bindConversation("h:Coding:W:X", start + 2, sessionKey = "h:Coding:X")

        assertEquals(sent.operationId, draft.submission?.operationId)
        assertEquals("继续", draft.text)
    }

    @Test
    fun sessionKeysAreDerivedWhenNotGivenEvenForWorkspacePathsWithColons() {
        assertEquals("h:Coding:X", conversationSessionKey("h:Coding:null:X"))
        assertEquals("h:Coding:X", conversationSessionKey("h:Coding:E:/repo:X"))
        val draft = CodingDraftViewModel()
        draft.bindConversation("h:Coding:null:X", start)
        draft.text = "继续"
        val sent = draft.beginSubmission("继续", emptyList(), start)
        draft.bindConversation("h:Coding:E:/repo:Y", start + 1)
        draft.bindConversation("h:Coding:E:/repo:X", start + 2)
        assertEquals(sent.operationId, draft.submission?.operationId)
    }

    @Test
    fun sendsParkedByAnEarlierSaveUnderTheirConversationAreStillFound() {
        val draft = CodingDraftViewModel()
        draft.bindConversation("h:Coding:W:X", start)
        draft.text = "继续"
        val sent = draft.beginSubmission("继续", emptyList(), start)
        draft.bindConversation("h:Coding:W:Y", start + 1)
        // How the build before session keys saved it: keyed by the whole conversation, no session key on the draft.
        val saved = draft.snapshot().apply {
            remove("sessionKey")
            val entry = getJSONArray("parkedSubmissions").getJSONObject(0)
            entry.remove("sessionKey")
            entry.put("conversation", "h:Coding:W:X")
        }
        val restored = CodingDraftViewModel().apply { restore(saved) }

        restored.bindConversation("h:Coding:null:X", start + 2, sessionKey = "h:Coding:X")

        assertEquals(sent.operationId, restored.submission?.operationId)
    }

    private fun draft(text: String) = CodingDraftViewModel().apply {
        bindConversation("device:Coding:w:session_a")
        this.text = text
    }

    private fun attachment() = CodingInputAttachment(CodingAttachmentKind.Skill, "skill", "plans", "Plans", "E:/plans")

    private fun TestScope.controller(
        host: Host,
        onConfirmed: (CodingConfirmedSend) -> Unit = {},
    ) = CodingConversationController("session_a", host, this, onUncertainSendConfirmed = onConfirmed)

    private class Host(var history: List<CodingMessage>) : CodingConversationRepository {
        override val mode = CodingRemoteMode.Coding
        override val remoteEvents: Flow<RemoteEventPayload> = MutableSharedFlow()
        val results = ArrayDeque<CodingSendResult>()
        val operations = mutableListOf<String?>()

        override suspend fun loadMessages(sessionId: String): CodingListResult<CodingMessage> = error("paged")

        override suspend fun loadMessagePage(
            sessionId: String,
            beforeCursor: String?,
            afterCursor: String?,
            anchorMessageId: String?,
        ) = CodingMessagePageResult(CodingLoadState.Loaded, history, capabilityState = RemoteHostCapabilityState.Supported)

        override suspend fun sendMessage(
            sessionId: String,
            text: String,
            attachments: List<CodingInputAttachment>,
            operationId: String?,
        ): CodingSendResult {
            operations += operationId
            return results.removeFirstOrNull() ?: CodingSendResult(CodingSendState.Accepted)
        }

        override suspend fun stopGeneration(sessionId: String) = CodingStopResult(CodingStopState.Completed, stopped = true)
    }
}
