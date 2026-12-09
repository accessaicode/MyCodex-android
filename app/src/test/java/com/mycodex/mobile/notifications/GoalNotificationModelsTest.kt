package com.mycodex.mobile.notifications

import com.mycodex.mobile.coding.CodingRemoteMode
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.RemoteTaskEventAction
import com.mycodex.mobile.relay.RemoteTaskTracker
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoalNotificationModelsTest {
    private val settings = BackgroundNotificationSettings(enabled = true)

    @Test fun intermediateRoundsAreSilentAndRemainTrackedUntilGoalFinishes() {
        for (mode in CodingRemoteMode.entries) {
            val tracker = RemoteTaskTracker()
            tracker.observeRunning(mode, "s")
            val round = RemoteEventPayload(null, "turn", mode.event("message.completed"), JSONObject().put("sessionId", "s").put("goalManaged", true))
            assertNull(taskNotification(round, settings, emptySet()))
            assertNull(NotificationSoundEventPolicy.cueFor(round, NotificationSoundSettings()))
            assertEquals(RemoteTaskEventAction.Ignore, tracker.handle(round))
            assertTrue(tracker.hasTasks)
            val terminal = event(mode, "complete")
            assertEquals("目标已完成", taskNotification(terminal, settings, emptySet())?.title)
            assertEquals(RemoteTaskEventAction.Vibrate, tracker.handle(terminal))
            assertFalse(tracker.hasTasks)
        }
    }

    @Test fun onlyTerminalGoalStatesNotifyAndReplayHasSameIdentity() {
        val expected = mapOf("complete" to "目标已完成", "budget_limited" to "目标预算已用尽", "blocked" to "目标遇到阻塞", "failed" to "目标执行失败")
        expected.forEach { (status, title) ->
            val value = event(CodingRemoteMode.Office, status)
            val notice = taskNotification(value, settings, emptySet())!!
            assertEquals(title, notice.title)
            assertEquals("Office", notice.mode)
            val duplicate = value.copy(requestId = "reconnected")
            assertEquals(notice.key("host"), taskNotification(duplicate, settings, emptySet())!!.key("host"))
            val dedupe = NotificationSoundEventDeduplicator()
            assertTrue(dedupe.shouldPlay(value))
            assertFalse(dedupe.shouldPlay(duplicate))
        }
        listOf("active", "paused", "cleared", "unknown").forEach { assertNull(taskNotification(event(CodingRemoteMode.Coding, it), settings, emptySet())) }
    }

    @Test fun requestsNormalRoundsAndNotificationScopeKeepExistingBehavior() {
        val request = RemoteEventPayload("approval", null, "approval.requested", JSONObject().put("sessionId", "s").put("requestId", "approval").put("goalManaged", true))
        assertEquals("需要你的审批", taskNotification(request, settings, emptySet())?.title)
        val normal = RemoteEventPayload(null, "turn", "coding.message.completed", JSONObject().put("sessionId", "s").put("turnId", "turn"))
        assertEquals("任务已完成", taskNotification(normal, settings, emptySet())?.title)
        assertNull(taskNotification(event(CodingRemoteMode.Coding, "complete"), settings.copy(allSessions = false), setOf("other")))
    }

    private fun event(mode: CodingRemoteMode, status: String) = RemoteEventPayload(null, "goal-$status", mode.event("goal.updated"),
        JSONObject().put("sessionId", "s").put("goalStatus", status).put("goalEventId", "goal-$status"))
}
