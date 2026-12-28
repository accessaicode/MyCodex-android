package com.mycodex.mobile.coding

import org.json.JSONObject

data class RemoteApprovalRequest(
    val requestId: String,
    val sessionId: String?,
    val title: String,
    val questionText: String,
    val summaryText: String?,
    val detailsText: String?,
    val canApproveForSession: Boolean,
    val decisions: List<RemoteApprovalDecisionOption>,
) {
    /**
     * The summary when it adds something: hosts repeat it as the question or as the first paragraph of the details.
     * Only whole lines count as repeated, so nothing is left out that the details do not show in full.
     */
    val distinctSummaryText: String?
        get() = summaryText?.takeUnless { summary ->
            summary.trim() == questionText.trim() || detailsText.orEmpty().containsLines(summary)
        }
}

private fun String.containsLines(text: String): Boolean {
    val lines = lines().map(String::trim)
    val wanted = text.trim().lines().map(String::trim)
    return wanted.any(String::isNotEmpty) && lines.windowed(wanted.size).any { it == wanted }
}

data class RemoteApprovalDecisionOption(
    val decision: RemoteApprovalDecision,
    val label: String,
    val enabled: Boolean,
)

enum class RemoteApprovalDecision(val wireValue: String) {
    AllowOnce("allow_once"),
    AllowForSession("allow_for_session"),
    Decline("decline"),
}

enum class RemoteApprovalResponseState {
    Completed,
    Unavailable,
    Error,
}

data class RemoteApprovalResponseResult(
    val state: RemoteApprovalResponseState,
    val completed: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

fun JSONObject.toRemoteApprovalRequest(): RemoteApprovalRequest {
    val decisionsJson = optJSONArray("decisions")
    val decisions = buildList {
        if (decisionsJson != null) {
            for (index in 0 until decisionsJson.length()) {
                val item = decisionsJson.optJSONObject(index) ?: continue
                val decision = item.optString("id").toRemoteApprovalDecision() ?: continue
                add(
                    RemoteApprovalDecisionOption(
                        decision = decision,
                        label = item.optionalString("label") ?: decision.defaultLabel(),
                        enabled = item.optBoolean("enabled", true),
                    ),
                )
            }
        }
    }.ifEmpty {
        if (has("decisions")) emptyList() else listOf(
            RemoteApprovalDecisionOption(RemoteApprovalDecision.AllowOnce, "允许一次", true),
            RemoteApprovalDecisionOption(RemoteApprovalDecision.Decline, "拒绝", true),
        )
    }

    return RemoteApprovalRequest(
        requestId = optionalString("requestId").orEmpty(),
        sessionId = optionalString("sessionId"),
        title = optionalString("title") ?: "审批请求",
        questionText = optionalString("questionText") ?: optionalString("summaryText") ?: "允许此请求？",
        summaryText = optionalString("summaryText"),
        detailsText = optionalString("detailsText"),
        canApproveForSession = optBoolean("canApproveForSession", false),
        decisions = decisions,
    )
}

private fun String.toRemoteApprovalDecision(): RemoteApprovalDecision? {
    return when (trim().lowercase()) {
        "allow_once", "allowonce" -> RemoteApprovalDecision.AllowOnce
        "allow_for_session", "allowforsession" -> RemoteApprovalDecision.AllowForSession
        "decline" -> RemoteApprovalDecision.Decline
        else -> null
    }
}

private fun RemoteApprovalDecision.defaultLabel(): String {
    return when (this) {
        RemoteApprovalDecision.AllowOnce -> "允许一次"
        RemoteApprovalDecision.AllowForSession -> "允许本会话"
        RemoteApprovalDecision.Decline -> "拒绝"
    }
}
