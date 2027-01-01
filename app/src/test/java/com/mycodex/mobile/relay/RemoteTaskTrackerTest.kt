package com.mycodex.mobile.relay

import com.mycodex.mobile.coding.CodingLoadState
import com.mycodex.mobile.coding.CodingMessage
import com.mycodex.mobile.coding.CodingMessagePageResult
import com.mycodex.mobile.coding.CodingMessageRole
import com.mycodex.mobile.coding.CodingRemoteMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTaskTrackerTest {
    @Test
    fun completedMessageRemovesTaskOnce() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Coding, "session_a", "assistant_old")

        val action = tracker.handle(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "coding.message.completed",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )

        assertEquals(RemoteTaskEventAction.Completed, action)
        assertFalse(tracker.hasTasks)
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handle(completedEvent()))
    }

    @Test
    fun updateRequestsSnapshotWithoutVibratingOrRemovingTask() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Office, "session_a", "assistant_old")

        val action = tracker.handle(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "office.session.updated",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )

        assertEquals(RemoteTaskEventAction.Refresh, action)
        assertTrue(tracker.hasTasks)
    }

    @Test
    fun idleSnapshotWithNewAssistantStopsWithoutClaimingSuccess() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Coding, "session_a", "assistant_old")

        val action = tracker.handleSnapshot(
            mode = CodingRemoteMode.Coding,
            sessionId = "session_a",
            latestAssistantMessageId = "assistant_new",
            generating = false,
        )

        assertEquals(RemoteTaskEventAction.Stop, action)
        assertFalse(tracker.hasTasks)
    }

    @Test
    fun intermediateSnapshotsAreSilentAndKeepTracking() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Coding, "session_a", "assistant_old")

        val firstAction = tracker.handleSnapshot(
            mode = CodingRemoteMode.Coding,
            sessionId = "session_a",
            latestAssistantMessageId = "assistant_new_1",
            generating = true,
        )
        val secondAction = tracker.handleSnapshot(
            mode = CodingRemoteMode.Coding,
            sessionId = "session_a",
            latestAssistantMessageId = "assistant_new_2",
            generating = true,
        )

        assertEquals(RemoteTaskEventAction.Ignore, firstAction)
        assertEquals(RemoteTaskEventAction.Ignore, secondAction)
        assertTrue(tracker.hasTasks)
    }

    @Test
    fun failedMessageRemovesTaskWithoutVibration() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Coding, "session_a", "assistant_old")

        val action = tracker.handle(
            RemoteEventPayload(
                requestId = null,
                operationId = null,
                eventType = "coding.message.failed",
                payload = JSONObject().put("sessionId", "session_a"),
            ),
        )

        assertEquals(RemoteTaskEventAction.Stop, action)
        assertFalse(tracker.hasTasks)
    }

    @Test fun idleSnapshotStopsOnceAfterAnIntermediateUpdate() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Office, "chat", "old")
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(CodingRemoteMode.Office, "chat", "new", true))
        val task = tracker.task(CodingRemoteMode.Office, "chat")
        tracker.add(CodingRemoteMode.Office, "chat", "new")
        assertEquals(task, tracker.task(CodingRemoteMode.Office, "chat"))
        assertEquals(RemoteTaskEventAction.Stop, tracker.handleSnapshot(CodingRemoteMode.Office, "chat", "new", false))
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(CodingRemoteMode.Office, "chat", "new", false))
        assertFalse(tracker.hasTasks)
    }

    @Test fun queuedTurnSurvivesRepeatedIdleSnapshotsUntilTheNewTurnFinishes() {
        val tracker = RemoteTaskTracker()
        val mode = CodingRemoteMode.Coding
        tracker.add(mode, "chat", "old")
        repeat(2) {
            assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(mode, "chat", "old", false))
            assertTrue(tracker.task(mode, "chat")!!.awaitingStart)
        }
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(mode, "chat", "old", true))
        assertFalse(tracker.task(mode, "chat")!!.awaitingStart)
        assertEquals(RemoteTaskEventAction.Stop, tracker.handleSnapshot(mode, "chat", "new", false))
        assertFalse(tracker.hasTasks)
    }

    @Test fun acceptedFollowUpSurvivesTheFirstCompletionAndItsIdleHistory() {
        val tracker = RemoteTaskTracker()
        val mode = CodingRemoteMode.Coding
        tracker.add(mode, "session_a", "old")
        tracker.task(mode, "session_a")!!.queued++
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(completedEvent()))
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handleSnapshot(mode, "session_a", "first", false))
        assertTrue(tracker.hasTasks)
        tracker.handleSnapshot(mode, "session_a", "first", true)
        assertEquals(RemoteTaskEventAction.Completed, tracker.handle(completedEvent()))
        assertFalse(tracker.hasTasks)
    }

    @Test fun idlePageThenRepeatedTerminalEventsConsumeOnlyOneQueuedTurn() {
        val mode = CodingRemoteMode.Coding
        val tracker = RemoteTaskTracker()
        tracker.add(mode, "session_a", "old")
        val task = tracker.task(mode, "session_a")!!
        task.queued++
        tracker.handleSnapshot(mode, "session_a", "old", true)
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handleSnapshot(mode, "session_a", "reply", false))
        assertEquals(1, task.queued)
        val failure = completedEvent().copy(eventType = "coding.message.failed", operationId = "a")
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(failure))
        val next = tracker.task(mode, "session_a")!!
        assertNotSame("The previous task's in-flight page must no longer match", task, next)
        assertEquals(0, next.queued)
        tracker.handleSnapshot(mode, "session_a", "reply", true)
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(failure.copy(operationId = null,
            payload = JSONObject().put("sessionId", "session_a").put("turnId", "a"))))
        assertTrue(tracker.hasTasks)
        assertEquals(RemoteTaskEventAction.Completed, tracker.handle(completedEvent().copy(operationId = "b")))
        assertFalse(tracker.hasTasks)
    }

    @Test fun replayedFailureDoesNotStopTheNextTask() {
        val tracker = RemoteTaskTracker()
        val failure = completedEvent().copy(eventType = "coding.message.failed", operationId = "a")
        tracker.add(CodingRemoteMode.Coding, "session_a", null)
        assertEquals(RemoteTaskEventAction.Stop, tracker.handle(failure))
        tracker.clearTasks() // The foreground service stopped after the last task.
        val early = failure.copy(operationId = "early")
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handle(early))
        tracker.add(CodingRemoteMode.Coding, "session_a", null)
        // A known end stops nothing, but the history is read again in case the tracked turn is over.
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(early))
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(failure))
        assertTrue(tracker.hasTasks)
        tracker.handleSnapshot(CodingRemoteMode.Coding, "session_a", "late reply", false, "a")
        assertTrue(tracker.hasTasks)
        tracker.handleSnapshot(CodingRemoteMode.Coding, "session_a", "late reply", true)
        assertEquals(RemoteTaskEventAction.Refresh,
            tracker.handleSnapshot(CodingRemoteMode.Coding, "session_a", "late reply", false, "a"))
        assertTrue(tracker.hasTasks)
        assertEquals(RemoteTaskEventAction.Completed, tracker.handle(completedEvent().copy(operationId = "b")))
        tracker.clear() // Signing out or selecting another target revokes monitoring.
        tracker.add(CodingRemoteMode.Coding, "session_a", null)
        assertEquals(RemoteTaskEventAction.Stop, tracker.handle(failure))
    }

    @Test fun aTurnEndedByAnIdleSnapshotCannotStopTheNextTask() {
        val tracker = RemoteTaskTracker()
        val mode = CodingRemoteMode.Coding
        val reply = CodingMessage("answer", CodingMessageRole.Assistant, "部分回复", null, turnId = "a")
        val failure = CodingMessage("failure", CodingMessageRole.System, "额度不足", null, turnId = "a", noticeKind = "quota")
        val compacted = CodingMessage("compacted", CodingMessageRole.System, "上下文已压缩", null, turnId = "a", noticeKind = "compacted")
        val local = CodingMessage("local", CodingMessageRole.System, "已创建分叉", null)
        for (items in listOf(listOf(reply), listOf(reply, failure), listOf(reply, compacted), listOf(reply, failure, local))) {
            tracker.clear()
            tracker.add(mode, "session_a", null)
            val page = CodingMessagePageResult(CodingLoadState.Loaded, items,
                generating = false, latestAssistantMessageId = reply.id)
            assertEquals("a", page.terminalTurnId)
            assertEquals(null, page.copy(items = listOf(reply, compacted.copy(turnId = "b"), local)).terminalTurnId)
            assertEquals(null, page.copy(generating = true).terminalTurnId)
            assertEquals(null, page.copy(generating = null).terminalTurnId)
            assertEquals(null, page.copy(tailConnected = false).terminalTurnId)
            assertEquals(RemoteTaskEventAction.Stop,
                tracker.handleSnapshot(mode, "session_a", page.latestAssistantMessageId, page.generating, page.terminalTurnId))
            tracker.clearTasks()
            tracker.add(mode, "session_a", reply.id)
            val event = completedEvent().copy(eventType = if (failure in items) "coding.message.failed" else "coding.message.completed")
            event.payload.put("turnId", "a")
            assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(event))
            assertTrue(tracker.hasTasks)
            assertEquals(RemoteTaskEventAction.Completed, tracker.handle(completedEvent().copy(operationId = "b")))
        }
    }

    @Test fun queuedMessagesKeepTheTaskThroughIdleHistoryUntilEachTurnEnded() {
        val tracker = RemoteTaskTracker()
        val mode = CodingRemoteMode.Coding
        tracker.add(mode, "session_a", "old")
        tracker.handleSnapshot(mode, "session_a", "old", true)
        tracker.task(mode, "session_a")!!.queued += 2
        repeat(3) { assertEquals(RemoteTaskEventAction.Refresh, tracker.handleSnapshot(mode, "session_a", "first", false)) }
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(completedEvent().copy(operationId = "a")))
        assertEquals(1, tracker.task(mode, "session_a")!!.queued)
        assertEquals(RemoteTaskEventAction.Refresh, tracker.handle(completedEvent().copy(operationId = "b")))
        assertEquals(RemoteTaskEventAction.Completed, tracker.handle(completedEvent().copy(operationId = "c")))
        assertFalse(tracker.hasTasks)
    }

    @Test fun aComputerThatStaysAwayIsAskedLessOften() {
        assertEquals(listOf(5_000L, 5_000L, 10_000L, 20_000L, 40_000L, 60_000L, 60_000L), (0..6).map(::reconnectDelayMillis))
        assertEquals(60_000L, reconnectDelayMillis(Int.MAX_VALUE))
    }

    @Test fun uncertainSendDoesNotMonitorIdleHistoryForever() {
        val tracker = RemoteTaskTracker()
        tracker.add(CodingRemoteMode.Coding, "chat", "old")
        repeat(12) { tracker.handleSnapshot(CodingRemoteMode.Coding, "chat", "old", false) }
        assertFalse(tracker.hasTasks)
    }

    private fun completedEvent(): RemoteEventPayload {
        return RemoteEventPayload(
            requestId = null,
            operationId = null,
            eventType = "coding.message.completed",
            payload = JSONObject().put("sessionId", "session_a"),
        )
    }
}
