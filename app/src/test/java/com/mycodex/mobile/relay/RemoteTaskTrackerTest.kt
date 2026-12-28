package com.mycodex.mobile.relay

import com.mycodex.mobile.coding.CodingRemoteMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(0, task.queued)
        tracker.handleSnapshot(mode, "session_a", "reply", true)
        assertEquals(RemoteTaskEventAction.Ignore, tracker.handle(failure.copy(operationId = null,
            payload = JSONObject().put("sessionId", "session_a").put("turnId", "a"))))
        assertTrue(tracker.hasTasks)
        assertEquals(RemoteTaskEventAction.Completed, tracker.handle(completedEvent().copy(operationId = "b")))
        assertFalse(tracker.hasTasks)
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
