package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

internal data class SessionGoal(
    val objective: String,
    val status: String,
    val tokenBudget: Long?,
    val tokensUsed: Long?,
    val timeUsedSeconds: Long?,
)

internal data class SessionInsights(
    val sessionId: String,
    val lines: List<String>,
    val goal: SessionGoal?,
    val goalVersion: String,
    val goalSupported: Boolean,
    val canManageGoal: Boolean,
    val goalNotification: JSONObject?,
)

internal data class SessionInsightsResult(
    val data: SessionInsights? = null,
    val error: String? = null,
    val goalSaved: Boolean = false,
    val started: Boolean = false,
    val cleared: Boolean = false,
)

internal class SessionInsightsRepository(private val gateway: RemoteCommandGateway?, private val mode: CodingRemoteMode) {
    suspend fun load(sessionId: String, goal: Boolean): SessionInsightsResult = execute(RemoteCommandPayload(
        commandType = mode.command(if (goal) "session.goal.get" else "session.statistics.get"),
        payload = JSONObject().put("sessionId", sessionId), timeoutMillis = 30_000L, keepConnectionOnTimeout = true,
    ))

    fun mutation(sessionId: String, version: String, clear: Boolean, objective: String = "", budget: Long? = null): RemoteCommandPayload = RemoteCommandPayload(
        commandType = mode.command(if (clear) "session.goal.clear" else "session.goal.set"),
        payload = JSONObject().put("sessionId", sessionId).put("expectedGoalVersion", version)
            .put("objective", objective).put("tokenBudget", budget ?: JSONObject.NULL),
        timeoutMillis = 60_000L, keepConnectionOnTimeout = true,
    )

    suspend fun execute(command: RemoteCommandPayload): SessionInsightsResult {
        val response = gateway?.sendCommand(command) ?: return SessionInsightsResult(error = "unavailable")
        response.errorCode?.let { return SessionInsightsResult(error = it) }
        if (response.eventType != command.commandType + ".result") return SessionInsightsResult(error = "invalid_response")
        return try {
            val parsed = parseSessionInsights(response.payload)
            require(parsed.sessionId == command.payload.getString("sessionId"))
            SessionInsightsResult(parsed, goalSaved = response.payload.optBoolean("goalSaved"),
                started = response.payload.optBoolean("started"), cleared = response.payload.optBoolean("cleared"))
        } catch (_: IllegalArgumentException) { SessionInsightsResult(error = "invalid_response") }
        catch (_: org.json.JSONException) { SessionInsightsResult(error = "invalid_response") }
    }
}

internal fun parseSessionInsights(json: JSONObject): SessionInsights {
    val goal = json.optJSONObject("goal")?.let {
        SessionGoal(it.boundedText("objective", 4000) ?: throw IllegalArgumentException("Missing objective"), it.boundedText("status", 64).orEmpty(),
            it.count("tokenBudget"), it.count("tokensUsed"), it.count("timeUsedSeconds"))
    }
    val lines = buildList {
        val title = json.boundedText("title", Int.MAX_VALUE)?.take(4096)?.dropLastWhile { it.isHighSurrogate() }
        add("标题：" + (title ?: "暂无数据"))
        for ((key, label) in listOf("threadId" to "线程", "modelId" to "模型", "reasoningEffort" to "推理强度"))
            add("$label：${json.boundedText(key, 4096) ?: "暂无数据"}")
        for ((key, label) in listOf("createdAt" to "创建时间", "lastActiveAt" to "最后活动", "queriedAt" to "读取时间")) {
            val value = json.boundedText(key, 80)
            val display = value?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) }.getOrDefault(it) }
            add("$label：${display ?: "暂无数据"}")
        }
        for ((key, label) in listOf(
            "contextWindow" to "上下文窗口", "totalTokens" to "累计 Token", "inputTokens" to "输入 Token",
            "cachedInputTokens" to "缓存输入 Token", "outputTokens" to "输出 Token", "reasoningOutputTokens" to "推理输出 Token",
            "lastTotalTokens" to "最近一轮总 Token", "lastInputTokens" to "最近一轮输入 Token",
            "lastCachedInputTokens" to "最近一轮缓存输入 Token", "lastOutputTokens" to "最近一轮输出 Token",
            "lastReasoningOutputTokens" to "最近一轮推理输出 Token",
        )) add("$label：${formatInsightCount(json.count(key))}")
        addAll(goalDetailLines(goal))
    }
    return SessionInsights(json.boundedText("sessionId", 512) ?: throw IllegalArgumentException("sessionId"), lines, goal,
        json.boundedText("goalVersion", 256) ?: throw IllegalArgumentException("goalVersion"),
        json.optBoolean("goalSupported"), json.optBoolean("canManageGoal"), json.optJSONObject("goalNotification"))
}

internal fun goalDetailLines(goal: SessionGoal?): List<String> = if (goal == null) listOf("尚未设置目标") else listOf(
    "目标：${goal.objective}", "状态：${goalStatusText(goal.status)}", "已用 Token：${formatInsightCount(goal.tokensUsed)}",
    "Token 预算：${goal.tokenBudget?.let(::formatInsightCount) ?: "未指定"}",
    "耗时：${goal.timeUsedSeconds?.let { "${it / 3600} 小时 ${it % 3600 / 60} 分 ${it % 60} 秒" } ?: "暂无数据"}",
)

internal fun goalStatusText(status: String): String = when (status.lowercase().replace("_", "").replace("-", "")) {
    "active" -> "进行中"
    "paused" -> "已暂停"
    "complete", "completed" -> "已完成"
    "budgetlimited" -> "预算已用尽"
    "blocked" -> "遇到阻塞"
    "failed" -> "执行失败"
    else -> status.ifBlank { "暂无数据" }
}

internal fun parseGoalBudget(text: String): Long? {
    if (text.isBlank()) return null
    require(text.trim().length <= 32 && text.trim().matches(Regex("[0-9]*(\\.[0-9]+)?"))) { "预算请输入普通小数" }
    val units = text.trim().toBigDecimalOrNull() ?: throw IllegalArgumentException("预算请输入数字")
    require(units > BigDecimal.ZERO && units <= BigDecimal(1000)) { "预算必须大于 0 且不超过 1000 万 Token" }
    return units.multiply(BigDecimal(10000)).setScale(0, RoundingMode.CEILING).longValueExact()
}

internal fun formatGoalBudget(tokens: Long?): String = tokens?.toBigDecimal()?.divide(BigDecimal(10000))?.stripTrailingZeros()?.toPlainString().orEmpty()
private fun formatInsightCount(value: Long?): String = value?.let { NumberFormat.getIntegerInstance().format(it) } ?: "暂无数据"
private fun JSONObject.count(key: String): Long? {
    if (!has(key) || isNull(key)) return null
    val value = opt(key)
    require(value is Number || value is String)
    return value.toString().toLongOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException(key)
}
private fun JSONObject.boundedText(key: String, maximum: Int): String? {
    if (!has(key) || isNull(key)) return null
    val value = opt(key)
    require(value is String && value.length <= maximum)
    return value.takeIf { it.isNotBlank() }
}

internal fun insightsError(code: String?): String = when (code) {
    "unsupported_command" -> "请更新电脑端 MyCodex 后重试。"
    "goal_not_supported" -> "电脑当前运行时不支持目标模式，请在电脑上检查运行时。"
    "session_busy" -> "会话正在执行或压缩，请停止后再修改目标。"
    "goal_changed" -> "目标已在电脑或其他设备上改变，请刷新后重新确认。"
    "goal_not_confirmed" -> "电脑未能确认目标，未启动任务。请刷新后核对目标内容。"
    "invalid_goal" -> "目标需为 6 至 4000 个字符，预算需为有效正数。"
    "request_timeout" -> "请求超时，请刷新查看。"
    "operation_id_required" -> "请更新手机端 MyCodex 后重试。"
    "operation_expired", "operation_conflict", "operation_outcome_unknown" -> "操作结果未确认，请查看会话后再决定是否继续。"
    "session_not_found" -> "这条会话已不存在，请返回会话列表刷新。"
    "workspace_not_found" -> "工作区当前不可用。"
    "unavailable" -> "电脑连接不可用，请连接后重试。"
    else -> "读取或操作失败，请检查电脑连接后重试。"
}
