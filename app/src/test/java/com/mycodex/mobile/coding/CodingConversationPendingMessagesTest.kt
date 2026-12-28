package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Local "我：…" bubbles, paging status and going to the latest messages. */
@OptIn(ExperimentalCoroutinesApi::class)
class CodingConversationPendingMessagesTest {
    private val assistant = CodingMessage("a1", CodingMessageRole.Assistant, "ready", null)
    private val skill = CodingInputAttachment(CodingAttachmentKind.Skill, "skill", "writing-plans", "Writing Plans", "E:/Skills/writing-plans")
    private val plugin = CodingInputAttachment(CodingAttachmentKind.Plugin, "mention", "office", "Office", "E:/Plugins/office")

    @Test
    fun sendingAgainAfterAnUncertainResultKeepsOneBubble() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.send("hello")
        advanceUntilIdle()
        assertEquals(UncertainSendStatusText, controller.state.value.composerStatusText)
        assertEquals(1, controller.localMessages().size)

        // Same text, same operation on the host: the retry is accepted and must not add a second bubble.
        controller.send("hello")
        advanceUntilIdle()
        assertEquals(listOf("hello"), controller.localMessages().map { it.content })
        assertNull(controller.state.value.composerStatusText)

        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "hello", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        assertEquals(listOf("a1", "u1"), controller.state.value.messages.map { it.id })
        controller.stop()
    }

    @Test
    fun historyConfirmingAnUncertainSendClearsTheStatusAndReportsItOnce() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "operation_outcome_unknown")
        val confirmed = mutableListOf<CodingConfirmedSend>()
        val controller = CodingConversationController("session_a", repository, this) { confirmed += it }
        controller.start()
        advanceUntilIdle()
        controller.send(" hello ", operationId = "op-hello")
        advanceUntilIdle()
        assertEquals("send_result_unknown", controller.state.value.errorCode)

        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "hello", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        repository.emitSessionUpdated()
        advanceUntilIdle()

        assertEquals(listOf("a1", "u1"), controller.state.value.messages.map { it.id })
        assertNull(controller.state.value.composerStatusText)
        assertNull(controller.state.value.errorCode)
        assertEquals(listOf(CodingConfirmedSend("session_a", "hello", emptyList(), "op-hello")), confirmed)
        controller.stop()
    }

    @Test
    fun uncertainResultForAMessageTheHistoryAlreadyShowsCountsAsConfirmed() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val sendGate = CompletableDeferred<Unit>()
        repository.sendGate = sendGate
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        var confirmed = 0
        val controller = CodingConversationController("session_a", repository, this) { confirmed += 1 }
        controller.start()
        advanceUntilIdle()

        controller.send("hello")
        runCurrent()
        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "hello", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        assertTrue(controller.localMessages().isEmpty())

        sendGate.complete(Unit)
        advanceUntilIdle()
        assertNull(controller.state.value.composerStatusText)
        assertNull(controller.state.value.errorCode)
        assertEquals(1, confirmed)
        controller.stop()
    }

    // An accepted attachment-only send schedules a fallback refresh minutes ahead, so these tests step with
    // runCurrent instead of advanceUntilIdle, which would run that timer at once.

    @Test
    fun acceptedAttachmentOnlyBubbleSurvivesAPageWithoutItAndSettlesWhenTheTurnEnds() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        runCurrent()

        controller.send("", listOf(skill))
        runCurrent()
        // The host served its cached pre-send page: the accepted message is not listed yet.
        assertEquals(listOf("writing-plans"), controller.localMessages().map { it.content })
        repository.emitSessionUpdated()
        runCurrent()
        assertEquals(1, controller.localMessages().size)

        repository.emit("coding.message.completed", turnId = "t1")
        runCurrent()
        assertTrue(controller.localMessages().isEmpty())
        controller.stop()
    }

    @Test
    fun queuedAttachmentOnlyBubbleWaitsForItsOwnTurn() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Accepted, dispatchMode = "queue")
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        runCurrent()
        controller.send("", listOf(skill))
        runCurrent()

        // The running turn ends first, reported twice as a failure; the queued message only starts then.
        repository.emit("coding.message.failed", turnId = "running")
        repository.emit("coding.message.failed", turnId = "running")
        runCurrent()
        assertEquals(1, controller.localMessages().size)

        repository.emit("coding.message.completed", turnId = "queued")
        runCurrent()
        assertTrue(controller.localMessages().isEmpty())
        controller.stop()
    }

    @Test
    fun queuedAttachmentOnlyBubbleSettlesOnANewUserMessage() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Accepted, dispatchMode = "queue")
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        runCurrent()
        controller.send("", listOf(skill))
        runCurrent()

        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "Attached 1 file: x", null))
        repository.emitSessionUpdated()
        runCurrent()
        assertTrue(controller.localMessages().isEmpty())
        controller.stop()
    }

    @Test
    fun aTurnThatEndsBeforeTheAcceptanceArrivesStillCounts() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        repository.sendGate = gate
        controller.send("", listOf(skill))
        runCurrent()

        repository.emit("coding.message.completed", turnId = "t1")
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertTrue(controller.localMessages().isEmpty())
        controller.stop()
    }

    @Test
    fun acceptedAttachmentOnlyBubbleIsRefreshedAwayAtTheFallbackTime() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        runCurrent()
        controller.send("", listOf(skill))
        runCurrent()
        val requests = repository.pageRequests.size

        advanceTimeBy(4 * 60_000L)
        runCurrent()
        assertEquals(1, controller.localMessages().size)

        // No event arrives; the controller loads the tail itself when the fallback time is up.
        advanceTimeBy(61_000L)
        runCurrent()
        assertTrue(controller.localMessages().isEmpty())
        assertEquals(requests + 1, repository.pageRequests.size)
        controller.stop()
    }

    @Test
    fun uncertainAttachmentOnlySendIsConfirmedByItsAttachmentSummary() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        var confirmed = 0
        val controller = CodingConversationController("session_a", repository, this) { confirmed += 1 }
        controller.start()
        advanceUntilIdle()
        controller.send("", listOf(plugin))
        advanceUntilIdle()

        // A different user message after the send is not this one.
        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "something else", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        assertEquals(1, controller.localMessages().size)
        assertEquals(0, confirmed)

        repository.history = repository.history + CodingMessage("u2", CodingMessageRole.User, "Attached 1 file: office", null)
        repository.emitSessionUpdated()
        advanceUntilIdle()
        assertTrue(controller.localMessages().isEmpty())
        assertEquals(1, confirmed)
        controller.stop()
    }

    @Test
    fun anEarlierIdenticalMessageOnTheLatestPageDoesNotConfirmASendMadeWhileReadingHistory() = runTest {
        val earlier = CodingMessage("u5", CodingMessageRole.User, "继续", null)
        val newest = CodingMessage("a6", CodingMessageRole.Assistant, "done", null)
        val repository = ScriptedRepository(listOf(assistant, earlier, newest))
        repository.respond = { request ->
            if (request.anchor != null) pageOf(listOf(assistant), tailConnected = false) else pageOf(repository.history)
        }
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        var confirmed = 0
        val controller = CodingConversationController("session_a", repository, this) { confirmed += 1 }
        controller.start()
        advanceUntilIdle()
        // The reader is far up: only the old window is loaded, which does not contain the earlier "继续".
        controller.updateReadingAnchor("a1")
        controller.updateReaderAtBottom(false)
        controller.reload()
        advanceUntilIdle()
        assertEquals(listOf("a1"), controller.state.value.messages.map { it.id })

        controller.send("继续")
        advanceUntilIdle()
        controller.goToLatest()
        advanceUntilIdle()

        assertEquals(0, confirmed)
        assertEquals(listOf("a1", "u5", "a6", "local"), controller.state.value.messages.map { it.kind() })
        assertEquals(UncertainSendStatusText, controller.state.value.composerStatusText)
        controller.stop()
    }

    @Test
    fun aSendAfterNewEventsLearnsTheCurrentEndBeforeItGoesOut() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.respond = { request ->
            if (request.anchor != null) pageOf(listOf(assistant), tailConnected = false) else pageOf(repository.history)
        }
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val positions = mutableListOf<CodingHistoryPosition>()
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.updateReadingAnchor("a1")
        controller.updateReaderAtBottom(false)
        controller.reload()
        advanceUntilIdle()

        // Away from the tail, events are not loaded; the earlier end of the conversation is out of date.
        repository.history = listOf(assistant, CodingMessage("u2", CodingMessageRole.User, "继续", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        val before = repository.pageRequests.size
        controller.send("继续", onSending = { positions += it })
        advanceUntilIdle()

        assertEquals(before + 1, repository.pageRequests.size)
        assertEquals(listOf(CodingHistoryPosition("u2")), positions)
        controller.goToLatest()
        advanceUntilIdle()
        assertEquals(1, controller.localMessages().size)
        controller.stop()
    }

    @Test
    fun anchoredRebuildsDoNotClaimNewMessages() = runTest {
        val newest = CodingMessage("a2", CodingMessageRole.Assistant, "newest", null)
        val repository = ScriptedRepository(listOf(assistant, newest))
        var tail: String? = "a2"
        repository.respond = { request ->
            if (request.anchor != null) {
                pageOf(listOf(assistant), tailConnected = false).copy(tailMessageId = tail)
            } else {
                pageOf(repository.history).copy(tailMessageId = tail)
            }
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.updateReadingAnchor("a1")
        controller.updateReaderAtBottom(false)

        controller.reload()
        advanceUntilIdle()
        assertFalse(controller.state.value.hasNewMessagesAwayFromBottom)

        // Without a named end, a window that does not reach it says nothing about new messages either.
        tail = null
        controller.reload()
        advanceUntilIdle()
        assertFalse(controller.state.value.hasNewMessagesAwayFromBottom)

        tail = "a3"
        controller.reload()
        advanceUntilIdle()
        assertTrue(controller.state.value.hasNewMessagesAwayFromBottom)
        controller.stop()
    }

    @Test
    fun textWithAttachmentsMatchesTheHostListingThatAddsTheAttachmentSummary() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val confirmed = mutableListOf<List<CodingInputAttachment>>()
        val controller = CodingConversationController("session_a", repository, this) { confirmed += it.attachments }
        controller.start()
        advanceUntilIdle()
        controller.send("look at this", listOf(plugin))
        advanceUntilIdle()

        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "look at this\r\nAttached 1 file: Office", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()

        assertTrue(controller.localMessages().isEmpty())
        assertEquals(listOf(listOf(plugin)), confirmed)
        controller.stop()
    }

    @Test
    fun aDifferentDesktopMessageStartingWithTheSameTextDoesNotConfirmATextOnlySend() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.send("ok")
        advanceUntilIdle()

        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "ok\nand more", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()

        assertEquals(listOf("ok"), controller.localMessages().map { it.content })
        assertEquals(UncertainSendStatusText, controller.state.value.composerStatusText)
        controller.stop()
    }

    @Test
    fun localBubblesOnlyShowWhileTheTailIsLoaded() = runTest {
        val newest = CodingMessage("a2", CodingMessageRole.Assistant, "newest", null)
        val repository = ScriptedRepository(listOf(assistant, newest))
        repository.respond = { request ->
            if (request.anchor != null) pageOf(listOf(assistant), tailConnected = false) else pageOf(repository.history)
        }
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.send("hi")
        advanceUntilIdle()
        assertEquals(listOf("a1", "a2", "local"), controller.state.value.messages.map { it.kind() })

        controller.updateReadingAnchor("a1")
        controller.updateReaderAtBottom(false)
        controller.reload()
        advanceUntilIdle()
        assertEquals(listOf("a1"), controller.state.value.messages.map { it.kind() })

        controller.goToLatest()
        advanceUntilIdle()
        assertEquals(listOf("a1", "a2", "local"), controller.state.value.messages.map { it.kind() })
        controller.stop()
    }

    @Test
    fun failedOlderPageSaysWhyAndKeepsTheMessages() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.respond = { request ->
            when {
                request.before == null -> pageOf(repository.history, hasOlder = true)
                request.before == "older-cursor" && repository.failOlder ->
                    CodingMessagePageResult(CodingLoadState.Error, errorCode = "request_timeout", capabilityState = RemoteHostCapabilityState.Supported)
                else -> pageOf(listOf(CodingMessage("a0", CodingMessageRole.Assistant, "older", null)))
            }
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.loadOlder()
        advanceUntilIdle()
        assertEquals("加载更早消息失败：电脑没有及时响应，请稍后重试。", controller.state.value.historyErrorText)
        assertEquals(listOf("a1"), controller.state.value.messages.map { it.id })

        repository.failOlder = false
        controller.loadOlder()
        advanceUntilIdle()
        assertNull(controller.state.value.historyErrorText)
        assertEquals(listOf("a0", "a1"), controller.state.value.messages.map { it.id })
        controller.stop()
    }

    @Test
    fun changedHistoryWhilePagingIsRebuiltWithoutAnError() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.respond = { request ->
            if (request.before != null) {
                CodingMessagePageResult(CodingLoadState.Error, errorCode = "history_changed", capabilityState = RemoteHostCapabilityState.Supported)
            } else {
                pageOf(repository.history, hasOlder = true)
            }
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.loadOlder()
        advanceUntilIdle()

        assertNull(controller.state.value.historyErrorText)
        assertNull(controller.state.value.errorCode)
        assertEquals(3, repository.pageRequests.size)
        controller.stop()
    }

    @Test
    fun newMessagesBelowAReaderUpInTheHistoryArePointedOut() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.updateReaderAtBottom(false)
        repository.history = listOf(assistant, CodingMessage("a2", CodingMessageRole.Assistant, "new", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        assertTrue(controller.state.value.hasNewMessagesAwayFromBottom)
        assertEquals(0L, controller.state.value.scrollToLatestGeneration)

        controller.updateReaderAtBottom(true)
        assertFalse(controller.state.value.hasNewMessagesAwayFromBottom)
        controller.stop()
    }

    @Test
    fun tailEventsReloadTheLatestPageInsteadOfUsingAStaleNewerCursor() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.history = listOf(assistant, CodingMessage("a2", CodingMessageRole.Assistant, "new", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()

        assertEquals(2, repository.pageRequests.size)
        assertTrue(repository.pageRequests.all { it.after == null })
        assertEquals(listOf("a1", "a2"), controller.state.value.messages.map { it.id })
        controller.stop()
    }

    @Test
    fun goingToTheLatestDuringARefreshWaitsForItInsteadOfBeingDropped() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val gate = CompletableDeferred<Unit>()
        repository.gates[1] = gate
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        runCurrent()
        assertTrue(controller.state.value.loading)

        controller.goToLatest()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, repository.pageRequests.size)
        assertEquals(1L, controller.state.value.scrollToLatestGeneration)
        controller.stop()
    }

    @Test
    fun acceptedSendGoesToTheLatestEvenWhileATailRefreshRuns() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        repository.gates[repository.pageRequests.size + 1] = gate
        repository.emitSessionUpdated()
        runCurrent()

        controller.send("hello")
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        // The tail refresh, the send's quick look at the end (an event made the known end stale), then the latest
        // page the accepted send asked for, which did not wait to be dropped.
        assertEquals(4, repository.pageRequests.size)
        assertEquals(PageRequest(null, null, null), repository.pageRequests.last())
        assertEquals(2L, controller.state.value.scrollToLatestGeneration)
        controller.stop()
    }

    // Regression tests from the final review (REVIEW1-4) and the stale end after reconnecting.

    @Test
    fun aRetryOfASendWithoutAKnownPositionStillSettlesWhenAccepted() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        var fail = true
        repository.respond = { if (fail) CodingMessagePageResult(CodingLoadState.Error, errorCode = "request_timeout") else pageOf(repository.history) }
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val positions = mutableListOf<CodingHistoryPosition>()
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.send("继续", operationId = "op-1", onSending = { positions += it })
        advanceUntilIdle()
        assertTrue(positions.isEmpty())

        // The host did run it after a1.
        fail = false
        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "继续", null), CodingMessage("a2", CodingMessageRole.Assistant, "ok", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        assertEquals(1, controller.localMessages().size)

        // The resend of the same operation is replayed as accepted. It must not take today's end as its position.
        controller.send("继续", operationId = "op-1", onSending = { positions += it })
        advanceUntilIdle()

        assertTrue(positions.isEmpty())
        assertEquals(listOf("a1", "u1", "a2"), controller.state.value.messages.map { it.kind() })
        controller.stop()
    }

    @Test
    fun anAbandonedUncertainSendDoesNotTakeTheMessageOfItsAcceptedRetype() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        val draft = CodingDraftViewModel().apply { bindConversation("d:Coding:w:session_a"); text = "继续" }
        var confirmed = 0
        val controller = CodingConversationController("session_a", repository, this) {
            confirmed += 1
            draft.confirmSubmission(it.operationId, it.text, it.attachments)
        }
        controller.start()
        advanceUntilIdle()
        controller.sendDraft(draft, "继续", emptyList(), 1_780_000_000_000L) { draft.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        // It did not land. The user clears the composer and types the same words again: a new operation.
        draft.text = ""
        draft.text = "继续"
        controller.sendDraft(draft, "继续", emptyList(), 1_780_000_060_000L) { draft.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        assertEquals(2, repository.sentOperationIds.toSet().size)

        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "继续", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()
        repository.emit("coding.message.completed")
        advanceUntilIdle()

        assertEquals(0, confirmed)
        assertEquals(listOf("a1", "u1"), controller.state.value.messages.map { it.kind() })
        assertNull(controller.state.value.composerStatusText)
        controller.stop()
    }

    @Test
    fun confirmingTheNewerOfTwoIdenticalUncertainSendsEndsOnlyItsOwnSubmission() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repeat(2) { repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout") }
        val draft = CodingDraftViewModel().apply { bindConversation("d:Coding:w:session_a"); text = "继续" }
        val controller = CodingConversationController("session_a", repository, this) {
            draft.confirmSubmission(it.operationId, it.text, it.attachments)
        }
        controller.start()
        advanceUntilIdle()
        controller.sendDraft(draft, "继续", emptyList(), 1_780_000_000_000L) { draft.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        val first = draft.submission!!.operationId
        draft.text = ""
        draft.text = "继续"
        controller.sendDraft(draft, "继续", emptyList(), 1_780_000_060_000L) { draft.clearAccepted("继续", emptyList()) }
        advanceUntilIdle()
        val second = draft.submission!!.operationId
        assertTrue(first != second)
        // The first send was left behind: its bubble went with it.
        assertEquals(1, controller.localMessages().size)

        // Only the second send landed.
        repository.history = listOf(assistant, CodingMessage("u1", CodingMessageRole.User, "继续", null))
        repository.emitSessionUpdated()
        advanceUntilIdle()

        assertNull(draft.submission)
        assertFalse(draft.uncertainSend)
        assertEquals("", draft.text)
        assertTrue(controller.localMessages().isEmpty())
        assertNull(controller.state.value.composerStatusText)
        controller.stop()
    }

    @Test
    fun aSendWhileReadingHistoryLearnsTheEndWithoutReplacingTheReadersWindow() = runTest {
        val old = (1..5).map { CodingMessage("o$it", CodingMessageRole.Assistant, "old $it", null) }
        val repository = ScriptedRepository(old + CodingMessage("t1", CodingMessageRole.Assistant, "tail", null))
        repository.respond = { request ->
            if (request.anchor != null) pageOf(old, tailConnected = false) else pageOf(repository.history.takeLast(2))
        }
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "session_busy")
        val positions = mutableListOf<CodingHistoryPosition>()
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.updateReadingAnchor("o3")
        controller.updateReaderAtBottom(false)
        controller.reload()
        advanceUntilIdle()
        repository.emitSessionUpdated()
        advanceUntilIdle()
        val before = controller.state.value

        controller.send("hello", onSending = { positions += it })
        advanceUntilIdle()

        val after = controller.state.value
        assertEquals(listOf(CodingHistoryPosition("t1")), positions)
        assertEquals(listOf("o1", "o2", "o3", "o4", "o5"), after.messages.map { it.kind() })
        assertEquals(before.scrollToLatestGeneration, after.scrollToLatestGeneration)
        assertTrue(after.hasNewMessagesAwayFromBottom)
        assertEquals("发送失败：会话正在处理其他请求，请稍后重试。", after.composerStatusText)
        controller.stop()
    }

    @Test
    fun aSendRightAfterReconnectingDoesNotUseTheEndFromBeforeIt() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        repository.sendResults += CodingSendResult(CodingSendState.Error, errorCode = "request_timeout")
        var confirmed = 0
        val controller = CodingConversationController("session_a", repository, this) { confirmed += 1 }
        controller.start()
        advanceUntilIdle()

        // While disconnected the desktop sent the same words; the reconnect's reload is still loading.
        repository.history = listOf(assistant, CodingMessage("d1", CodingMessageRole.User, "继续", null))
        val reloadGate = CompletableDeferred<Unit>()
        repository.gates[repository.pageRequests.size + 1] = reloadGate
        controller.reload()
        runCurrent()
        val positions = mutableListOf<CodingHistoryPosition>()
        controller.send("继续", onSending = { positions += it })
        runCurrent()
        reloadGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(CodingHistoryPosition("d1")), positions)
        assertEquals(0, confirmed)
        assertEquals(UncertainSendStatusText, controller.state.value.composerStatusText)
        controller.stop()
    }

    @Test
    fun aSendGivesUpOnASlowEndLookupAndGoesOutWithoutAPosition() = runTest {
        val repository = ScriptedRepository(listOf(assistant))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        // The connection is dead: neither the reconnect's reload nor the lookup of the end ever answers.
        repository.gates[repository.pageRequests.size + 1] = CompletableDeferred()
        repository.gates[repository.pageRequests.size + 2] = CompletableDeferred()
        controller.reload()
        runCurrent()
        val positions = mutableListOf<CodingHistoryPosition>()

        controller.send("hello", onSending = { positions += it })
        runCurrent()
        assertEquals(0, repository.sendCount)
        advanceTimeBy(4_001L)
        runCurrent()

        assertEquals(1, repository.sendCount)
        assertTrue(positions.isEmpty())
        controller.stop()
    }

    private fun CodingConversationController.localMessages() = state.value.messages.filter { it.id.startsWith("local-user-") }

    private fun CodingMessage.kind() = if (id.startsWith("local-user-")) "local" else id

    private fun pageOf(
        items: List<CodingMessage>,
        tailConnected: Boolean = true,
        hasOlder: Boolean = false,
    ) = CodingMessagePageResult(
        state = CodingLoadState.Loaded,
        items = items,
        olderCursor = if (hasOlder) "older-cursor" else null,
        newerCursor = "newer-cursor",
        hasOlder = hasOlder,
        hasNewer = !tailConnected,
        tailConnected = tailConnected,
        capabilityState = RemoteHostCapabilityState.Supported,
    )

    private data class PageRequest(val before: String?, val after: String?, val anchor: String?)

    private inner class ScriptedRepository(var history: List<CodingMessage>) : CodingConversationRepository {
        override val mode = CodingRemoteMode.Coding
        private val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 8)
        override val remoteEvents: Flow<RemoteEventPayload> = events
        val pageRequests = mutableListOf<PageRequest>()
        /** Page request number (1-based) to the gate it waits for. */
        val gates = mutableMapOf<Int, CompletableDeferred<Unit>>()
        var respond: (PageRequest) -> CodingMessagePageResult = { pageOf(history) }
        var failOlder = true
        val sendResults = ArrayDeque<CodingSendResult>()
        val sentOperationIds = mutableListOf<String?>()
        val sendCount: Int get() = sentOperationIds.size
        var sendGate: CompletableDeferred<Unit>? = null

        override suspend fun loadMessages(sessionId: String): CodingListResult<CodingMessage> = error("paged repository")

        override suspend fun loadMessagePage(
            sessionId: String,
            beforeCursor: String?,
            afterCursor: String?,
            anchorMessageId: String?,
        ): CodingMessagePageResult {
            val request = PageRequest(beforeCursor, afterCursor, anchorMessageId)
            pageRequests += request
            gates[pageRequests.size]?.await()
            return respond(request)
        }

        override suspend fun sendMessage(
            sessionId: String,
            text: String,
            attachments: List<CodingInputAttachment>,
            operationId: String?,
        ): CodingSendResult {
            sentOperationIds += operationId
            sendGate?.let { gate -> gate.await(); sendGate = null }
            return sendResults.removeFirstOrNull() ?: CodingSendResult(CodingSendState.Accepted)
        }

        override suspend fun stopGeneration(sessionId: String) = CodingStopResult(CodingStopState.Completed, stopped = true)

        fun emitSessionUpdated() = emit("coding.session.updated")

        fun emit(type: String, turnId: String? = null) {
            val payload = JSONObject().put("sessionId", "session_a")
            turnId?.let { payload.put("turnId", it) }
            events.tryEmit(RemoteEventPayload(null, null, type, payload))
        }
    }
}
