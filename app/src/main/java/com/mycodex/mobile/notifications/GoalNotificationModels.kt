package com.mycodex.mobile.notifications

import com.mycodex.mobile.relay.RemoteEventPayload

internal fun goalNotificationTitle(event: RemoteEventPayload): String? {
    if (event.eventType !in setOf("coding.goal.updated", "office.goal.updated")) return null
    if (event.payload.optString("goalEventId").isBlank()) return null
    return when (event.payload.optString("goalStatus").lowercase().replace("_", "").replace("-", "")) {
        "complete", "completed" -> "目标已完成"
        "budgetlimited" -> "目标预算已用尽"
        "blocked" -> "目标遇到阻塞"
        "failed" -> "目标执行失败"
        else -> null
    }
}

internal fun suppressGoalTurnNotification(event: RemoteEventPayload): Boolean =
    event.payload.optBoolean("goalManaged") && event.eventType in setOf("coding.message.completed", "office.message.completed")
