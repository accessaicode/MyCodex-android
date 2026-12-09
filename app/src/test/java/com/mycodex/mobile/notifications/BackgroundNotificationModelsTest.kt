package com.mycodex.mobile.notifications

import com.mycodex.mobile.relay.RemoteEventPayload
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackgroundNotificationModelsTest {
    private val enabled = BackgroundNotificationSettings(enabled = true)
    private fun event(type: String, session: String = "s1") = RemoteEventPayload("r1", "t1", type, JSONObject()
        .put("sessionId", session).put("requestId", "r1").put("turnId", "t1")
        .put("title", "SECRET PROJECT").put("questionText", "SECRET QUESTION").put("content", "SECRET CODE"))

    @Test fun inputsPlansApprovalsAndCompletionsUseOnlyFixedText() {
        for (type in listOf("approval.requested", "tool.input.requested", "plan.execution.requested", "coding.message.completed", "office.message.completed")) {
            val notice = taskNotification(event(type), enabled, emptySet())!!
            assertFalse(notice.title.contains("SECRET"))
            assertFalse(notice.key("host").contains("SECRET"))
            assertEquals("s1", notice.sessionId)
        }
        assertEquals("Office", taskNotification(event("office.message.completed"), enabled, emptySet())!!.mode)
    }

    @Test fun disabledAndUnselectedEventsNeverNotify() {
        assertNull(taskNotification(event("tool.input.requested"), enabled.copy(enabled = false), emptySet()))
        assertNull(taskNotification(event("tool.input.requested"), enabled.copy(requests = false), emptySet()))
        assertNull(taskNotification(event("coding.message.completed"), enabled.copy(completed = false), emptySet()))
        assertNull(taskNotification(event("coding.session.updated"), enabled, emptySet()))
        assertNull(taskNotification(event("coding.message.completed", "other"), enabled.copy(allSessions = false), setOf("s1")))
        assertNotNull(taskNotification(event("coding.message.completed"), enabled.copy(allSessions = false), setOf("s1")))
    }

    @Test fun replayIdentityIsStableAndSeparatedByHostAndSession() {
        val original = taskNotification(event("coding.message.completed"), enabled, emptySet())!!
        val replay = taskNotification(event("coding.message.completed"), enabled, emptySet())!!
        assertEquals(original.key("host-a"), replay.key("host-a"))
        assertNotEquals(original.key("host-a"), original.key("host-b"))
        assertNotEquals(original.key("host-a"), original.copy(sessionId = "other").key("host-a"))
    }

    @Test fun invalidOrFailedEventsCannotClaimCompletion() {
        assertNull(taskNotification(event("coding.message.completed").copy(errorCode = "failed"), enabled, emptySet()))
        assertNull(taskNotification(event("coding.message.completed", ""), enabled, emptySet()))
        assertNull(taskNotification(RemoteEventPayload(null, null, "coding.message.completed", JSONObject().put("sessionId", "s1")), enabled, emptySet()))
    }

    @Test fun reconnectSnapshotDoesNotClaimSuccessfulCompletion() {
        val recovered = event("coding.message.completed")
        recovered.payload.put("recoveredState", true)
        assertEquals("任务已结束", taskNotification(recovered, enabled, emptySet())!!.title)
    }
}
