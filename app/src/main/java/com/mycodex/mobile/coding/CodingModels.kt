package com.mycodex.mobile.coding

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

enum class CodingLoadState {
    Loaded,
    Unavailable,
    Error,
}

data class CodingListResult<T>(
    val state: CodingLoadState,
    val items: List<T> = emptyList(),
    val errorCode: String? = null,
    val generating: Boolean? = null,
)

enum class CodingRemoteMode(
    val commandPrefix: String,
    val eventPrefix: String,
    val workspaceLabel: String,
    val sessionLabel: String,
    val supportsWorkspaceOperations: Boolean,
    val supportsThreadOperations: Boolean,
    val supportsSubAgents: Boolean,
    val supportsCompact: Boolean,
) {
    Coding(
        commandPrefix = "coding",
        eventPrefix = "coding",
        workspaceLabel = "项目",
        sessionLabel = "会话",
        supportsWorkspaceOperations = true,
        supportsThreadOperations = true,
        supportsSubAgents = true,
        supportsCompact = true,
    ),
    Office(
        commandPrefix = "office",
        eventPrefix = "office",
        workspaceLabel = "办公",
        sessionLabel = "会话",
        supportsWorkspaceOperations = false,
        supportsThreadOperations = false,
        supportsSubAgents = false,
        supportsCompact = false,
    );

    fun command(name: String): String = "$commandPrefix.$name"

    fun event(name: String): String = "$eventPrefix.$name"
}

enum class CodingSendState {
    Accepted,
    Unavailable,
    Error,
}

data class CodingSendResult(
    val state: CodingSendState,
    val errorCode: String? = null,
    val dispatchMode: String? = null,
) {
    val accepted: Boolean
        get() = state == CodingSendState.Accepted
}

enum class CodingWorkspaceOperationState {
    Completed,
    Unavailable,
    Error,
}

data class CodingWorkspaceOperationResult(
    val state: CodingWorkspaceOperationState,
    val workspaceId: String? = null,
    val action: String? = null,
    val deleteLocalHistory: Boolean = false,
    val processedCount: Int = 0,
    val removed: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

enum class CodingSessionOperationState {
    Completed,
    Unavailable,
    Error,
}

data class CodingSessionOperationResult(
    val state: CodingSessionOperationState,
    val sessionId: String? = null,
    val workspaceId: String? = null,
    val action: String? = null,
    val deleteLocalHistory: Boolean = false,
    val processedCount: Int = 0,
    val removed: Boolean = false,
    val updated: Boolean = false,
    val title: String? = null,
    val statusText: String? = null,
    val errorCode: String? = null,
)

data class CodingSessionThreadOperationResult(
    val state: CodingSessionOperationState,
    val sessionId: String? = null,
    val workspaceId: String? = null,
    val action: String? = null,
    val mode: String? = null,
    val turnId: String? = null,
    val accepted: Boolean = false,
    val createdSession: CodingSession? = null,
    val switchToCreatedSession: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

enum class CodingStopState {
    Completed,
    Unavailable,
    Error,
}

data class CodingStopResult(
    val state: CodingStopState,
    val stopped: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

enum class CodingSessionCreateState {
    Created,
    Unavailable,
    Error,
}

data class CodingSessionCreateResult(
    val state: CodingSessionCreateState,
    val session: CodingSession? = null,
    val errorCode: String? = null,
)

enum class CodingSessionSettingsState {
    Loaded,
    Unavailable,
    Error,
}

data class CodingSessionSettingsResult(
    val state: CodingSessionSettingsState,
    val settings: CodingSessionSettings? = null,
    val errorCode: String? = null,
)

enum class CodingSessionSettingsUpdateState {
    Completed,
    Unavailable,
    Error,
}

data class CodingSessionSettingsUpdateResult(
    val state: CodingSessionSettingsUpdateState,
    val sessionId: String? = null,
    val workspaceId: String? = null,
    val updated: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

enum class CodingAttachmentCatalogState {
    Loaded,
    Unavailable,
    Error,
}

data class CodingAttachmentCatalogResult(
    val state: CodingAttachmentCatalogState,
    val items: List<CodingInputAttachment> = emptyList(),
    val errorCode: String? = null,
)

enum class CodingAttachmentKind {
    Plugin,
    Skill,
}

fun CodingAttachmentKind.displayText(): String {
    return when (this) {
        CodingAttachmentKind.Plugin -> "插件"
        CodingAttachmentKind.Skill -> "技能"
    }
}

data class CodingInputAttachment(
    val kind: CodingAttachmentKind,
    val type: String,
    val name: String?,
    val displayName: String,
    val path: String,
    val enabled: Boolean = false,
    val installed: Boolean = true,
    val sourceText: String? = null,
    val scope: String? = null,
    val summary: String? = null,
)

data class CodingSessionSettingsUpdate(
    val sessionId: String,
    val modelId: String? = null,
    val reasoningEffort: String? = null,
    val approvalMode: CodingApprovalMode? = null,
    val updateModelSettings: Boolean = true,
    val isPlanModeEnabled: Boolean? = null,
)

data class CodingSessionSettings(
    val sessionId: String,
    val workspaceId: String?,
    val modelId: String?,
    val reasoningEffort: String?,
    val approvalMode: CodingApprovalMode?,
    val isPlanModeEnabled: Boolean,
    val effectiveModelId: String?,
    val effectiveReasoningEffort: String?,
    val effectiveApprovalMode: CodingApprovalMode?,
    val defaultModelId: String?,
    val defaultReasoningEffort: String?,
    val defaultApprovalMode: CodingApprovalMode?,
    val availableModels: List<CodingModelOption>,
)

data class CodingModelOption(
    val modelId: String,
    val displayName: String,
    val defaultReasoningEffort: String?,
    val reasoningEfforts: List<String>,
)

enum class CodingApprovalMode {
    ReadOnly,
    Auto,
    Custom,
    FullAccess,
}

data class TurnNotice(val id: String?, val turnId: String?, val kind: String, val text: String) {
    /**
     * The history shows this notice, or what came after it. [generating] is what the current end of the conversation
     * says: a retry is over once nothing runs, and a notice without a kind once another turn runs.
     */
    fun coveredBy(messages: List<CodingMessage>, generating: Boolean? = null): Boolean {
        if (kind == "retrying" && generating == false) return true
        if (kind == "legacy" && generating == true && turnId != null) {
            val latest = messages.lastOrNull { it.turnId != null }?.turnId
            if (latest != null && latest != turnId) return true
        }
        return messages.any {
            it.id == id || (kind == "retrying" && turnId != null && it.turnId == turnId && it.endsTurn())
        }
    }
}

internal fun CodingMessage.endsTurn() = role == CodingMessageRole.System &&
    noticeKind != null && noticeKind != "compacted" && noticeKind != "retrying" && turnNoticeText(noticeKind) != null

data class CodingConversationState(
    val loadState: CodingLoadState = CodingLoadState.Unavailable,
    val messages: List<CodingMessage> = emptyList(),
    val loading: Boolean = false,
    val sending: Boolean = false,
    val generating: Boolean = false,
    val stopping: Boolean = false,
    val hasNewMessagesAwayFromBottom: Boolean = false,
    val hasOlder: Boolean = false,
    val hasNewer: Boolean = false,
    val loadingOlder: Boolean = false,
    val loadingNewer: Boolean = false,
    val tailConnected: Boolean = true,
    val latestAssistantMessageId: String? = null,
    val pagingSupported: Boolean = false,
    val pendingPagingViewportRestore: CodingPagingViewportRestore? = null,
    val pagingViewportRestoreGeneration: Long = 0L,
    val restoreFocusMessageId: String? = null,
    val restoreFocusGeneration: Long = 0L,
    val scrollToLatestGeneration: Long = 0L,
    val needsRetryLatest: Boolean = false,
    val composerStatusText: String? = null,
    val turnNotice: TurnNotice? = null,
    /** Why the last history load failed while messages are already shown (paging, refresh or going to the latest). */
    val historyErrorText: String? = null,
    val errorCode: String? = null,
)

data class CodingPagingViewportAnchor(
    val messageId: String,
    val scrollOffset: Int,
)

data class CodingPagingViewportRestore(
    val messageId: String,
    val scrollOffset: Int,
    val generation: Long,
)

data class CodingWorkspace(
    val id: String,
    val name: String,
    val path: String,
    val lastSessionId: String?,
)

data class CodingSession(
    val id: String,
    val workspaceId: String,
    val title: String,
    val createdAt: String?,
    val updatedAt: String?,
    val branchKind: CodingSessionBranchKind = CodingSessionBranchKind.Mainline,
    val subAgentCount: Int = 0,
    val subAgents: List<CodingSession> = emptyList(),
    val subAgentName: String? = null,
    val subAgentRole: String? = null,
)

enum class CodingSessionBranchKind {
    Mainline,
    Fork,
    Review,
}

data class CodingMessage(
    val id: String,
    val role: CodingMessageRole,
    val content: String,
    val createdAt: String?,
    val threadId: String? = null,
    val turnId: String? = null,
    val turnIndex: Int = 0,
    val turnCount: Int = 0,
    val turnPreview: String? = null,
    val actions: CodingMessageActions = CodingMessageActions(copy = content.isNotBlank()),
    val operationPreview: CodingMessageOperationPreview = CodingMessageOperationPreview(),
    val contentTruncated: Boolean = false,
    val contentUtf8ByteCount: Long = content.toByteArray(Charsets.UTF_8).size.toLong(),
    val contentVersion: String? = null,
    val noticeKind: String? = null,
)

enum class RemoteHostCapabilityState { Unknown, Supported, Legacy }

data class CodingMessagePageResult(
    val state: CodingLoadState,
    val items: List<CodingMessage> = emptyList(),
    val errorCode: String? = null,
    val generating: Boolean? = null,
    val olderCursor: String? = null,
    val newerCursor: String? = null,
    val hasOlder: Boolean = false,
    val hasNewer: Boolean = false,
    val tailConnected: Boolean = true,
    val latestAssistantMessageId: String? = null,
    /** The newest message of the whole conversation, which the host names even on pages that do not reach it. */
    val tailMessageId: String? = null,
    val historyRevision: String? = null,
    val anchorFound: Boolean = true,
    val resolvedAnchorMessageId: String? = null,
    val capabilityState: RemoteHostCapabilityState = RemoteHostCapabilityState.Unknown,
) {
    internal val terminalTurnId: String?
        get() {
            if (!tailConnected || generating != false) return null
            // Local notices can follow the turn, and compaction is listed after that turn's reply.
            val turnId = items.lastOrNull {
                it.role != CodingMessageRole.System || it.turnId != null || it.noticeKind != null
            }?.turnId ?: return null
            val last = items.lastOrNull { it.turnId == turnId && it.noticeKind != "compacted" } ?: return null
            return turnId.takeIf { last.role == CodingMessageRole.Assistant || last.endsTurn() }
        }
}

data class CodingMessageContentResult(
    val state: CodingLoadState,
    val text: String = "",
    val nextCursor: String? = null,
    val loadedUtf8Bytes: Long = 0,
    val totalUtf8Bytes: Long = 0,
    val complete: Boolean = false,
    val errorCode: String? = null,
)

data class CodingMessageActions(
    val copy: Boolean = false,
    val forkFromTurn: Boolean = false,
)

data class CodingMessageOperationPreview(
    val trimTurnsAfterTurn: Int = 0,
)

/** How long a message must be before it is folded, and how much of it stays visible then. */
private enum class MessageFolding(val characters: Int, val lineBreaks: Int, val visibleLines: Int) {
    Conversation(characters = 600, lineBreaks = 16, visibleLines = 12),
    /** Tool and system messages are background detail and stay compact. */
    Activity(characters = 120, lineBreaks = 6, visibleLines = 6),
}

private val CodingMessageRole.folding: MessageFolding
    get() = when (this) {
        CodingMessageRole.User, CodingMessageRole.Assistant -> MessageFolding.Conversation
        CodingMessageRole.System, CodingMessageRole.Tool, CodingMessageRole.Unknown -> MessageFolding.Activity
    }

/** Shown while it is unknown whether a timed-out send reached the computer. */
const val UncertainSendStatusText = "发送结果待确认，请查看此设备的最新历史后再决定是否发送。"

/** Shown with a message whose listed content is only the host's preview of a longer message. */
const val TruncatedMessageNoticeText = "仅显示开头"

/** Appended to copied text of a truncated message, so a paste never passes for the whole message. */
const val TruncatedMessageCopyNoticeText = "（以上仅为开头部分，不是完整内容。）"

fun CodingMessage.accessibilityText(): String {
    val text = "${role.displayName()}：$content"
    return if (contentTruncated) "$text。$TruncatedMessageNoticeText" else text
}

/** What "复制" puts on the clipboard: the loaded text, marked when it is only the beginning of the message. */
fun CodingMessage.copyText(): String = if (contentTruncated) "$content\n$TruncatedMessageCopyNoticeText" else content

fun CodingMessage.isCollapsible(): Boolean =
    content.length > role.folding.characters || content.count { it == '\n' } >= role.folding.lineBreaks

/** Lines of a folded message that stay visible. */
fun CodingMessage.collapsedMaxLines(): Int = role.folding.visibleLines

fun messageExpansionLabel(expanded: Boolean): String {
    return if (expanded) "收起" else "展开全文"
}

enum class CodingMessageRole {
    User,
    Assistant,
    System,
    Tool,
    Unknown,
}

fun CodingMessageRole.displayName(): String {
    return when (this) {
        CodingMessageRole.User -> "我"
        CodingMessageRole.Assistant -> "codex"
        CodingMessageRole.System -> "系统"
        CodingMessageRole.Tool -> "工具"
        CodingMessageRole.Unknown -> "未知"
    }
}

fun threadOperationFailureText(operationName: String, errorCode: String): String {
    return "${operationName}失败：${remoteErrorText(errorCode)}"
}

internal fun remoteWriteErrorText(code: String): String = remoteErrorText(code)

// Never display a provider's raw error. It can contain the request URL or credentials.
internal fun turnNoticeText(kind: String): String? = when (kind) {
    "quota" -> "模型额度已用完，请等待额度恢复或切换账号。"
    "rate_limit" -> "请求过于频繁，请稍后重试。"
    "context" -> "会话上下文已达上限，请压缩上下文或新建会话。"
    "auth" -> "模型服务认证失败，请检查登录状态或 API Key。"
    "model" -> "当前模型不可用，请检查模型名称或切换模型。"
    "network" -> "无法连接模型服务，请检查网络后重试。"
    "busy" -> "模型服务暂时繁忙，请稍后重试。"
    "permission" -> "没有使用该模型的权限，请检查账号权限。"
    "retrying" -> "请求暂未成功，正在自动重试。"
    "failed" -> "本轮请求失败，请在电脑端查看详情。"
    "interrupted" -> "当前响应已中断。"
    "compacted" -> "会话上下文已压缩。"
    else -> null
}

/**
 * Chinese text for a host or connection error code, for "<操作>失败：<原因>" and load failures.
 * Codes this version does not know are shown as sent so they can still be reported.
 */
fun remoteErrorText(code: String?): String = when (val value = code?.trim().orEmpty()) {
    "", "unknown", "error" -> "未知错误。"
    "operation_outcome_unknown" -> "电脑可能已经执行。请先刷新会话或待审批列表，确认结果。"
    "operation_conflict" -> "电脑记录的操作内容不同。请刷新会话并核对当前状态。"
    "operation_expired" -> "这项操作的确认记录已过期。请先到电脑或会话中核对结果。"
    "operation_id_required" -> "请更新手机端 MyCodex，再尝试操作。"
    "send_result_unknown" -> UncertainSendStatusText
    "unavailable", "no_device", "connection_unavailable" -> "目标尚未连接，请连接后重试。"
    "connection_failed", "connection_closed", "connection_timeout", "connection_setup_failed",
    "network_error", "send_failed", "secure_send_failed",
    -> "与电脑的连接中断，请检查网络后重试。"
    "request_timeout" -> "电脑没有及时响应，请稍后重试。"
    "unsupported_command" -> "Windows 端不支持此操作，请先更新 Windows 版 MyCodex。"
    "operation_not_available" -> "Windows 端当前无法执行此操作。"
    "mobile_upgrade_required" -> "请更新手机端 MyCodex 后重试。"
    "invalid_command", "invalid_input" -> "请求内容无效，请检查后重试。"
    "session_busy" -> "会话正在处理其他请求，请稍后重试。"
    "write_lock_denied" -> "另一台设备正在操作这台电脑，请稍后重试。"
    "workspace_not_found" -> "找不到这个项目，可能已在电脑上移除。请刷新列表。"
    "session_not_found" -> "找不到这个会话，可能已在电脑上删除。请刷新列表。"
    "turn_not_found" -> "找不到这一轮对话，请刷新会话后重试。"
    "request_not_found" -> "这项请求已处理或已失效。"
    "message_not_found" -> "找不到这条消息，可能已在电脑上删除。请刷新会话。"
    "message_content_changed" -> "消息内容已更新，请重新加载。"
    "history_changed", "invalid_cursor" -> "会话记录已变化，请刷新会话。"
    "response_too_large" -> "内容太多，手机无法一次加载。"
    "operation_failed" -> "电脑执行失败，请稍后重试。"
    "send_not_accepted" -> "电脑没有接受这条消息。"
    "stop_not_accepted" -> "电脑没有停止生成。"
    "duplicate_request" -> "同一请求仍在处理，请稍后重试。"
    "approval_not_completed", "tool_input_not_completed", "plan_execution_not_completed",
    "operation_not_completed", "settings_not_updated", "session_not_created",
    -> "电脑没有完成此操作，请刷新后核对。"
    "messages_not_loaded", "content_not_loaded", "workspaces_not_loaded", "sessions_not_loaded",
    "settings_not_loaded", "attachments_not_loaded", "account_not_loaded",
    -> "无法识别电脑返回的内容，请更新 MyCodex 后重试。"
    else -> if (value.startsWith("turn_")) turnNoticeText(value.removePrefix("turn_")) ?: value else value
}

fun turnTrimSummaryText(turnIndex: Int, trimTurnsAfterTurn: Int, targetName: String): String {
    return if (trimTurnsAfterTurn <= 0) {
        "将保留到第 $turnIndex 轮。"
    } else {
        "将保留到第 $turnIndex 轮，后续 $trimTurnsAfterTurn 轮不会进入$targetName。"
    }
}

fun copyAllMessagesText(messages: List<CodingMessage>): String {
    return messages.joinToString(separator = "\n\n") { message ->
        "${message.role.displayName()}: ${message.copyText()}"
    }
}

fun CodingSession.displayText(nowEpochMillis: Long = System.currentTimeMillis()): String {
    val titleText = "${branchKind.displayName()}：$title"
    val ageText = createdAgoText(createdAt, nowEpochMillis)
    val sessionText = if (ageText.isBlank()) {
        titleText
    } else {
        "$ageText，$titleText"
    }

    return if (subAgentCount > 0) {
        "有 $subAgentCount 个子代理，$sessionText"
    } else {
        sessionText
    }
}

/** The second line of a session row. The main line is the normal case, so only other branches are named. */
fun CodingSession.metadataText(nowEpochMillis: Long = System.currentTimeMillis()): String = listOfNotNull(
    updatedAgoText(updatedAt ?: createdAt, nowEpochMillis),
    branchKind.takeIf { it != CodingSessionBranchKind.Mainline }?.displayName(),
    subAgentCount.takeIf { it > 0 }?.let { "$it 个子代理" },
).joinToString("，")

/** What a session row reads out: a waiting request comes right after the title. */
fun CodingSession.rowAccessibilityText(metadata: String, pending: Boolean): String =
    listOfNotNull(title, PendingSessionText.takeIf { pending }, metadata.ifBlank { null }).joinToString("，")

/** Marks a session with a request that waits for an answer from the phone. */
const val PendingSessionText = "待处理"

enum class SessionDateGroup(val title: String) {
    Today("今天"),
    Yesterday("昨天"),
    LastWeek("最近 7 天"),
    Earlier("更早"),
}

/** Sessions by the local calendar day of their last change, newest group first; each group keeps the computer's order. */
fun groupSessionsByDate(
    sessions: List<CodingSession>,
    nowEpochMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<Pair<SessionDateGroup, List<CodingSession>>> {
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zone).toLocalDate()
    val groups = sessions.groupBy { session ->
        val day = parseInstant(session.updatedAt ?: session.createdAt)?.atZone(zone)?.toLocalDate()
        when (day?.let { ChronoUnit.DAYS.between(it, today) }) {
            null -> SessionDateGroup.Earlier
            // A computer clock slightly ahead of the phone must not hide the newest session in another group.
            in Long.MIN_VALUE..0L -> SessionDateGroup.Today
            1L -> SessionDateGroup.Yesterday
            in 2L..6L -> SessionDateGroup.LastWeek
            else -> SessionDateGroup.Earlier
        }
    }
    return SessionDateGroup.entries.mapNotNull { group -> groups[group]?.let { group to it } }
}

/** Sessions whose title contains [query]. The list is already on the phone, so searching asks the computer nothing. */
fun List<CodingSession>.matchingTitle(query: String): List<CodingSession> {
    val text = query.trim()
    return if (text.isEmpty()) this else filter { it.title.contains(text, ignoreCase = true) }
}

fun CodingSession.subAgentDisplayText(): String {
    val parts = mutableListOf<String>()
    if (!subAgentName.isNullOrBlank()) {
        parts += subAgentName
    }
    if (!subAgentRole.isNullOrBlank()) {
        parts += subAgentRole
    }
    parts += "${branchKind.displayName()}：$title"
    return parts.joinToString("，")
}

fun CodingSessionBranchKind.displayName(): String {
    return when (this) {
        CodingSessionBranchKind.Mainline -> "主线"
        CodingSessionBranchKind.Fork -> "分叉"
        CodingSessionBranchKind.Review -> "审核"
    }
}

fun CodingApprovalMode.displayName(): String {
    return when (this) {
        CodingApprovalMode.ReadOnly -> "只读"
        CodingApprovalMode.Auto -> "自动"
        CodingApprovalMode.Custom -> "自定义"
        CodingApprovalMode.FullAccess -> "完全访问"
    }
}

fun CodingApprovalMode.toWireValue(): String {
    return when (this) {
        CodingApprovalMode.ReadOnly -> "read-only"
        CodingApprovalMode.Auto -> "auto"
        CodingApprovalMode.Custom -> "custom"
        CodingApprovalMode.FullAccess -> "full-access"
    }
}

fun String?.toCodingApprovalMode(): CodingApprovalMode? {
    return when (this?.trim()?.lowercase()) {
        "read-only", "readonly" -> CodingApprovalMode.ReadOnly
        "auto" -> CodingApprovalMode.Auto
        "custom" -> CodingApprovalMode.Custom
        "full-access", "fullaccess" -> CodingApprovalMode.FullAccess
        else -> null
    }
}

fun reasoningEffortDisplayName(effortId: String?): String {
    return when (effortId?.trim()?.lowercase()) {
        "minimal" -> "最小"
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "超高"
        "none" -> "无"
        else -> effortId?.takeIf { it.isNotBlank() } ?: "默认"
    }
}

fun String?.toCodingSessionBranchKind(): CodingSessionBranchKind {
    return when (this?.trim()?.lowercase()) {
        "fork" -> CodingSessionBranchKind.Fork
        "review" -> CodingSessionBranchKind.Review
        else -> CodingSessionBranchKind.Mainline
    }
}

private fun createdAgoText(createdAt: String?, nowEpochMillis: Long): String {
    val elapsedHours = (nowEpochMillis - (parseInstant(createdAt)?.toEpochMilli() ?: return "")) / HourMillis
    return if (elapsedHours < 1L) "" else hoursAgoText(elapsedHours)
}

private fun updatedAgoText(time: String?, nowEpochMillis: Long): String? {
    val elapsedMillis = nowEpochMillis - (parseInstant(time)?.toEpochMilli() ?: return null)
    return when {
        elapsedMillis < MinuteMillis -> "刚刚"
        elapsedMillis < HourMillis -> "${elapsedMillis / MinuteMillis}分钟前"
        else -> hoursAgoText(elapsedMillis / HourMillis)
    }
}

private fun hoursAgoText(hours: Long): String = if (hours >= 24L) "${hours / 24L}天前" else "${hours}小时前"

private fun parseInstant(time: String?): Instant? = try {
    time?.takeIf(String::isNotBlank)?.let(Instant::parse)
} catch (_: DateTimeParseException) {
    null
}

private const val MinuteMillis = 60_000L
private const val HourMillis = 60L * MinuteMillis

fun CodingListResult<CodingMessage>.initialMessageListScrollIndex(): Int? {
    if (state != CodingLoadState.Loaded || items.isEmpty()) {
        return null
    }

    return items.size
}

/**
 * Offers the way to the bottom while the last item is out of sight, or while an item taller than the screen still has
 * more than half a screen to go; [hiddenHeight] is the part of the last visible item below the [viewportHeight].
 */
fun shouldShowMessageListBottomButton(
    lastVisibleItemIndex: Int?,
    totalItems: Int,
    hiddenHeight: Int = 0,
    viewportHeight: Int = 0,
): Boolean {
    if (totalItems <= 0 || lastVisibleItemIndex == null) {
        return false
    }

    return lastVisibleItemIndex < totalItems - 1 || hiddenHeight > viewportHeight / 2
}
