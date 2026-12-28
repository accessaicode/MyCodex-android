package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.interactionRequestId
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RemoteApprovalUiState(
    val activeRequest: RemoteApprovalRequest? = null,
    val submitting: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

class RemoteApprovalController(
    private val scope: CoroutineScope,
    private val remoteEvents: Flow<RemoteEventPayload>,
    private val responder: suspend (String, RemoteApprovalDecision) -> RemoteApprovalResponseResult,
) {
    private val queue = ArrayDeque<RemoteApprovalRequest>()
    private val pending = MutableStateFlow<List<RemoteApprovalRequest>>(emptyList())
    val requests = pending.asStateFlow()
    private fun publishRequests() { pending.value = listOfNotNull(mutableState.value.activeRequest) + queue }
    private val seenRequestIds = LinkedHashSet<String>()
    private val mutableState = MutableStateFlow(RemoteApprovalUiState())
    private var eventJob: Job? = null

    val state: StateFlow<RemoteApprovalUiState> = mutableState.asStateFlow()

    fun select(requestId: String): Boolean {
        val state = mutableState.value
        val current = state.activeRequest ?: return false
        if (current.requestId == requestId) return true
        if (state.submitting) return false
        val chosen = queue.firstOrNull { it.requestId == requestId } ?: return false
        queue.remove(chosen)
        queue.addFirst(current)
        mutableState.value = RemoteApprovalUiState(activeRequest = chosen)
        publishRequests()
        return true
    }

    fun start() {
        if (eventJob != null) {
            return
        }

        eventJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            remoteEvents.collect { event ->
                handleEvent(event)
            }
        }
    }

    fun stop() {
        eventJob?.cancel()
        eventJob = null
        queue.clear()
        pending.value = emptyList()
        seenRequestIds.clear()
        mutableState.value = RemoteApprovalUiState()
    }

    /** Request ids shown or queued now; pass them to [retainPending] once the pending snapshot arrives. */
    fun knownRequestIds(): Set<String> = seenRequestIds.toSet()

    /** Drops requests known before a reconnect that the target no longer lists, keeping answers for ones still pending. */
    fun retainPending(previouslyKnown: Set<String>, pending: Set<String>) {
        previouslyKnown.filterNot { it in pending }.forEach(::completeRequest)
    }

    fun respond(decision: RemoteApprovalDecision, requestId: String? = mutableState.value.activeRequest?.requestId) {
        val request = mutableState.value.activeRequest ?: return
        if (requestId != request.requestId) return
        if (mutableState.value.submitting) {
            return
        }

        mutableState.value = mutableState.value.copy(
            submitting = true,
            statusText = "正在提交审批。",
            errorCode = null,
        )
        scope.launch {
            val result = responder(request.requestId, decision)
            if (mutableState.value.activeRequest !== request) return@launch
            if (result.state == RemoteApprovalResponseState.Completed && result.completed) {
                completeRequest(request.requestId)
                return@launch
            }

            val errorCode = result.errorCode ?: result.state.name.lowercase()
            if (errorCode == "request_not_found") {
                completeRequest(request.requestId)
                return@launch
            }

            mutableState.value = mutableState.value.copy(
                submitting = false,
                statusText = "提交失败：${remoteWriteErrorText(errorCode)}",
                errorCode = errorCode,
            )
        }
    }

    private fun handleEvent(event: RemoteEventPayload) {
        when (event.eventType) {
            "approval.requested" -> enqueue(event.payload.toRemoteApprovalRequest().copy(requestId = event.interactionRequestId()))
            "approval.completed" -> completeRequest(event.interactionRequestId())
        }
    }

    private fun enqueue(request: RemoteApprovalRequest) {
        if (request.requestId.isBlank() || !seenRequestIds.add(request.requestId)) {
            return
        }

        if (mutableState.value.activeRequest == null) {
            mutableState.value = RemoteApprovalUiState(activeRequest = request)
            publishRequests()
            return
        }

        queue.addLast(request)
        publishRequests()
    }

    private fun completeRequest(requestId: String) {
        if (requestId.isBlank()) return
        seenRequestIds.remove(requestId)
        queue.removeAll { it.requestId == requestId }

        val active = mutableState.value.activeRequest
        if (active?.requestId == requestId) {
            val next = queue.removeFirstOrNull()
            mutableState.value = RemoteApprovalUiState(activeRequest = next)
        }
        publishRequests()
    }
}
