package com.mycodex.mobile.cloud

import com.mycodex.mobile.relay.RemoteEventPayload
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NoticeEventsTest {
    private val event = RemoteEventPayload("req_1", "turn_1", "coding.message.completed",
        JSONObject().put("sessionId", "session_a"))
    private val completed = event.notice("target", 3)!!

    @Test fun relayUsesTheWindowsOutboxGuidIncludingItsByteOrder() {
        assertEquals("2a05c163-955e-e06c-01b8-8f9700bed5cd", completed.eventId)
        val office = event.copy(eventType = "office.message.completed").notice("target", 3)!!
        assertEquals("a1c3d4f3-0284-c763-e062-567eaead925c", office.eventId)
        assertEquals("office", office.mode)
        val question = event.copy(eventType = "tool.input.requested").notice("target", 3)!!
        assertEquals("f1bd1579-c082-d47d-8fbc-5bb1252b9981", question.eventId)
        assertEquals("question", question.kind)
        assertEquals("plan", event.copy(eventType = "plan.execution.requested").notice("target", 3)?.kind)
        assertEquals("approval", event.copy(eventType = "approval.requested").notice("target", 3)?.kind)
    }

    @Test fun failuresReplayAndPartialMessagesNeverBecomeNotices() {
        for (type in listOf("coding.message.failed", "coding.session.updated", "office.message.delta", "approval.completed"))
            assertNull(event.copy(eventType = type).notice("target", 3))
        assertNull(event.copy(operationId = null).notice("target", 3))
        assertNull(event.copy(eventType = "approval.requested", replayed = true).notice("target", 3))
    }

    @Test fun reconnectFindsOutOfOrderChangesAndReauthorizationOnlyRebaselines() {
        val last = NoticeWindow(mapOf("target" to 3), setOf("invite"), setOf("target/other"))
        val current = last.copy(events = last.events + completed.historyKey)
        assertEquals(current, NoticeWindow.read(JSONObject(current.encode())))
        assertTrue(last.accepts(completed, current))
        assertFalse(current.accepts(completed, current))
        assertFalse(last.copy(bindings = emptyMap()).accepts(completed, current))
        assertFalse(last.accepts(completed, current.copy(bindings = mapOf("target" to 4))))
        assertFalse(last.accepts(completed, current.copy(bindings = emptyMap())))
        val limited = last.copy(floor = 50)
        assertFalse(limited.accepts(completed.copy(sequence = 49), current))
        assertTrue(limited.accepts(completed.copy(sequence = 51), current))
        val now = Instant.parse("2026-12-19T13:00:00Z")
        assertTrue(completed.copy(occurredAt = "2026-12-19T20:59:00+08:00").fresh(now))
        assertFalse(completed.copy(occurredAt = "2026-12-18T13:00:00Z").fresh(now))
    }
}
