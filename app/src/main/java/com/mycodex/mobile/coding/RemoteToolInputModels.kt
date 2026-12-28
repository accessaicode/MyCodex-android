package com.mycodex.mobile.coding

import org.json.JSONObject

data class RemoteToolInputRequest(
    val requestId: String,
    val sessionId: String?,
    val title: String,
    val headerText: String?,
    val detailsText: String?,
    val questions: List<RemoteToolInputQuestion>,
    /** Windows pending questions asked inside a reply; ignoring one only dismisses it on both devices. */
    val isAsync: Boolean = false,
) {
    val dismissActionLabel: String
        get() = if (isAsync) "忽略" else "取消"
}

data class RemoteToolInputQuestion(
    val id: String,
    val header: String?,
    val question: String,
    val description: String?,
    val isOther: Boolean,
    val isSecret: Boolean,
    val options: List<RemoteToolInputOption>,
)

data class RemoteToolInputOption(
    val label: String,
    val value: String,
    val description: String?,
)

enum class RemoteToolInputResponseState {
    Completed,
    Canceled,
    Unavailable,
    Error,
}

data class RemoteToolInputResponseResult(
    val state: RemoteToolInputResponseState,
    val completed: Boolean = false,
    val canceled: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

fun JSONObject.toRemoteToolInputRequest(): RemoteToolInputRequest {
    val questionsJson = optJSONArray("questions")
    val questions = buildList {
        if (questionsJson != null) {
            for (index in 0 until questionsJson.length()) {
                val item = questionsJson.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                if (id.isBlank()) {
                    continue
                }

                add(
                    RemoteToolInputQuestion(
                        id = id,
                        header = item.optionalString("header"),
                        question = item.optionalString("question") ?: item.optionalString("header") ?: "请输入",
                        description = item.optionalString("description"),
                        isOther = item.optBoolean("isOther", false),
                        isSecret = item.optBoolean("isSecret", false),
                        options = item.optJSONArray("options").toRemoteToolInputOptions(),
                    ),
                )
            }
        }
    }

    return RemoteToolInputRequest(
        requestId = optString("requestId").trim(),
        sessionId = optionalString("sessionId"),
        title = (opt("title") as? String)?.takeIf { it.isNotBlank() }
            ?: if (optString("kind") == "async") "待回答问题" else "计划模式",
        headerText = optionalString("headerText"),
        detailsText = optionalString("detailsText"),
        questions = questions,
        isAsync = optString("kind") == "async",
    )
}

private fun org.json.JSONArray?.toRemoteToolInputOptions(): List<RemoteToolInputOption> {
    if (this == null) {
        return emptyList()
    }

    return buildList {
        for (index in 0 until length()) {
            val item = optJSONObject(index) ?: continue
            val value = (item.optionalString("value") ?: item.optionalString("label")).orEmpty().trim()
            val label = (item.optionalString("label") ?: value).trim()
            if (label.isBlank() && value.isBlank()) {
                continue
            }

            add(RemoteToolInputOption(label.ifBlank { value }, value.ifBlank { label }, item.optionalString("description")))
        }
    }
}
