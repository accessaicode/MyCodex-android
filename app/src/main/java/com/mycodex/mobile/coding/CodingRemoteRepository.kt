package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.RemoteEventSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface CodingConversationRepository {
    val mode: CodingRemoteMode

    val remoteEvents: Flow<RemoteEventPayload>

    suspend fun loadMessages(sessionId: String): CodingListResult<CodingMessage>

    suspend fun loadMessagePage(
        sessionId: String,
        beforeCursor: String? = null,
        afterCursor: String? = null,
        anchorMessageId: String? = null,
    ): CodingMessagePageResult {
        val legacy = loadMessages(sessionId)
        return CodingMessagePageResult(
            state = legacy.state,
            items = legacy.items,
            errorCode = legacy.errorCode,
            generating = legacy.generating,
            tailConnected = true,
            latestAssistantMessageId = legacy.items.lastOrNull { it.role == CodingMessageRole.Assistant }?.id,
            capabilityState = RemoteHostCapabilityState.Legacy,
        )
    }

    suspend fun readMessageContent(
        sessionId: String,
        messageId: String,
        contentVersion: String?,
        cursor: String? = null,
    ): CodingMessageContentResult = CodingMessageContentResult(CodingLoadState.Error, errorCode = "operation_not_available")

    /**
     * Where the conversation ends, as cheaply as possible (before a send records its position). The page's items are
     * not meant to be shown; [CodingMessagePageResult.tailMessageId] or a page reaching the end tells the position.
     */
    suspend fun peekConversationEnd(sessionId: String, forRefresh: Boolean = false): CodingMessagePageResult = loadMessagePage(sessionId)

    /**
     * Sends a message. [operationId] is its at-most-once key on the host, taken from the draft's submission; without
     * one the connection keys the write by its payload.
     */
    suspend fun sendMessage(
        sessionId: String,
        text: String,
        attachments: List<CodingInputAttachment> = emptyList(),
        operationId: String? = null,
    ): CodingSendResult

    suspend fun stopGeneration(sessionId: String): CodingStopResult
}

class CodingRemoteRepository(
    private val gateway: RemoteCommandGateway?,
    private val eventSource: RemoteEventSource? = gateway as? RemoteEventSource,
    override val mode: CodingRemoteMode = CodingRemoteMode.Coding,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : CodingConversationRepository {
    override val remoteEvents: Flow<RemoteEventPayload> = eventSource?.remoteEvents ?: emptyFlow()
    // Full-message saves read on Dispatchers.IO while pages load on the main thread; the lock makes one probe serve both.
    private val capabilityLock = Mutex()
    @Volatile private var capabilityState = RemoteHostCapabilityState.Unknown
    @Volatile private var contentChunksSupported = false
    private var activitiesSupported = false
    private var capabilityCheckedAtMillis = 0L
    private var capabilityRetryAtMillis = 0L
    /** Index into [MessagePageLimits] that last fitted for each session, so later pages skip sizes that were too large. */
    private val messagePageLimitIndex = ConcurrentHashMap<String, Int>()
    internal val insights = SessionInsightsRepository(gateway, mode)

    suspend fun loadWorkspaces(): CodingListResult<CodingWorkspace> {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("workspaces.list"),
                payload = JSONObject(),
            ),
        ) ?: return CodingListResult(CodingLoadState.Unavailable)

        if (event.errorCode != null) {
            return CodingListResult(CodingLoadState.Error, errorCode = event.errorCode)
        }

        val workspaces = event.payload.optJSONArray("workspaces")
        if (event.eventType != event("workspaces.list.result") || workspaces == null) {
            return CodingListResult(CodingLoadState.Error, errorCode = "workspaces_not_loaded")
        }

        return CodingListResult(
            state = CodingLoadState.Loaded,
            items = workspaces.toWorkspaces(),
        )
    }

    suspend fun archiveWorkspace(workspaceId: String): CodingWorkspaceOperationResult {
        if (workspaceId.isBlank()) {
            return CodingWorkspaceOperationResult(CodingWorkspaceOperationState.Error, errorCode = "invalid_input")
        }

        return operateWorkspace(
            commandType = "coding.workspace.archive",
            payload = JSONObject().put("workspaceId", workspaceId),
        )
    }

    suspend fun deleteWorkspace(workspaceId: String, deleteLocalHistory: Boolean): CodingWorkspaceOperationResult {
        if (workspaceId.isBlank()) {
            return CodingWorkspaceOperationResult(CodingWorkspaceOperationState.Error, errorCode = "invalid_input")
        }

        return operateWorkspace(
            commandType = "coding.workspace.delete",
            payload = JSONObject()
                .put("workspaceId", workspaceId)
                .put("deleteLocalHistory", deleteLocalHistory),
        )
    }

    suspend fun archiveSession(sessionId: String): CodingSessionOperationResult {
        if (sessionId.isBlank()) {
            return CodingSessionOperationResult(CodingSessionOperationState.Error, errorCode = "invalid_input")
        }

        return operateSession(
            commandType = command("session.archive"),
            payload = JSONObject().put("sessionId", sessionId),
        )
    }

    suspend fun deleteSession(sessionId: String, deleteLocalHistory: Boolean): CodingSessionOperationResult {
        if (sessionId.isBlank()) {
            return CodingSessionOperationResult(CodingSessionOperationState.Error, errorCode = "invalid_input")
        }

        return operateSession(
            commandType = command("session.delete"),
            payload = JSONObject()
                .put("sessionId", sessionId)
                .put("deleteLocalHistory", deleteLocalHistory),
        )
    }

    suspend fun renameSession(sessionId: String, title: String): CodingSessionOperationResult {
        val submittedTitle = title.trim()
        if (sessionId.isBlank() || submittedTitle.isBlank()) {
            return CodingSessionOperationResult(CodingSessionOperationState.Error, errorCode = "invalid_input")
        }

        return operateSession(
            commandType = command("session.rename"),
            payload = JSONObject()
                .put("sessionId", sessionId)
                .put("title", submittedTitle),
        )
    }

    suspend fun forkSession(
        sessionId: String,
        title: String,
        turnId: String?,
        switchToCreatedSession: Boolean,
    ): CodingSessionThreadOperationResult {
        val submittedTitle = title.trim()
        if (sessionId.isBlank() || submittedTitle.isBlank()) {
            return CodingSessionThreadOperationResult(CodingSessionOperationState.Error, errorCode = "invalid_input")
        }

        val payload = JSONObject()
            .put("sessionId", sessionId)
            .put("mode", if (turnId.isNullOrBlank()) "full" else "fromTurn")
            .put("title", submittedTitle)
            .put("switchToCreatedSession", switchToCreatedSession)
        if (!turnId.isNullOrBlank()) {
            payload.put("turnId", turnId)
        }

        return sendThreadOperation("coding.session.fork", payload)
    }

    suspend fun compactSession(sessionId: String): CodingSessionThreadOperationResult {
        if (sessionId.isBlank()) {
            return CodingSessionThreadOperationResult(CodingSessionOperationState.Error, errorCode = "invalid_input")
        }

        return sendThreadOperation(
            commandType = "coding.session.compact",
            payload = JSONObject().put("sessionId", sessionId),
        )
    }

    suspend fun createSession(workspaceId: String, title: String): CodingSessionCreateResult {
        val submittedTitle = title.trim()
        if (workspaceId.isBlank() || submittedTitle.isBlank()) {
            return CodingSessionCreateResult(CodingSessionCreateState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("session.create"),
                payload = JSONObject()
                    .put("workspaceId", workspaceId)
                    .put("title", submittedTitle),
            ),
        ) ?: return CodingSessionCreateResult(CodingSessionCreateState.Unavailable)

        if (event.errorCode != null) {
            return CodingSessionCreateResult(CodingSessionCreateState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("session.created")) {
            return CodingSessionCreateResult(CodingSessionCreateState.Error, errorCode = "session_not_created")
        }

        val session = event.payload.optJSONObject("session")
            ?: return CodingSessionCreateResult(CodingSessionCreateState.Error, errorCode = "session_not_created")
        val sessionId = session.optString("id")
        if (sessionId.isBlank()) {
            return CodingSessionCreateResult(CodingSessionCreateState.Error, errorCode = "session_not_created")
        }

        return CodingSessionCreateResult(
            state = CodingSessionCreateState.Created,
            session = session.toSession(sessionId),
        )
    }

    suspend fun loadSessionSettings(sessionId: String): CodingSessionSettingsResult {
        if (sessionId.isBlank()) {
            return CodingSessionSettingsResult(CodingSessionSettingsState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("session.settings.get"),
                payload = JSONObject().put("sessionId", sessionId),
            ),
        ) ?: return CodingSessionSettingsResult(CodingSessionSettingsState.Unavailable)

        if (event.errorCode != null) {
            return CodingSessionSettingsResult(CodingSessionSettingsState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("session.settings.result")) {
            return CodingSessionSettingsResult(CodingSessionSettingsState.Error, errorCode = "settings_not_loaded")
        }

        return CodingSessionSettingsResult(
            state = CodingSessionSettingsState.Loaded,
            settings = event.payload.toSessionSettings(),
        )
    }

    suspend fun updateSessionSettings(update: CodingSessionSettingsUpdate): CodingSessionSettingsUpdateResult {
        if (update.sessionId.isBlank()) {
            return CodingSessionSettingsUpdateResult(CodingSessionSettingsUpdateState.Error, errorCode = "invalid_input")
        }

        val payload = JSONObject()
            .put("sessionId", update.sessionId)
        if (update.updateModelSettings) {
            payload
                .put("modelId", update.modelId ?: JSONObject.NULL)
                .put("reasoningEffort", update.reasoningEffort ?: JSONObject.NULL)
                .put("approvalMode", update.approvalMode?.toWireValue() ?: JSONObject.NULL)
        }
        if (update.isPlanModeEnabled != null) {
            payload.put("isPlanModeEnabled", update.isPlanModeEnabled)
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("session.settings.update"),
                payload = payload,
            ),
        ) ?: return CodingSessionSettingsUpdateResult(CodingSessionSettingsUpdateState.Unavailable)

        if (event.errorCode != null) {
            return CodingSessionSettingsUpdateResult(CodingSessionSettingsUpdateState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("session.settings.update.result") || !event.payload.optBoolean("updated", false)) {
            return CodingSessionSettingsUpdateResult(CodingSessionSettingsUpdateState.Error, errorCode = "settings_not_updated")
        }

        return CodingSessionSettingsUpdateResult(
            state = CodingSessionSettingsUpdateState.Completed,
            sessionId = event.payload.optionalString("sessionId"),
            workspaceId = event.payload.optionalString("workspaceId"),
            updated = event.payload.optBoolean("updated", false),
            statusText = event.payload.optionalString("statusText"),
        )
    }

    suspend fun respondApproval(requestId: String, decision: RemoteApprovalDecision): RemoteApprovalResponseResult {
        if (requestId.isBlank()) {
            return RemoteApprovalResponseResult(RemoteApprovalResponseState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = "approval.respond",
                payload = JSONObject()
                    .put("requestId", requestId)
                    .put("decision", decision.wireValue),
            ),
        ) ?: return RemoteApprovalResponseResult(RemoteApprovalResponseState.Unavailable)

        if (event.errorCode != null) {
            return RemoteApprovalResponseResult(RemoteApprovalResponseState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != "approval.response.result" || !event.payload.optBoolean("completed", false)) {
            return RemoteApprovalResponseResult(RemoteApprovalResponseState.Error, errorCode = "approval_not_completed")
        }

        return RemoteApprovalResponseResult(
            state = RemoteApprovalResponseState.Completed,
            completed = true,
            statusText = event.payload.optionalString("statusText"),
        )
    }

    suspend fun respondToolInput(
        requestId: String,
        answers: Map<String, List<String>>,
    ): RemoteToolInputResponseResult {
        if (requestId.isBlank()) {
            return RemoteToolInputResponseResult(RemoteToolInputResponseState.Error, errorCode = "invalid_input")
        }

        val answersJson = JSONObject()
        answers.forEach { (questionId, values) ->
            if (questionId.isNotBlank()) {
                answersJson.put(questionId, JSONArray(values))
            }
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = "tool.input.respond",
                payload = JSONObject().put("requestId", requestId).put("answers", answersJson),
            ),
        ) ?: return RemoteToolInputResponseResult(RemoteToolInputResponseState.Unavailable)

        return event.toRemoteToolInputResponseResult(expectCanceled = false)
    }

    suspend fun cancelToolInput(requestId: String): RemoteToolInputResponseResult {
        if (requestId.isBlank()) {
            return RemoteToolInputResponseResult(RemoteToolInputResponseState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = "tool.input.cancel",
                payload = JSONObject().put("requestId", requestId),
            ),
        ) ?: return RemoteToolInputResponseResult(RemoteToolInputResponseState.Unavailable)

        return event.toRemoteToolInputResponseResult(expectCanceled = true)
    }

    suspend fun respondPlanExecution(
        request: RemotePlanExecutionRequest,
        action: RemotePlanExecutionAction,
    ): RemotePlanExecutionResponseResult {
        if (request.requestId.isBlank()) {
            return RemotePlanExecutionResponseResult(RemotePlanExecutionResponseState.Error, errorCode = "invalid_input")
        }

        val payload = JSONObject()
            .put("requestId", request.requestId)
            .put("action", action.wireValue)
        request.threadId?.takeIf { it.isNotBlank() }?.let { payload.put("threadId", it) }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = "plan.execution.respond",
                payload = payload,
            ),
        ) ?: return RemotePlanExecutionResponseResult(RemotePlanExecutionResponseState.Unavailable)

        if (event.errorCode != null) {
            return RemotePlanExecutionResponseResult(RemotePlanExecutionResponseState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != "plan.execution.response.result" || !event.payload.optBoolean("completed", false)) {
            return RemotePlanExecutionResponseResult(RemotePlanExecutionResponseState.Error, errorCode = "plan_execution_not_completed")
        }

        return RemotePlanExecutionResponseResult(
            state = RemotePlanExecutionResponseState.Completed,
            completed = true,
            statusText = event.payload.optionalString("statusText"),
        )
    }

    /** The command [sendMessage] sends for this input, or null when the input would be rejected before sending. */
    fun messageSendCommand(
        sessionId: String,
        text: String,
        attachments: List<CodingInputAttachment>,
        operationId: String? = null,
    ): RemoteCommandPayload? {
        val submittedText = text.trim()
        val submittedAttachments = attachments.filter { it.path.isNotBlank() && it.type.isNotBlank() }
        if (sessionId.isBlank() || (submittedText.isBlank() && submittedAttachments.isEmpty())) {
            return null
        }

        val payload = JSONObject().put("sessionId", sessionId)
        if (submittedText.isNotBlank()) {
            payload.put("text", submittedText)
        }
        if (submittedAttachments.isNotEmpty()) {
            payload.put("inputItems", submittedAttachments.toInputItemsJson())
        }
        return RemoteCommandPayload(
            operationId = operationId,
            commandType = command("message.send"),
            payload = payload,
        )
    }

    override suspend fun sendMessage(
        sessionId: String,
        text: String,
        attachments: List<CodingInputAttachment>,
        operationId: String?,
    ): CodingSendResult {
        val command = messageSendCommand(sessionId, text, attachments, operationId)
            ?: return CodingSendResult(CodingSendState.Error, errorCode = "invalid_input")

        val event = gateway?.sendCommand(command) ?: return CodingSendResult(CodingSendState.Unavailable)

        if (event.errorCode != null) {
            return CodingSendResult(CodingSendState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("message.accepted") || !event.payload.optBoolean("accepted", true)) {
            return CodingSendResult(CodingSendState.Error, errorCode = "send_not_accepted")
        }

        return CodingSendResult(
            state = CodingSendState.Accepted,
            dispatchMode = event.payload.optionalString("dispatchMode"),
        )
    }

    suspend fun loadPluginAttachments(sessionId: String): CodingAttachmentCatalogResult {
        if (sessionId.isBlank()) {
            return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("attachments.plugins.list"),
                payload = JSONObject().put("sessionId", sessionId),
            ),
        ) ?: return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Unavailable)

        if (event.errorCode != null) {
            return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("attachments.plugins.list.result")) {
            return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Error, errorCode = "attachments_not_loaded")
        }

        return CodingAttachmentCatalogResult(
            state = CodingAttachmentCatalogState.Loaded,
            items = event.payload.optJSONArray("plugins").toInputAttachments(CodingAttachmentKind.Plugin, "mention"),
        )
    }

    suspend fun loadSkillAttachments(
        sessionId: String,
        forceReload: Boolean = true,
    ): CodingAttachmentCatalogResult {
        if (sessionId.isBlank()) {
            return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("attachments.skills.list"),
                payload = JSONObject()
                    .put("sessionId", sessionId)
                    .put("forceReload", forceReload),
            ),
        ) ?: return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Unavailable)

        if (event.errorCode != null) {
            return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("attachments.skills.list.result")) {
            return CodingAttachmentCatalogResult(CodingAttachmentCatalogState.Error, errorCode = "attachments_not_loaded")
        }

        return CodingAttachmentCatalogResult(
            state = CodingAttachmentCatalogState.Loaded,
            items = event.payload.optJSONArray("skills").toInputAttachments(CodingAttachmentKind.Skill, "skill"),
        )
    }

    override suspend fun stopGeneration(sessionId: String): CodingStopResult {
        if (sessionId.isBlank()) {
            return CodingStopResult(CodingStopState.Error, errorCode = "invalid_input")
        }

        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("session.stop"),
                payload = JSONObject().put("sessionId", sessionId),
            ),
        ) ?: return CodingStopResult(CodingStopState.Unavailable)

        if (event.errorCode != null) {
            return CodingStopResult(CodingStopState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("session.stop.result") || !event.payload.optBoolean("stopped", false)) {
            return CodingStopResult(CodingStopState.Error, errorCode = "stop_not_accepted")
        }

        return CodingStopResult(
            state = CodingStopState.Completed,
            stopped = true,
            statusText = event.payload.optionalString("statusText"),
        )
    }

    suspend fun loadSessions(workspaceId: String): CodingListResult<CodingSession> {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("sessions.list"),
                payload = JSONObject().put("workspaceId", workspaceId),
            ),
        ) ?: return CodingListResult(CodingLoadState.Unavailable)

        if (event.errorCode != null) {
            return CodingListResult(CodingLoadState.Error, errorCode = event.errorCode)
        }

        val sessions = event.payload.optJSONArray("sessions")
        if (sessions == null || event.eventType !in setOf(event("sessions.list.result"), "rpc.response")) {
            return CodingListResult(CodingLoadState.Error, errorCode = "sessions_not_loaded")
        }
        return CodingListResult(
            state = CodingLoadState.Loaded,
            items = sessions.toSessions(),
        )
    }

    override suspend fun loadMessages(sessionId: String): CodingListResult<CodingMessage> {
        val page = loadMessagePage(sessionId)
        return CodingListResult(page.state, page.items, page.errorCode, page.generating)
    }

    override suspend fun loadMessagePage(
        sessionId: String,
        beforeCursor: String?,
        afterCursor: String?,
        anchorMessageId: String?,
    ): CodingMessagePageResult {
        if (sessionId.isBlank()) return CodingMessagePageResult(CodingLoadState.Error, errorCode = "invalid_input")
        var capability = resolveCapability()
        // The host centres an anchored page 50 messages before the anchor, so only a full page can contain it.
        var limitIndex = if (anchorMessageId != null) 0 else messagePageLimitIndex[sessionId] ?: 0
        var reprobed = false
        var event: RemoteEventPayload
        while (true) {
            event = requestMessagePage(sessionId, capability, MessagePageLimits[limitIndex], beforeCursor, afterCursor, anchorMessageId)
                ?: return CodingMessagePageResult(CodingLoadState.Unavailable, capabilityState = capability)
            if (event.errorCode == "response_too_large" && limitIndex < MessagePageLimits.lastIndex) {
                // A page of large messages can exceed what the host may send at once; ask for fewer messages.
                limitIndex += 1
            } else if (event.errorCode == "mobile_upgrade_required" && capability != RemoteHostCapabilityState.Supported && !reprobed) {
                // Only a paging host answers this, so it was updated since the last probe: probe again and retry once.
                reprobed = true
                capability = capabilityLock.withLock {
                    invalidateCapability()
                    resolveCapabilityLocked()
                }
                if (capability != RemoteHostCapabilityState.Supported) break
            } else {
                break
            }
        }

        if (event.errorCode != "response_too_large" && anchorMessageId == null) messagePageLimitIndex[sessionId] = limitIndex
        return event.toMessagePage(capability, anchorMessageId)
    }

    // A foreground check can wait for a slow host. A send should only wait briefly for its position.
    override suspend fun peekConversationEnd(sessionId: String, forRefresh: Boolean): CodingMessagePageResult {
        if (sessionId.isBlank()) return CodingMessagePageResult(CodingLoadState.Error, errorCode = "invalid_input")
        val capability = capabilityState
        val event = requestMessagePage(
            sessionId, capability, 1, null, null, null,
            timeoutMillis = if (forRefresh) PageTimeoutMillis else PeekTimeoutMillis,
        ) ?: return CodingMessagePageResult(CodingLoadState.Unavailable, capabilityState = capability)
        return event.toMessagePage(capability, anchorMessageId = null)
    }

    private fun RemoteEventPayload.toMessagePage(capability: RemoteHostCapabilityState, anchorMessageId: String?): CodingMessagePageResult {
        val event = this
        if (event.errorCode != null) {
            return CodingMessagePageResult(CodingLoadState.Error, errorCode = event.errorCode, capabilityState = capability)
        }

        val messages = event.payload.optJSONArray("messages")
        if (messages == null || event.eventType !in setOf(event("messages.list.result"), "rpc.response")) {
            return CodingMessagePageResult(CodingLoadState.Error, errorCode = "messages_not_loaded", capabilityState = capability)
        }
        val items = messages.toMessages()
        val hasNewer = event.payload.optBoolean("hasNewer", false)
        val tailConnected = event.payload.optBoolean("tailConnected", !hasNewer)
        val latestAssistantId = event.payload.optionalString("latestAssistantMessageId")
            ?: if (tailConnected) items.lastOrNull { it.role == CodingMessageRole.Assistant }?.id else null
        val resolvedAnchor = event.payload.optionalString("resolvedAnchorMessageId")
        // A page that does not contain the anchor (a smaller page starts before it) cannot keep the reader's place.
        val anchorFound = when {
            anchorMessageId == null || capability != RemoteHostCapabilityState.Supported -> true
            event.payload.has("anchorFound") && !event.payload.optBoolean("anchorFound", true) -> false
            else -> (resolvedAnchor ?: anchorMessageId).let { target -> items.any { it.id == target } }
        }
        return CodingMessagePageResult(
            state = CodingLoadState.Loaded,
            items = items,
            generating = if (event.payload.has("generating") && !event.payload.isNull("generating")) {
                event.payload.optBoolean("generating")
            } else {
                null
            },
            olderCursor = event.payload.optionalString("olderCursor") ?: event.payload.optionalString("nextCursor"),
            newerCursor = event.payload.optionalString("newerCursor"),
            hasOlder = event.payload.optBoolean("hasOlder", false),
            hasNewer = hasNewer,
            tailConnected = tailConnected,
            latestAssistantMessageId = latestAssistantId,
            tailMessageId = event.payload.optionalString("tailMessageId"),
            historyRevision = event.payload.optionalString("historyRevision"),
            anchorFound = anchorFound,
            resolvedAnchorMessageId = resolvedAnchor,
            capabilityState = capability,
        )
    }

    private suspend fun requestMessagePage(
        sessionId: String,
        capability: RemoteHostCapabilityState,
        limit: Int,
        beforeCursor: String?,
        afterCursor: String?,
        anchorMessageId: String?,
        timeoutMillis: Long = PageTimeoutMillis,
    ): RemoteEventPayload? {
        val payload = JSONObject().put("sessionId", sessionId).put("limit", limit)
        if (capability == RemoteHostCapabilityState.Supported) {
            payload.put("pagingVersion", 1)
            beforeCursor?.let { payload.put("beforeCursor", it) }
            afterCursor?.let { payload.put("afterCursor", it) }
            anchorMessageId?.let { payload.put("anchorMessageId", it) }
        }
        return gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = command("messages.list"),
                payload = payload,
                timeoutMillis = timeoutMillis,
                keepConnectionOnTimeout = true,
            ),
        )
    }

    override suspend fun readMessageContent(sessionId: String, messageId: String, contentVersion: String?, cursor: String?): CodingMessageContentResult {
        resolveCapability()
        if (!contentChunksSupported) return CodingMessageContentResult(CodingLoadState.Error, errorCode = "operation_not_available")
        val event = gateway?.sendCommand(RemoteCommandPayload(
            commandType = command("message.content.read"),
            payload = JSONObject().put("sessionId", sessionId).put("messageId", messageId).put("contentVersion", contentVersion ?: JSONObject.NULL).put("cursor", cursor ?: JSONObject.NULL),
            timeoutMillis = 30_000L,
            keepConnectionOnTimeout = true,
        )) ?: return CodingMessageContentResult(CodingLoadState.Unavailable)
        if (event.errorCode != null) return CodingMessageContentResult(CodingLoadState.Error, errorCode = event.errorCode)
        if (event.eventType != event("message.content.result")) return CodingMessageContentResult(CodingLoadState.Error, errorCode = "content_not_loaded")
        val complete = event.payload.optBoolean("complete", false)
        val nextCursor = event.payload.optionalString("nextCursor")
        if (!complete && (nextCursor.isNullOrBlank() || nextCursor == cursor)) {
            return CodingMessageContentResult(CodingLoadState.Error, errorCode = "invalid_cursor")
        }
        return CodingMessageContentResult(
            state = CodingLoadState.Loaded,
            text = event.payload.opt("text") as? String ?: return CodingMessageContentResult(CodingLoadState.Error, errorCode = "content_not_loaded"),
            nextCursor = nextCursor,
            loadedUtf8Bytes = event.payload.optLong("loadedUtf8Bytes", 0),
            totalUtf8Bytes = event.payload.optLong("totalUtf8Bytes", 0),
            complete = complete,
        )
    }

    private suspend fun resolveCapability(): RemoteHostCapabilityState = capabilityLock.withLock { resolveCapabilityLocked() }

    private suspend fun resolveCapabilityLocked(): RemoteHostCapabilityState {
        val now = nowMillis()
        // A known answer is reused for a while only: the computer can be updated while this connection stays open.
        if (capabilityState != RemoteHostCapabilityState.Unknown && now < capabilityCheckedAtMillis + CapabilityCacheMillis) return capabilityState
        // A failed probe would otherwise delay every page load; until the retry time, keep the last known answer.
        if (now < capabilityRetryAtMillis) return capabilityState
        val event = gateway?.sendCommand(RemoteCommandPayload(commandType = "host.capabilities.get", timeoutMillis = 30_000L, keepConnectionOnTimeout = true))
            ?: return capabilityState
        val capabilities = event.payload.optJSONArray("capabilities")
            ?.let { values -> (0 until values.length()).mapNotNullTo(mutableSetOf()) { values.opt(it) as? String } }
        when {
            // Nothing was learned about the computer; ask again with the next request.
            event.errorCode in TransportErrorCodes -> return capabilityState
            event.errorCode == "unsupported_command" -> {
                capabilityState = RemoteHostCapabilityState.Legacy
                contentChunksSupported = false
                activitiesSupported = false
            }
            event.errorCode != null || event.eventType != "host.capabilities.result" || capabilities == null -> {
                capabilityRetryAtMillis = now + CapabilityRetryDelayMillis
                return capabilityState
            }
            else -> {
                // A computer that lists its capabilities without paging serves the whole history in one response.
                capabilityState = if (PaginationCapability in capabilities) RemoteHostCapabilityState.Supported else RemoteHostCapabilityState.Legacy
                contentChunksSupported = ContentChunksCapability in capabilities
                activitiesSupported = "conversation.activities.v1" in capabilities
            }
        }
        capabilityCheckedAtMillis = now
        capabilityRetryAtMillis = 0L
        return capabilityState
    }

    internal suspend fun activityResponse(sessionId: String, id: String? = null, cursor: String? = null, statusOnly: Boolean = false): JSONObject {
        capabilityLock.withLock {
            if (resolveCapabilityLocked() == RemoteHostCapabilityState.Unknown) throw ActivityError("unavailable")
            if (!activitiesSupported) throw ActivityError("unsupported_command")
        }
        val type = command(if (id == null) "session.activities.list" else "session.activity.read")
        val request = JSONObject().put("sessionId", sessionId).put("activityId", id).put("cursor", cursor)
        if (statusOnly) request.put("statusOnly", true)
        val event = gateway?.sendCommand(RemoteCommandPayload(
            commandType = type, payload = request, timeoutMillis = 30_000L, keepConnectionOnTimeout = true,
        )) ?: throw ActivityError("unavailable")
        event.errorCode?.let { throw ActivityError(it) }
        require(event.eventType == "$type.result" && event.payload.opt("sessionId") == sessionId)
        return event.payload
    }

    private fun invalidateCapability() {
        capabilityState = RemoteHostCapabilityState.Unknown
        contentChunksSupported = false
        capabilityCheckedAtMillis = 0L
        capabilityRetryAtMillis = 0L
    }

    private suspend fun operateWorkspace(commandType: String, payload: JSONObject): CodingWorkspaceOperationResult {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = commandType,
                payload = payload,
            ),
        ) ?: return CodingWorkspaceOperationResult(CodingWorkspaceOperationState.Unavailable)

        if (event.errorCode != null) {
            return CodingWorkspaceOperationResult(CodingWorkspaceOperationState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != "coding.workspace.operation.result") {
            return CodingWorkspaceOperationResult(CodingWorkspaceOperationState.Error, errorCode = "operation_not_completed")
        }

        return CodingWorkspaceOperationResult(
            state = CodingWorkspaceOperationState.Completed,
            workspaceId = event.payload.optionalString("workspaceId"),
            action = event.payload.optionalString("action"),
            deleteLocalHistory = event.payload.optBoolean("deleteLocalHistory", false),
            processedCount = event.payload.optInt("processedCount", 0),
            removed = event.payload.optBoolean("removed", false),
            statusText = event.payload.optionalString("statusText"),
        )
    }

    private suspend fun operateSession(commandType: String, payload: JSONObject): CodingSessionOperationResult {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = commandType,
                payload = payload,
            ),
        ) ?: return CodingSessionOperationResult(CodingSessionOperationState.Unavailable)

        if (event.errorCode != null) {
            return CodingSessionOperationResult(CodingSessionOperationState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != event("session.operation.result")) {
            return CodingSessionOperationResult(CodingSessionOperationState.Error, errorCode = "operation_not_completed")
        }

        return CodingSessionOperationResult(
            state = CodingSessionOperationState.Completed,
            sessionId = event.payload.optionalString("sessionId"),
            workspaceId = event.payload.optionalString("workspaceId"),
            action = event.payload.optionalString("action"),
            deleteLocalHistory = event.payload.optBoolean("deleteLocalHistory", false),
            processedCount = event.payload.optInt("processedCount", 0),
            removed = event.payload.optBoolean("removed", false),
            updated = event.payload.optBoolean("updated", false),
            title = event.payload.optionalString("title"),
            statusText = event.payload.optionalString("statusText"),
        )
    }

    private suspend fun sendThreadOperation(commandType: String, payload: JSONObject): CodingSessionThreadOperationResult {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(
                commandType = commandType,
                payload = payload,
            ),
        ) ?: return CodingSessionThreadOperationResult(CodingSessionOperationState.Unavailable)

        if (event.errorCode != null) {
            return CodingSessionThreadOperationResult(CodingSessionOperationState.Error, errorCode = event.errorCode)
        }

        if (event.eventType != "coding.session.thread.operation.result") {
            return CodingSessionThreadOperationResult(CodingSessionOperationState.Error, errorCode = "operation_not_completed")
        }

        return event.payload.toThreadOperationResult()
    }

    private fun RemoteEventPayload.toRemoteToolInputResponseResult(expectCanceled: Boolean): RemoteToolInputResponseResult {
        if (errorCode != null) {
            return RemoteToolInputResponseResult(RemoteToolInputResponseState.Error, errorCode = errorCode)
        }

        if (eventType != "tool.input.response.result") {
            return RemoteToolInputResponseResult(RemoteToolInputResponseState.Error, errorCode = "tool_input_not_completed")
        }

        val completed = payload.optBoolean("completed", false)
        val canceled = payload.optBoolean("canceled", false)
        if (!completed) {
            return RemoteToolInputResponseResult(RemoteToolInputResponseState.Error, errorCode = "tool_input_not_completed")
        }

        return RemoteToolInputResponseResult(
            state = if (expectCanceled || canceled) RemoteToolInputResponseState.Canceled else RemoteToolInputResponseState.Completed,
            completed = completed,
            canceled = canceled,
            statusText = payload.optionalString("statusText"),
        )
    }

    private fun JSONArray?.toWorkspaces(): List<CodingWorkspace> {
        if (this == null) {
            return emptyList()
        }

        return buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) {
                    continue
                }

                add(item.toWorkspace(id))
            }
        }
    }

    private fun JSONObject.toWorkspace(id: String = optString("id")): CodingWorkspace {
        return CodingWorkspace(
            id = id,
            name = optionalString("name") ?: optionalString("path") ?: id,
            path = optionalString("path").orEmpty(),
            lastSessionId = optionalString("lastSessionId"),
        )
    }

    private fun JSONArray?.toSessions(): List<CodingSession> {
        if (this == null) {
            return emptyList()
        }

        return buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) {
                    continue
                }

                add(item.toSession(id))
            }
        }
    }

    private fun JSONObject.toSession(id: String = optString("id")): CodingSession {
        return CodingSession(
            id = id,
            workspaceId = optionalString("workspaceId").orEmpty(),
            title = optionalString("title") ?: id,
            createdAt = optionalString("createdAt"),
            updatedAt = optionalString("updatedAt"),
            branchKind = optionalString("branchKind").toCodingSessionBranchKind(),
            subAgentCount = optInt("subAgentCount", 0),
            subAgents = optJSONArray("subAgents").toSessions(),
            subAgentName = optionalString("subAgentName"),
            subAgentRole = optionalString("subAgentRole"),
        )
    }

    private fun JSONObject.toSessionSettings(): CodingSessionSettings {
        return CodingSessionSettings(
            sessionId = optionalString("sessionId").orEmpty(),
            workspaceId = optionalString("workspaceId"),
            modelId = optionalString("modelId"),
            reasoningEffort = optionalString("reasoningEffort"),
            approvalMode = optionalString("approvalMode").toCodingApprovalMode(),
            isPlanModeEnabled = optBoolean("isPlanModeEnabled", false),
            effectiveModelId = optionalString("effectiveModelId"),
            effectiveReasoningEffort = optionalString("effectiveReasoningEffort"),
            effectiveApprovalMode = optionalString("effectiveApprovalMode").toCodingApprovalMode(),
            defaultModelId = optionalString("defaultModelId"),
            defaultReasoningEffort = optionalString("defaultReasoningEffort"),
            defaultApprovalMode = optionalString("defaultApprovalMode").toCodingApprovalMode(),
            availableModels = optJSONArray("availableModels").toModelOptions(),
        )
    }

    private fun JSONArray?.toModelOptions(): List<CodingModelOption> {
        if (this == null) {
            return emptyList()
        }

        return buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                val id = item.optString("modelId")
                if (id.isBlank()) {
                    continue
                }

                add(
                    CodingModelOption(
                        modelId = id,
                        displayName = item.optionalString("displayName") ?: id,
                        defaultReasoningEffort = item.optionalString("defaultReasoningEffort"),
                        reasoningEfforts = item.optJSONArray("reasoningEfforts").toStringList(),
                    ),
                )
            }
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) {
            return emptyList()
        }

        return buildList {
            for (index in 0 until length()) {
                val value = optString(index)
                if (value.isNotBlank()) {
                    add(value)
                }
            }
        }
    }

    private fun List<CodingInputAttachment>.toInputItemsJson(): JSONArray {
        val result = JSONArray()
        forEach { attachment ->
            result.put(
                JSONObject()
                    .put("type", attachment.type)
                    .put("name", attachment.name ?: JSONObject.NULL)
                    .put("displayName", attachment.displayName)
                    .put("path", attachment.path),
            )
        }
        return result
    }

    private fun JSONArray?.toInputAttachments(
        fallbackKind: CodingAttachmentKind,
        fallbackType: String,
    ): List<CodingInputAttachment> {
        if (this == null) {
            return emptyList()
        }

        return buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                val path = item.optionalString("path") ?: continue
                val type = item.optionalString("type") ?: fallbackType
                val name = item.optionalString("name")
                val displayName = item.optionalString("displayName") ?: name ?: path
                val scope = item.optionalString("scope")
                val kind = when (item.optionalString("kind")?.lowercase()) {
                    "plugin" -> CodingAttachmentKind.Plugin
                    "skill" -> CodingAttachmentKind.Skill
                    else -> fallbackKind
                }
                add(
                    CodingInputAttachment(
                        kind = kind,
                        type = type,
                        name = name,
                        displayName = displayName,
                        path = path,
                        enabled = item.optBoolean("enabled", false),
                        installed = item.optBoolean("installed", true),
                        sourceText = item.optionalString("sourceText") ?: scope,
                        scope = scope,
                        summary = item.optionalString("summary"),
                    ),
                )
            }
        }
    }

    private fun JSONArray?.toMessages(): List<CodingMessage> {
        if (this == null) {
            return emptyList()
        }

        return buildList {
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) {
                    continue
                }

                val content = item.opt("content") as? String ?: ""
                add(
                    CodingMessage(
                        id = id,
                        role = item.optionalString("role").orEmpty().toMessageRole(),
                        noticeKind = item.optionalString("noticeKind"),
                        content = content,
                        contentTruncated = item.optBoolean("contentTruncated", false),
                        contentUtf8ByteCount = item.optLong("contentUtf8ByteCount", content.toByteArray(Charsets.UTF_8).size.toLong()),
                        contentVersion = item.optionalString("contentVersion"),
                        createdAt = item.optionalString("createdAt"),
                        threadId = item.optionalString("threadId"),
                        turnId = item.optionalString("turnId"),
                        turnIndex = item.optInt("turnIndex", 0),
                        turnCount = item.optInt("turnCount", 0),
                        turnPreview = item.optionalString("turnPreview"),
                        actions = item.optJSONObject("actions").toMessageActions(content),
                        operationPreview = item.optJSONObject("operationPreview").toMessageOperationPreview(),
                    ),
                )
            }
        }
    }

    private fun JSONObject.toThreadOperationResult(): CodingSessionThreadOperationResult {
        val createdSessionObject = optJSONObject("createdSession")
        return CodingSessionThreadOperationResult(
            state = CodingSessionOperationState.Completed,
            sessionId = optionalString("sessionId"),
            workspaceId = optionalString("workspaceId"),
            action = optionalString("action"),
            mode = optionalString("mode"),
            turnId = optionalString("turnId"),
            accepted = optBoolean("accepted", false),
            createdSession = createdSessionObject?.toSession(),
            switchToCreatedSession = optBoolean("switchToCreatedSession", false),
            statusText = optionalString("statusText"),
        )
    }

    private fun JSONObject?.toMessageActions(content: String): CodingMessageActions {
        return CodingMessageActions(
            copy = this?.optBoolean("copy", content.isNotBlank()) ?: content.isNotBlank(),
            forkFromTurn = this?.optBoolean("forkFromTurn", false) ?: false,
        )
    }

    private fun JSONObject?.toMessageOperationPreview(): CodingMessageOperationPreview {
        return CodingMessageOperationPreview(
            trimTurnsAfterTurn = this?.optInt("trimTurnsAfterTurn", 0) ?: 0,
        )
    }

    private fun String.toMessageRole(): CodingMessageRole {
        return when (lowercase()) {
            "user" -> CodingMessageRole.User
            "assistant" -> CodingMessageRole.Assistant
            "system" -> CodingMessageRole.System
            "tool" -> CodingMessageRole.Tool
            else -> CodingMessageRole.Unknown
        }
    }

    private fun command(name: String): String = mode.command(name)

    private fun event(name: String): String = mode.event(name)
}

private const val CapabilityRetryDelayMillis = 60_000L
private const val CapabilityCacheMillis = 10 * 60_000L
private const val PeekTimeoutMillis = 4_000L
private const val PageTimeoutMillis = 30_000L
private const val PaginationCapability = "conversation.messages.pagination.v1"
private const val ContentChunksCapability = "conversation.message.contentChunks.v1"
internal fun isTransientActivityError(code: String?) =
    code in TransportErrorCodes || code == "activity_busy" || code == "unavailable" || code == "request_timeout"

private val TransportErrorCodes = setOf(
    "connection_unavailable", "connection_failed", "connection_closed", "connection_timeout",
    "connection_setup_failed", "network_error", "send_failed", "secure_send_failed", "duplicate_request",
)

/** Page sizes for messages.list; smaller ones are only used when the host reports response_too_large. */
private val MessagePageLimits = intArrayOf(100, 50, 20)
