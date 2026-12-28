package com.mycodex.mobile.cloud

import com.mycodex.mobile.relay.PendingInteractionRequestedTypes
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.interactionRequestId
import com.mycodex.mobile.relay.nonBlankString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

internal data class CloudNotice(
    val eventId: String, val targetId: String, val sessionId: String, val mode: String, val kind: String,
    val occurredAt: String? = null, val bindingVersion: Int = 0, val sequence: Long = 0,
) {
    val historyKey get() = "$targetId/$eventId"
    val label get() = when (kind) {
        "approval" -> "等待审批"
        "request" -> "收到处理请求"
        "question" -> "等待回答"
        "plan" -> "等待确认执行计划"
        "invite" -> "收到电脑配对邀请"
        else -> "任务已完成"
    }
    fun fresh(now: Instant): Boolean {
        val at = runCatching { java.time.OffsetDateTime.parse(occurredAt).toInstant() }.getOrNull() ?: return false
        return !at.isBefore(now.minusSeconds(900)) && !at.isAfter(now.plusSeconds(300))
    }

    companion object {
        fun read(row: JSONObject) = CloudNotice(row.getString("eventId"), row.getString("targetId"),
            row.getString("sessionId"), row.optString("mode", "coding"), row.getString("kind"),
            row.nonBlankString("occurredAt"), row.optInt("bindingVersion"), row.optLong("sequence"))
    }
}

internal fun RemoteEventPayload.notice(target: String, version: Int): CloudNotice? {
    if (replayed || errorCode != null) return null
    val session = payload.nonBlankString("sessionId") ?: return null
    val kind = when (eventType) {
        "coding.message.completed", "office.message.completed" -> "completed"
        "approval.requested" -> "approval"
        "tool.input.requested" -> "question"
        "plan.execution.requested" -> "plan"
        else -> return null
    }
    val operation = if (eventType in PendingInteractionRequestedTypes) {
        requestId?.takeIf { it.isNotBlank() } ?: interactionRequestId()
    } else operationId?.takeIf { it.isNotBlank() } ?: payload.nonBlankString("turnId")
    if (operation.isNullOrBlank()) return null
    val mode = if (eventType.startsWith("office.") || payload.optString("mode") == "office") "office" else "coding"
    // CloudTaskOutbox.Select constructs a .NET Guid with the first three fields in little-endian order.
    val bytes = MessageDigest.getInstance("SHA-256").digest("$session\n$eventType\n$operation".toByteArray())
    bytes.reverse(0, 4)
    bytes.reverse(4, 6)
    bytes.reverse(6, 8)
    val buffer = ByteBuffer.wrap(bytes)
    return CloudNotice(UUID(buffer.long, buffer.long).toString(), target, session, mode, kind, bindingVersion = version)
}

internal data class NoticeWindow(val bindings: Map<String, Int>, val invites: Set<String>, val events: Set<String>, val floor: Long = 0) {
    fun accepts(event: CloudNotice, current: NoticeWindow) =
        (floor == 0L || event.sequence > floor) && event.historyKey !in events &&
            bindings[event.targetId] != null && bindings[event.targetId] == current.bindings[event.targetId]

    fun encode() = JSONObject().put("bindings", JSONObject(bindings)).put("invites", org.json.JSONArray(invites))
        .put("keys", org.json.JSONArray(events)).put("floor", floor).toString()

    companion object {
        fun read(data: JSONObject): NoticeWindow {
            val bindings = data.getJSONObject("bindings")
            val invites = data.getJSONArray("invites")
            val keys = data.optJSONArray("keys")
            val events = keys ?: data.getJSONArray("events")
            return NoticeWindow(bindings.keys().asSequence().associateWith(bindings::getInt),
                (0 until invites.length()).mapTo(mutableSetOf(), invites::getString),
                (0 until events.length()).mapTo(mutableSetOf()) { keys?.getString(it) ?: CloudNotice.read(events.getJSONObject(it)).historyKey },
                if (keys == null && events.length() == 50) events.getJSONObject(49).getLong("sequence") else data.optLong("floor"))
        }
    }
}
