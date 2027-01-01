package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteTaskTracker
import com.mycodex.mobile.relay.RemoteTaskEventAction
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CodingConversationControllerTest {
    @Test
    fun acceptedCallbackTracksBeforeQueuedTurnReturnsItsPreviousIdleHistory() = runTest {
        val previous = CodingMessage("previous", CodingMessageRole.Assistant, "old", null)
        val repo = FakeCodingConversationRepository(listOf(previous)).apply {
            snapshotGenerating = false
            nextSendResult = CodingSendResult(CodingSendState.Accepted, dispatchMode = "queue")
        }
        val controller = CodingConversationController("session_a", repo, this)
        val tracker = RemoteTaskTracker()
        val mode = repo.mode
        controller.start()
        advanceUntilIdle()
        controller.send("new", onAccepted = {
            tracker.add(mode, "session_a", controller.state.value.latestAssistantMessageId)
        })
        advanceUntilIdle()
        assertEquals(false, controller.state.value.generating)
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(mode, "session_a", previous.id, false))
        assertEquals(RemoteTaskEventAction.Stop, tracker.handleSnapshot(mode, "session_a", "reply", false))
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(mode, "session_a", "reply", false))
        controller.stop()
    }

    @Test
    fun turnNoticesAreScopedSafeAndHandOffToHistory() = runTest {
        val repo = FakeCodingConversationRepository(emptyList()).apply { snapshotGenerating = true }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        repo.snapshotGenerating = null
        assertEquals(true, controller.state.value.generating)
        fun event(kind: String, id: String, session: String = "session_a", turn: String = "t") {
            val type = if (kind == "retrying") "coding.session.updated" else "coding.message.failed"
            repo.emit(RemoteEventPayload(null, null, type, JSONObject()
                .put("sessionId", session).put("turnId", turn).put("noticeId", id)
                .put("noticeKind", kind).put("noticeText", "private provider details")))
        }

        event("retrying", "retry")
        advanceUntilIdle()
        assertEquals(true, controller.state.value.turnNotice?.text?.contains("重试"))
        event("quota", "n1")
        event("interrupted", "other", "different_session")
        advanceUntilIdle()
        assertEquals(remoteErrorText("turn_quota"), controller.state.value.turnNotice?.text)
        assertEquals(true, controller.state.value.turnNotice?.text?.contains("额度"))
        assertEquals(false, controller.state.value.generating)

        val message = CodingMessage("n1", CodingMessageRole.System, "额度已用完", null)
        repo.refreshedMessages = listOf(message)
        event("failed", "n1")
        advanceUntilIdle()
        event("quota", "n1")
        advanceUntilIdle()
        assertEquals(null, controller.state.value.turnNotice)
        assertEquals(listOf(message), controller.state.value.messages)
        event("interrupted", "n2", turn = "t2")
        advanceUntilIdle()
        assertEquals("当前响应已中断。", controller.state.value.turnNotice?.text)
        event("quota", "n1")
        advanceUntilIdle()
        assertEquals("n2", controller.state.value.turnNotice?.id)
        controller.stop()
    }

    @Test
    fun delayedFailureCannotOverrideNewRetryAndIdleAnswerClearsItAfterReconnect() = runTest {
        val repo = FakeCodingConversationRepository(emptyList())
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        val failure = RemoteEventPayload(null, null, "coding.message.failed", JSONObject()
            .put("sessionId", "session_a").put("turnId", "old").put("noticeId", "n1").put("noticeKind", "quota"))
        repo.emit(failure)
        advanceUntilIdle()
        assertEquals("n1", controller.state.value.turnNotice?.id)
        repo.emit(RemoteEventPayload(null, null, "coding.session.updated", JSONObject()
            .put("sessionId", "session_a").put("turnId", "new").put("turnStarted", true)))
        repo.emit(RemoteEventPayload(null, null, "coding.session.updated", JSONObject()
            .put("sessionId", "session_a").put("turnId", "new").put("noticeId", "r").put("noticeKind", "retrying")))
        repo.emit(failure)
        advanceUntilIdle()
        assertEquals("r", controller.state.value.turnNotice?.id)
        repo.refreshedMessages = listOf(CodingMessage("answer", CodingMessageRole.Assistant, "完成", null, turnId = "new"))
        repo.snapshotGenerating = false
        controller.reload()
        advanceUntilIdle()
        assertEquals(null, controller.state.value.turnNotice)
        assertEquals(false, controller.state.value.generating)
        controller.stop()
    }

    @Test
    fun aRetryNoticeEndsWithTheRetryAndALegacyNoticeWithTheNextTurn() = runTest {
        val repo = FakeCodingConversationRepository(emptyList())
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        fun event(name: String, turn: String, kind: String? = null) = repo.emit(RemoteEventPayload(null, null, "coding.$name",
            JSONObject().put("sessionId", "session_a").put("turnId", turn).put("noticeKind", kind)))
        fun notice() = controller.state.value.turnNotice?.kind

        event("session.updated", "a", "retrying")
        event("session.updated", "other")
        advanceUntilIdle()
        assertEquals("retrying", notice())
        event("session.updated", "a")
        advanceUntilIdle()
        assertEquals(null, notice())

        // The turn ended without an answer while the phone was away.
        event("session.updated", "a", "retrying")
        advanceUntilIdle()
        repo.snapshotGenerating = false
        controller.reload()
        advanceUntilIdle()
        assertEquals(null, notice())

        event("message.failed", "b")
        advanceUntilIdle()
        assertEquals("legacy", notice())
        event("session.updated", "b")
        advanceUntilIdle()
        assertEquals("legacy", notice())
        repo.snapshotGenerating = null
        event("session.updated", "c")
        advanceUntilIdle()
        assertEquals(null, notice())

        event("message.failed", "c")
        advanceUntilIdle()
        assertEquals("legacy", notice())
        // An old host can still call the failed turn running for a moment.
        repo.snapshotGenerating = true
        repo.refreshedMessages = listOf(CodingMessage("q", CodingMessageRole.User, "问", null, turnId = "c"))
        controller.reload()
        advanceUntilIdle()
        assertEquals("legacy", notice())
        repo.refreshedMessages += CodingMessage("q2", CodingMessageRole.User, "再问", null, turnId = "d")
        controller.reload()
        advanceUntilIdle()
        assertEquals(null, notice())
        controller.stop()
    }

    @Test
    fun stoppingKeepsAReaderAtTheEndThere() = runTest {
        val repo = FakeCodingConversationRepository(emptyList()).apply { snapshotGenerating = true }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        val scrolls = controller.state.value.scrollToLatestGeneration
        repo.snapshotGenerating = false
        repo.refreshedMessages = listOf(CodingMessage("stopped", CodingMessageRole.System, "已中断", null))
        controller.stopGeneration()
        advanceUntilIdle()
        assertEquals(repo.refreshedMessages, controller.state.value.messages)
        assertEquals(false, controller.state.value.hasNewMessagesAwayFromBottom)
        assertEquals(scrolls + 1, controller.state.value.scrollToLatestGeneration)
        controller.stop()
    }

    @Test
    fun theTurnThatEndsWhileSendingIsNotTheNewOne() = runTest {
        for ((mode, running) in listOf("start" to true, "steer" to false)) {
            val repo = FakeCodingConversationRepository(emptyList()).apply {
                snapshotGenerating = true
                nextSendResult = CodingSendResult(CodingSendState.Accepted, dispatchMode = mode)
                sendGate = CompletableDeferred()
            }
            val controller = CodingConversationController("session_a", repo, this)
            controller.start()
            advanceUntilIdle()
            repo.snapshotGenerating = null
            controller.send("继续")
            runCurrent()
            repo.emit(RemoteEventPayload(null, null, "coding.message.completed",
                JSONObject().put("sessionId", "session_a").put("turnId", "old")))
            runCurrent()
            repo.sendGate!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(mode, running, controller.state.value.generating)
            controller.stop()
        }
    }

    @Test
    fun theQueuedStatusLastsUntilTheLastQueuedMessageIsTakenUp() = runTest {
        val repo = FakeCodingConversationRepository(emptyList()).apply {
            snapshotGenerating = true
            nextSendResult = CodingSendResult(CodingSendState.Accepted, dispatchMode = "queue")
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        for (text in listOf("一", "二")) {
            controller.send(text)
            advanceUntilIdle()
        }
        for ((turn, status) in listOf("a" to "消息已排队", "b" to null)) {
            repo.emit(RemoteEventPayload(null, null, "coding.message.completed",
                JSONObject().put("sessionId", "session_a").put("turnId", turn)))
            advanceUntilIdle()
            assertEquals(status, controller.state.value.composerStatusText)
        }
        controller.stop()
    }

    @Test
    fun theQueuedStatusEndsWhenItsEventsWereMissedOrCameEarly() = runTest {
        val repo = FakeCodingConversationRepository(emptyList()).apply {
            snapshotGenerating = true
            nextSendResult = CodingSendResult(CodingSendState.Accepted, dispatchMode = "queue")
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        fun status() = controller.state.value.composerStatusText
        fun end(turn: String) = repo.emit(RemoteEventPayload(null, null, "coding.message.completed",
            JSONObject().put("sessionId", "session_a").put("turnId", turn)))
        suspend fun sendDuring(text: String, turn: String) {
            repo.sendGate = CompletableDeferred()
            controller.send(text)
            runCurrent()
            end(turn)
            runCurrent()
            repo.sendGate!!.complete(Unit)
            advanceUntilIdle()
            repo.sendGate = null
        }

        // Both turns ended while the phone was away.
        controller.send("一")
        advanceUntilIdle()
        assertEquals("消息已排队", status())
        repo.snapshotGenerating = false
        controller.reload()
        advanceUntilIdle()
        assertEquals(null, status())

        // The running turn ended before the host's answer arrived: the message is already being worked on.
        repo.snapshotGenerating = true
        controller.reload()
        advanceUntilIdle()
        sendDuring("二", "a")
        assertEquals(null, status())

        // With another message queued before it, it still waits for that one.
        controller.send("三")
        advanceUntilIdle()
        sendDuring("四", "b")
        assertEquals("消息已排队", status())
        end("c")
        advanceUntilIdle()
        assertEquals(null, status())

        controller.send("五")
        advanceUntilIdle()
        repo.emit(RemoteEventPayload(null, null, "coding.session.history.changed", JSONObject().put("sessionId", "session_a")))
        advanceUntilIdle()
        assertEquals(null, status())
        controller.stop()
    }

    @Test
    fun aRepeatedRefreshFailureStaysOnScreenUntilAReadSucceeds() = runTest {
        val message = CodingMessage("m", CodingMessageRole.Assistant, "回复", null)
        val failure = CodingMessagePageResult(CodingLoadState.Error, errorCode = "request_timeout")
        val loaded = CodingMessagePageResult(CodingLoadState.Loaded, listOf(message))
        val repo = FakeCodingConversationRepository(listOf(message)).apply {
            pageResults = mutableListOf(loaded, failure, failure, loaded)
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        val shown = mutableListOf<String?>()
        val watch = launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.state.map { it.historyErrorText }.distinctUntilChanged().collect { shown += it }
        }
        repeat(3) {
            controller.reload()
            advanceUntilIdle()
        }
        assertEquals(listOf(null, "消息刷新失败：" + remoteErrorText("request_timeout"), null), shown)
        watch.cancel()
        controller.stop()
    }

    @Test
    fun aCompletionSeenInIdleHistoryCannotEndTheNextSendBeforeAcceptance() = runTest {
        val answer = CodingMessage("answer", CodingMessageRole.Assistant, "完成", null, turnId = "old")
        val compacted = CodingMessage("compact", CodingMessageRole.System, "上下文已压缩", null, turnId = "old", noticeKind = "compacted")
        val plan = CodingMessage("plan", CodingMessageRole.System, "计划模式已关闭", null)
        val repo = FakeCodingConversationRepository(listOf(answer, compacted, plan)).apply {
            snapshotGenerating = false
            sendGate = CompletableDeferred()
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        repo.snapshotGenerating = null
        controller.send("下一轮")
        runCurrent()
        repo.emit(RemoteEventPayload(null, null, "coding.message.completed",
            JSONObject().put("sessionId", "session_a").put("turnId", "old")))
        runCurrent()
        repo.sendGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(true, controller.state.value.generating)
        repo.emit(RemoteEventPayload(null, null, "coding.message.completed",
            JSONObject().put("sessionId", "session_a").put("turnId", "new")))
        advanceUntilIdle()
        assertEquals(false, controller.state.value.generating)
        controller.stop()
    }

    @Test
    fun aFreshTrackerIgnoresTheTurnAlreadyFinishedInTheChat() = runTest {
        val failure = CodingMessage("failed", CodingMessageRole.System, "额度不足", null, turnId = "old", noticeKind = "quota")
        val repo = FakeCodingConversationRepository(listOf(failure)).apply { snapshotGenerating = false }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        val tracker = RemoteTaskTracker()
        tracker.add(repo.mode, "session_a", controller.state.value.latestAssistantMessageId, controller.lastEndedTurnId)
        repo.snapshotGenerating = null
        controller.send("新任务")
        advanceUntilIdle()
        val late = RemoteEventPayload(null, null, "coding.message.failed",
            JSONObject().put("sessionId", "session_a").put("turnId", "old"))
        repo.emit(late)
        advanceUntilIdle()
        assertEquals(true, controller.state.value.generating)
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(late))
        assertEquals(RemoteTaskEventAction.Completed, tracker.handle(RemoteEventPayload(null, null, "coding.message.completed",
            JSONObject().put("sessionId", "session_a").put("turnId", "new"))))
        controller.stop()
    }

    @Test
    fun rejectedSendShowsQuotaEvenBeforeTheTurnExists() = runTest {
        val repo = FakeCodingConversationRepository(emptyList()).apply {
            nextSendResult = CodingSendResult(CodingSendState.Error, errorCode = "turn_quota")
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        advanceUntilIdle()
        controller.send("hello")
        advanceUntilIdle()
        assertEquals(true, controller.state.value.composerStatusText?.contains("额度"))
        assertEquals(emptyList<CodingMessage>(), controller.state.value.messages)
        controller.stop()
    }

    @Test
    fun start_loadsInitialMessages() = runTest {
        val repository = FakeCodingConversationRepository(
            initialMessages = listOf(CodingMessage("message_a", CodingMessageRole.Assistant, "ready", null)),
        )
        val controller = CodingConversationController("session_a", repository, this)

        controller.start()
        advanceUntilIdle()

        assertEquals(CodingLoadState.Loaded, controller.state.value.loadState)
        assertEquals("message_a", controller.state.value.messages.single().id)
        controller.stop()
    }

    @Test
    fun foregroundCheckOnlyReloadsChangedHistoryAndKeepsUnchangedRowsStill() = runTest {
        val first = CodingMessage("a", CodingMessageRole.Assistant, "first", null)
        val last = CodingMessage("b", CodingMessageRole.System, "mode", null)
        val initial = pagedResult(listOf(first, last)).copy(historyRevision = "v1", generating = true)
        val peek = initial.copy(items = listOf(last))
        val updated = initial.copy(items = listOf(first.copy(content = "edited"), last), historyRevision = "v2")
        val repo = FakeCodingConversationRepository(emptyList(), mode = CodingRemoteMode.Office).apply {
            pageResults = mutableListOf(initial, peek, peek.copy(state = CodingLoadState.Error),
                peek.copy(historyRevision = "v2"), updated, updated.copy(generating = false), updated.copy(generating = false))
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        val before = controller.state.value
        repeat(2) { controller.checkForUpdates() }
        assertEquals(3, repo.loadCount)
        assertEquals(before, controller.state.value)
        controller.checkForUpdates()
        assertEquals("edited", controller.state.value.messages.first().content)
        controller.checkForUpdates()
        assertEquals(false, controller.state.value.generating)
        assertEquals(1L, controller.state.value.scrollToLatestGeneration)
        assertEquals(7, repo.loadCount)
        controller.stop()
    }

    @Test
    fun foregroundCheckKeepsReadingPositionAndDoesNotReplaceOlderPages() = runTest {
        val first = CodingMessage("old", CodingMessageRole.Assistant, "old", null)
        val last = CodingMessage("new", CodingMessageRole.Assistant, "new", null)
        val repo = FakeCodingConversationRepository(emptyList()).apply {
            pageResults = mutableListOf(
                pagedResult(listOf(first), hasNewer = true, tailConnected = false).copy(tailMessageId = "previous"),
                pagedResult(listOf(last)),
            )
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        controller.updateReaderAtBottom(false)
        controller.checkForUpdates()
        controller.checkForUpdates()
        assertEquals(listOf(first), controller.state.value.messages)
        assertEquals(true, controller.state.value.hasNewMessagesAwayFromBottom)
        assertEquals(0L, controller.state.value.scrollToLatestGeneration)
        assertEquals(2, repo.loadCount)
        controller.stop()
    }

    @Test
    fun aSlowForegroundCheckCannotReplaceOrRepeatALiveRefresh() = runTest {
        val first = CodingMessage("a", CodingMessageRole.Assistant, "partial", null)
        val last = first.copy(content = "completed")
        val repo = FakeCodingConversationRepository(listOf(first)).apply {
            blockedPageLoadNumber = 2
            pageLoadGate = CompletableDeferred()
        }
        val controller = CodingConversationController("session_a", repo, this)
        controller.start()
        launch { controller.checkForUpdates() }
        runCurrent()
        repo.refreshedMessages = listOf(last)
        repo.emitCurrentSessionUpdated()
        runCurrent()
        assertEquals(listOf(last), controller.state.value.messages)
        repo.pageLoadGate?.complete(Unit)
        advanceUntilIdle()
        controller.stop()
        controller.checkForUpdates()
        assertEquals(3, repo.loadCount)
        assertEquals(listOf(last), controller.state.value.messages)
    }

    @Test
    fun remoteSessionUpdatedForCurrentSessionReloadsSnapshot() = runTest {
        val repository = FakeCodingConversationRepository(
            initialMessages = emptyList(),
            refreshedMessages = listOf(CodingMessage("message_b", CodingMessageRole.Assistant, "done", null)),
        )
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.emit(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "coding.session.updated",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )
        advanceUntilIdle()

        assertEquals("message_b", controller.state.value.messages.single().id)
        assertEquals(2, repository.loadCount)
        controller.stop()
    }

    @Test
    fun completedEventDuringInFlightRefreshRequestsFreshSnapshot() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val firstLoad = CompletableDeferred<Unit>()
        repository.loadGate = firstLoad
        val controller = CodingConversationController("session_a", repository, this)

        controller.start()
        repository.emit(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "coding.message.completed",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )
        repository.refreshedMessages = listOf(CodingMessage("message_b", CodingMessageRole.Assistant, "done", null))
        firstLoad.complete(Unit)
        advanceUntilIdle()

        assertEquals("message_b", controller.state.value.messages.single().id)
        assertEquals(2, repository.loadCount)
        assertEquals(false, controller.state.value.generating)
        controller.stop()
    }

    @Test
    fun tailEventsDuringIncrementalLoadQueueAnotherPageAndKeepTheFinalMessage() = runTest {
        val first = CodingMessage("message_a", CodingMessageRole.Assistant, "first", null)
        val second = CodingMessage("message_b", CodingMessageRole.Assistant, "second", null)
        val third = CodingMessage("message_c", CodingMessageRole.Assistant, "third", null)
        val repository = FakeCodingConversationRepository(initialMessages = listOf(first)).apply {
            pagingSupported = true
            pageSnapshots = mutableListOf(
                listOf(first),
                listOf(first, second),
                listOf(first, second, third),
            )
            blockedPageLoadNumber = 2
            pageLoadGate = CompletableDeferred()
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.emitCurrentSessionUpdated()
        runCurrent()
        repository.emitCurrentSessionUpdated()
        runCurrent()
        repository.pageLoadGate?.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("message_a", "message_b", "message_c"), controller.state.value.messages.map { it.id })
        assertEquals(3, repository.loadCount)
        assertEquals(2L, controller.state.value.scrollToLatestGeneration)
        controller.stop()
    }

    @Test
    fun tailEventsWhileReaderIsAwayFromBottomAppendWithoutRequestingScroll() = runTest {
        val first = CodingMessage("message_a", CodingMessageRole.Assistant, "first", null)
        val second = CodingMessage("message_b", CodingMessageRole.Assistant, "second", null)
        val repository = FakeCodingConversationRepository(initialMessages = listOf(first)).apply {
            pagingSupported = true
            pageSnapshots = mutableListOf(
                listOf(first),
                listOf(first, second),
            )
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.updateReaderAtBottom(false)
        repository.emitCurrentSessionUpdated()
        advanceUntilIdle()

        assertEquals(listOf("message_a", "message_b"), controller.state.value.messages.map { it.id })
        assertEquals(2, repository.loadCount)
        assertEquals(0L, controller.state.value.scrollToLatestGeneration)
        controller.stop()
    }

    @Test
    fun tailEventReloadsTheLatestSnapshotWithoutAStaleNewerCursor() = runTest {
        val first = CodingMessage("message_a", CodingMessageRole.Assistant, "first", null)
        val second = CodingMessage("message_b", CodingMessageRole.Assistant, "second", null)
        val repository = FakeCodingConversationRepository(initialMessages = listOf(first)).apply {
            pagingSupported = true
            // Windows rejects a newer cursor as soon as any message was added after it was made.
            failAfterCursorWithHistoryChanged = true
            pageSnapshots = mutableListOf(
                listOf(first),
                listOf(first, second),
            )
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.emitCurrentSessionUpdated()
        advanceUntilIdle()

        assertEquals(listOf("message_a", "message_b"), controller.state.value.messages.map { it.id })
        assertEquals(2, repository.loadCount)
        assertEquals(listOf<String?>(null, null), repository.requestedAfterCursors)
        assertEquals(CodingLoadState.Loaded, controller.state.value.loadState)
        controller.stop()
    }

    @Test
    fun officeMessageCompletedForCurrentSessionReloadsSnapshotAndStopsGenerating() = runTest {
        val repository = FakeCodingConversationRepository(
            initialMessages = emptyList(),
            refreshedMessages = listOf(
                CodingMessage("message_a", CodingMessageRole.User, "整理周报", null),
                CodingMessage("message_b", CodingMessageRole.Assistant, "done", null),
            ),
            mode = CodingRemoteMode.Office,
        )
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.send("整理周报")
        advanceUntilIdle()
        assertEquals(true, controller.state.value.generating)

        repository.emit(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "office.message.completed",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )
        advanceUntilIdle()

        assertEquals("message_b", controller.state.value.messages.last().id)
        assertEquals(false, controller.state.value.generating)
        assertEquals(3, repository.loadCount)
        controller.stop()
    }

    @Test
    fun foregroundReloadUsesSnapshotGenerationState() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.snapshotGenerating = true
        controller.send("继续处理")
        advanceUntilIdle()
        assertEquals(true, controller.state.value.generating)

        repository.snapshotGenerating = false
        controller.reload()
        advanceUntilIdle()

        assertEquals(false, controller.state.value.generating)
        controller.stop()
    }

    @Test
    fun sendShowsLocalUserMessageBeforeRemoteAcceptance() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.send("hello")

        assertEquals(CodingMessageRole.User, controller.state.value.messages.single().role)
        assertEquals("hello", controller.state.value.messages.single().content)
        controller.stop()
    }

    @Test
    fun snapshotWithoutCanonicalUserKeepsPendingMessage() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.send("hello")
        advanceUntilIdle()

        assertEquals(CodingMessageRole.User, controller.state.value.messages.single().role)
        assertEquals("hello", controller.state.value.messages.single().content)
        controller.stop()
    }

    @Test
    fun desktopUserMessageDoesNotAcknowledgeDifferentPendingPhoneMessage() = runTest {
        val desktop = CodingMessage("desktop", CodingMessageRole.User, "from computer", null)
        val phone = CodingMessage("phone", CodingMessageRole.User, "from phone", null)
        val repository = FakeCodingConversationRepository(initialMessages = emptyList(), refreshedMessages = listOf(desktop))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.send("from phone")
        advanceUntilIdle()
        assertEquals(listOf("from computer", "from phone"), controller.state.value.messages.map { it.content })
        repository.refreshedMessages = listOf(desktop, phone)
        controller.reload()
        advanceUntilIdle()
        assertEquals(listOf(desktop, phone), controller.state.value.messages)
        controller.stop()
    }

    @Test
    fun incrementalPageConfirmsLongPhoneMessageOnceAndKeepsConcurrentDesktopMessage() = runTest {
        val text = "中文".repeat(2000)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        val phone = CodingMessage("phone", CodingMessageRole.User, text.take(40), null,
            contentTruncated = true, contentVersion = "c1." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest))
        val desktop = CodingMessage("desktop", CodingMessageRole.User, "from computer", null)
        val repository = FakeCodingConversationRepository(initialMessages = emptyList()).apply { pagingSupported = true }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.send(text)
        advanceUntilIdle()
        repository.refreshedMessages = listOf(desktop, phone)
        repository.emit(RemoteEventPayload(null, null, "coding.session.updated", JSONObject().put("sessionId", "session_a")))
        advanceUntilIdle()
        assertEquals(listOf(desktop, phone), controller.state.value.messages)
        controller.stop()
    }

    @Test
    fun canonicalUserSnapshotReplacesPendingMessage() = runTest {
        val canonical = CodingMessage("canonical_user", CodingMessageRole.User, "hello", null)
        val repository = FakeCodingConversationRepository(
            initialMessages = emptyList(),
            refreshedMessages = listOf(canonical),
        )
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.send("hello")
        advanceUntilIdle()

        assertEquals(listOf(canonical), controller.state.value.messages)
        controller.stop()
    }

    @Test
    fun remoteSessionUpdatedForDifferentSessionIsIgnored() = runTest {
        val repository = FakeCodingConversationRepository(
            initialMessages = listOf(CodingMessage("message_a", CodingMessageRole.Assistant, "ready", null)),
            refreshedMessages = listOf(CodingMessage("message_b", CodingMessageRole.Assistant, "done", null)),
        )
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.emit(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "coding.session.updated",
                payload = JSONObject().put("sessionId", "session_b"),
            ),
        )
        advanceUntilIdle()

        assertEquals("message_a", controller.state.value.messages.single().id)
        assertEquals(1, repository.loadCount)
        controller.stop()
    }

    @Test
    fun remoteSessionUpdatedReplacesFullSnapshotWhenMessageIdentityChanges() = runTest {
        val repository = FakeCodingConversationRepository(
            initialMessages = listOf(CodingMessage("temporary_user", CodingMessageRole.User, "hello", null)),
            refreshedMessages = listOf(CodingMessage("canonical_user", CodingMessageRole.User, "hello", null)),
        )
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        repository.emit(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "coding.session.updated",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )
        advanceUntilIdle()

        assertEquals(1, controller.state.value.messages.size)
        assertEquals("canonical_user", controller.state.value.messages.single().id)
        assertEquals("hello", controller.state.value.messages.single().content)
        controller.stop()
    }

    @Test
    fun sendAllowsAttachmentOnlyAndPassesAttachmentsToRepository() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)
        val attachment = CodingInputAttachment(
            kind = CodingAttachmentKind.Skill,
            type = "skill",
            name = "writing-plans",
            displayName = "Writing Plans",
            path = "E:/Skills/writing-plans",
        )
        var accepted = false

        controller.send("   ", listOf(attachment)) {
            accepted = true
        }
        advanceUntilIdle()

        assertEquals("session_a", repository.lastSendSessionId)
        assertEquals("", repository.lastSendText)
        assertEquals(listOf(attachment), repository.lastSendAttachments)
        assertEquals(true, accepted)
    }

    @Test
    fun failedAttachmentSendDoesNotCallAcceptedCallback() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        repository.nextSendResult = CodingSendResult(CodingSendState.Error, errorCode = "write_lock_denied")
        val controller = CodingConversationController("session_a", repository, this)
        val attachment = CodingInputAttachment(
            kind = CodingAttachmentKind.Plugin,
            type = "mention",
            name = "mycodex-office",
            displayName = "MyCodex Office",
            path = "E:/Plugins/mycodex-office",
        )
        var accepted = false

        controller.send("   ", listOf(attachment)) {
            accepted = true
        }
        advanceUntilIdle()

        assertEquals(false, accepted)
        assertEquals(false, controller.state.value.sending)
        assertEquals("write_lock_denied", controller.state.value.errorCode)
        assertEquals(emptyList<CodingMessage>(), controller.state.value.messages)
    }

    @Test
    fun generatingConversationAcceptsFollowUpMessage() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)

        controller.send("first")
        advanceUntilIdle()
        assertEquals(true, controller.state.value.generating)

        controller.send("follow-up")
        advanceUntilIdle()

        assertEquals("follow-up", repository.lastSendText)
        assertEquals(true, controller.state.value.generating)
        assertEquals(2, controller.state.value.messages.size)
    }

    @Test
    fun failedFollowUpSendKeepsExistingGenerationRunning() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)

        controller.send("first")
        advanceUntilIdle()
        repository.nextSendResult = CodingSendResult(CodingSendState.Error, errorCode = "send_not_accepted")

        var rejected = false
        controller.send("follow-up", onRejected = { rejected = true })
        advanceUntilIdle()

        assertEquals(false, controller.state.value.sending)
        assertEquals(true, controller.state.value.generating)
        assertEquals("send_not_accepted", controller.state.value.errorCode)
        assertEquals("发送失败：电脑没有接受这条消息。", controller.state.value.composerStatusText)
        assertEquals(true, rejected)
        assertEquals(listOf("first"), controller.state.value.messages.map { it.content })
    }

    @Test
    fun queuedFollowUpShowsComposerStatus() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val controller = CodingConversationController("session_a", repository, this)

        controller.send("first")
        advanceUntilIdle()
        repository.nextSendResult = CodingSendResult(
            state = CodingSendState.Accepted,
            dispatchMode = "queue",
        )

        controller.send("follow-up")
        advanceUntilIdle()

        assertEquals(true, controller.state.value.generating)
        assertEquals("消息已排队", controller.state.value.composerStatusText)
    }

    @Test
    fun unknownSendResultDoesNotCallAcceptedOrAutomaticallySendAgain() = runTest {
        for (code in listOf("request_timeout", "operation_outcome_unknown")) {
            val repository = FakeCodingConversationRepository(initialMessages = emptyList())
            repository.nextSendResult = CodingSendResult(CodingSendState.Error, errorCode = code)
            val controller = CodingConversationController("session_a", repository, this)
            var accepted = false
            var rejected = false
            controller.send("uncertain", onRejected = { rejected = true }) { accepted = true }
            advanceUntilIdle()
            assertEquals(false, accepted)
            assertEquals(false, rejected)
            assertEquals("send_result_unknown", controller.state.value.errorCode)
            assertEquals(1, repository.sendCount)
            controller.reload()
            advanceUntilIdle()
            assertEquals(1, repository.sendCount)
        }
    }

    @Test
    fun stoppedControllerIgnoresLateAcceptedResultEvenWhenRepositoryIgnoresCancellation() = runTest {
        val repository = FakeCodingConversationRepository(initialMessages = emptyList())
        val gate = CompletableDeferred<Unit>()
        repository.sendGate = gate
        val controller = CodingConversationController("session_a", repository, this)
        var accepted = false
        controller.send("old host") { accepted = true }
        runCurrent()
        controller.stop()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, accepted)
        assertEquals(1, repository.sendCount)
    }

    @Test
    fun olderPageKeepsTailCursorAndConnectionFromLatestPage() = runTest {
        val first = CodingMessage("message_a", CodingMessageRole.Assistant, "first", null)
        val second = CodingMessage("message_b", CodingMessageRole.Assistant, "second", null)
        val latest = CodingMessage("message_c", CodingMessageRole.Assistant, "latest", null)
        val repository = FakeCodingConversationRepository(initialMessages = emptyList()).apply {
            pageResults = mutableListOf(
                pagedResult(listOf(latest), olderCursor = "older-1", newerCursor = "tail-1", hasOlder = true),
                pagedResult(listOf(first, second), newerCursor = "after-b", hasNewer = true, tailConnected = false),
                pagedResult(emptyList(), newerCursor = "tail-2"),
            )
        }
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.loadOlder()
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals(listOf("message_a", "message_b", "message_c"), state.messages.map { it.id })
        assertEquals(false, state.hasOlder)
        assertEquals(false, state.hasNewer)
        assertEquals(true, state.tailConnected)
        assertEquals(false, state.hasNewMessagesAwayFromBottom)

        controller.loadNewer()
        advanceUntilIdle()

        assertEquals("tail-1", repository.requestedAfterCursors.last())
        controller.stop()
    }

    @Test
    fun refreshWhileReadingHistoryRebuildsAroundReadingPosition() = runTest {
        val first = CodingMessage("message_a", CodingMessageRole.Assistant, "first", null)
        val repository = FakeCodingConversationRepository(initialMessages = listOf(first))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()

        controller.updateReadingAnchor("message_a")
        controller.updateReaderAtBottom(false)
        controller.reload()
        advanceUntilIdle()
        assertEquals("message_a", repository.requestedAnchors.last())

        controller.updateReaderAtBottom(true)
        controller.reload()
        advanceUntilIdle()
        assertEquals(null, repository.requestedAnchors.last())
        controller.stop()
    }

    @Test
    fun refreshFollowsTheTailOnlyForAReaderWhoIsStillThereWhenItArrives() = runTest {
        val first = CodingMessage("message_a", CodingMessageRole.Assistant, "first", null)
        val repository = FakeCodingConversationRepository(initialMessages = listOf(first))
        val controller = CodingConversationController("session_a", repository, this)
        controller.start()
        advanceUntilIdle()
        controller.updateReadingAnchor("message_a")
        controller.updateReaderAtBottom(true)
        val generation = controller.state.value.scrollToLatestGeneration

        suspend fun TestScope.refresh(newId: String, onItsWay: () -> Unit) {
            repository.refreshedMessages += CodingMessage(newId, CodingMessageRole.Assistant, newId, null)
            val gate = CompletableDeferred<Unit>()
            repository.loadGate = gate
            repository.emitCurrentSessionUpdated()
            runCurrent()
            onItsWay()
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(newId, controller.state.value.messages.last().id)
        }

        refresh("message_b") { controller.updateReaderAtBottom(false) }
        assertEquals(generation, controller.state.value.scrollToLatestGeneration)
        assertEquals(true, controller.state.value.hasNewMessagesAwayFromBottom)

        controller.updateReaderAtBottom(true)
        refresh("message_c") {}
        assertEquals(generation + 1, controller.state.value.scrollToLatestGeneration)
        assertEquals(false, controller.state.value.hasNewMessagesAwayFromBottom)
        controller.stop()
    }

    private fun pagedResult(
        items: List<CodingMessage>,
        olderCursor: String? = null,
        newerCursor: String? = null,
        hasOlder: Boolean = false,
        hasNewer: Boolean = false,
        tailConnected: Boolean = true,
    ) = CodingMessagePageResult(
        state = CodingLoadState.Loaded,
        items = items,
        olderCursor = olderCursor,
        newerCursor = newerCursor,
        hasOlder = hasOlder,
        hasNewer = hasNewer,
        tailConnected = tailConnected,
        capabilityState = RemoteHostCapabilityState.Supported,
    )

    private class FakeCodingConversationRepository(
        private val initialMessages: List<CodingMessage>,
        var refreshedMessages: List<CodingMessage> = initialMessages,
        override val mode: CodingRemoteMode = CodingRemoteMode.Coding,
    ) : CodingConversationRepository {
        private val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 8)

        var loadCount = 0

        var sendCount = 0
        var sendGate: CompletableDeferred<Unit>? = null

        var nextSendResult: CodingSendResult = CodingSendResult(CodingSendState.Accepted)

        var snapshotGenerating: Boolean? = null

        var loadGate: CompletableDeferred<Unit>? = null

        var pageLoadGate: CompletableDeferred<Unit>? = null

        var blockedPageLoadNumber: Int? = null

        var pagingSupported: Boolean = false

        var failAfterCursorWithHistoryChanged: Boolean = false

        var pageSnapshots: MutableList<List<CodingMessage>> = mutableListOf()

        var pageResults: MutableList<CodingMessagePageResult>? = null

        val requestedAfterCursors = mutableListOf<String?>()

        val requestedAnchors = mutableListOf<String?>()

        var lastSendSessionId: String? = null

        var lastSendText: String? = null

        var lastSendAttachments: List<CodingInputAttachment> = emptyList()

        override val remoteEvents: Flow<RemoteEventPayload> = events

        override suspend fun loadMessages(sessionId: String): CodingListResult<CodingMessage> {
            loadCount += 1
            loadGate?.await()
            return CodingListResult(
                state = CodingLoadState.Loaded,
                items = if (loadCount == 1) initialMessages else refreshedMessages,
                generating = snapshotGenerating,
            )
        }

        override suspend fun loadMessagePage(
            sessionId: String,
            beforeCursor: String?,
            afterCursor: String?,
            anchorMessageId: String?,
        ): CodingMessagePageResult {
            loadCount += 1
            requestedAfterCursors += afterCursor
            requestedAnchors += anchorMessageId
            pageResults?.getOrNull(loadCount - 1)?.let { return it }
            if (failAfterCursorWithHistoryChanged && afterCursor != null) {
                return CodingMessagePageResult(
                    state = CodingLoadState.Error,
                    errorCode = "history_changed",
                    capabilityState = RemoteHostCapabilityState.Supported,
                )
            }
            val snapshot = pageSnapshots.getOrNull(loadCount - 1)
                ?: if (loadCount == 1) initialMessages else refreshedMessages
            if (blockedPageLoadNumber == loadCount) {
                pageLoadGate?.await()
            } else {
                loadGate?.await()
            }
            return CodingMessagePageResult(
                state = CodingLoadState.Loaded,
                items = snapshot,
                latestAssistantMessageId = snapshot.lastOrNull { it.role == CodingMessageRole.Assistant }?.id,
                generating = snapshotGenerating,
                olderCursor = if (pagingSupported) "older-$loadCount" else null,
                newerCursor = if (pagingSupported) "newer-$loadCount" else null,
                tailConnected = true,
                capabilityState = if (pagingSupported) {
                    RemoteHostCapabilityState.Supported
                } else {
                    RemoteHostCapabilityState.Legacy
                },
            )
        }

        override suspend fun sendMessage(
            sessionId: String,
            text: String,
            attachments: List<CodingInputAttachment>,
            operationId: String?,
        ): CodingSendResult {
            sendCount += 1
            sendGate?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { it.await() } }
            lastSendSessionId = sessionId
            lastSendText = text
            lastSendAttachments = attachments
            return nextSendResult
        }

        override suspend fun stopGeneration(sessionId: String): CodingStopResult {
            return CodingStopResult(CodingStopState.Completed, stopped = true)
        }

        fun emit(event: RemoteEventPayload) {
            events.tryEmit(event)
        }

        fun emitCurrentSessionUpdated() {
            emit(
                RemoteEventPayload(
                    requestId = null,
                    operationId = null,
                    eventType = "coding.session.updated",
                    payload = JSONObject().put("sessionId", "session_a"),
                ),
            )
        }
    }
}
