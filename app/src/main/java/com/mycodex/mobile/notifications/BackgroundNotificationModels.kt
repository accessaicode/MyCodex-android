package com.mycodex.mobile.notifications

import com.mycodex.mobile.relay.RemoteEventPayload

internal data class BackgroundNotificationSettings(
    val enabled: Boolean = false,
    val requests: Boolean = true,
    val completed: Boolean = true,
    val allSessions: Boolean = true,
)

internal data class TaskNotification(
    val eventType: String,
    val sessionId: String,
    val identity: String,
    val title: String,
    val mode: String?,
    val request: Boolean,
) {
    fun key(hostId: String): String = org.json.JSONArray(
        listOf(hostId, eventType, if (request) "" else sessionId, identity),
    ).toString()
}

internal fun taskNotification(
    event: RemoteEventPayload,
    settings: BackgroundNotificationSettings,
    selectedSessions: Set<String>,
): TaskNotification? {
    if (!settings.enabled || event.errorCode != null) return null
    if (suppressGoalTurnNotification(event)) return null
    val goalTitle = goalNotificationTitle(event)
    val request = event.eventType in setOf("approval.requested", "tool.input.requested", "plan.execution.requested")
    val mode = when (event.eventType) {
        "coding.message.completed" -> "Coding"
        "office.message.completed" -> "Office"
        "coding.goal.updated" -> if (goalTitle != null) "Coding" else null
        "office.goal.updated" -> if (goalTitle != null) "Office" else null
        else -> null
    }
    if ((!request && mode == null) || (request && !settings.requests) || (!request && !settings.completed)) return null
    val session = event.payload.optString("sessionId").takeUnless { it.isBlank() || it == "null" } ?: return null
    if (!settings.allSessions && session !in selectedSessions) return null
    val identity = (if (goalTitle != null) event.payload.optString("goalEventId") else if (request) event.payload.optString("requestId") else event.payload.optString("turnId"))
        .takeUnless { it.isBlank() || it == "null" }
        ?: (if (request) event.requestId else event.operationId)?.takeIf(String::isNotBlank)
        ?: event.payload.optString("messageId").takeUnless { it.isBlank() || it == "null" }
        ?: return null
    val title = goalTitle ?: when (event.eventType) {
        "approval.requested" -> "需要你的审批"
        "tool.input.requested" -> "需要你的回答"
        "plan.execution.requested" -> "计划待确认"
        else -> when {
            event.payload.optBoolean("recoveredState") -> "任务已结束"
            event.payload.optBoolean("isSubAgent") -> "子代理任务已完成"
            else -> "任务已完成"
        }
    }
    return TaskNotification(event.eventType, session, identity, title, mode, request)
}

internal data class NotificationDestination(
    val hostId: String?,
    val sessionId: String?,
    val mode: String?,
    val test: Boolean = false,
)
