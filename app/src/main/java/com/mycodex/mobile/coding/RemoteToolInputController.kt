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

data class RemoteToolInputUiState(
    val activeRequest: RemoteToolInputRequest? = null,
    val answers: Map<String, List<String>> = emptyMap(),
    val submitting: Boolean = false,
    val canceling: Boolean = false,
    val statusText: String? = null,
    val errorCode: String? = null,
)

class RemoteToolInputController(
    private val scope: CoroutineScope,
    private val remoteEvents: Flow<RemoteEventPayload>,
    private val responder: suspend (String, Map<String, List<String>>) -> RemoteToolInputResponseResult,
    private val canceler: suspend (String) -> RemoteToolInputResponseResult,
) {
    private val queue = ArrayDeque<RemoteToolInputRequest>()
    private val pending = MutableStateFlow<List<RemoteToolInputRequest>>(emptyList())
    val requests = pending.asStateFlow()
    private fun publishRequests() { pending.value = listOfNotNull(mutableState.value.activeRequest) + queue }
    private val seenRequestIds = LinkedHashSet<String>()
    private val mutableState = MutableStateFlow(RemoteToolInputUiState())
    private var eventJob: Job? = null

    val state: StateFlow<RemoteToolInputUiState> = mutableState.asStateFlow()

    private val savedAnswers = mutableMapOf<String, Map<String, List<String>>>()
    fun select(requestId: String): Boolean {
        val state = mutableState.value
        val current = state.activeRequest ?: return false
        if (current.requestId == requestId) return true
        if (state.submitting || state.canceling) return false
        val chosen = queue.firstOrNull { it.requestId == requestId } ?: return false
        queue.remove(chosen)
        queue.addFirst(current)
        savedAnswers[current.requestId] = state.answers
        mutableState.value = RemoteToolInputUiState(activeRequest = chosen, answers = savedAnswers.remove(chosen.requestId).orEmpty())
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
        savedAnswers.clear()
        seenRequestIds.clear()
        mutableState.value = RemoteToolInputUiState()
    }

    /** Request ids shown or queued now; pass them to [retainPending] once the pending snapshot arrives. */
    fun knownRequestIds(): Set<String> = seenRequestIds.toSet()

    /** Drops requests known before a reconnect that the target no longer lists, keeping answers for ones still pending. */
    fun retainPending(previouslyKnown: Set<String>, pending: Set<String>) {
        previouslyKnown.filterNot { it in pending }.forEach(::completeRequest)
    }

    fun updateAnswer(questionId: String, values: List<String>, requestId: String? = mutableState.value.activeRequest?.requestId) {
        if (requestId == null || mutableState.value.activeRequest?.requestId != requestId || questionId.isBlank()) {
            return
        }

        mutableState.value = mutableState.value.copy(
            answers = mutableState.value.answers + (questionId to values),
            statusText = null,
            errorCode = null,
        )
    }

    fun submit(requestId: String? = mutableState.value.activeRequest?.requestId) {
        val request = mutableState.value.activeRequest ?: return
        if (requestId != request.requestId) return
        if (mutableState.value.submitting || mutableState.value.canceling) {
            return
        }

        val answers = normalizedAnswersFor(request)
        if (answers == null) {
            mutableState.value = mutableState.value.copy(
                statusText = "请完成所有输入。",
                errorCode = "invalid_input",
            )
            return
        }

        mutableState.value = mutableState.value.copy(
            submitting = true,
            statusText = "正在提交。",
            errorCode = null,
        )
        scope.launch {
            val result = responder(request.requestId, answers)
            if (mutableState.value.activeRequest !== request) return@launch
            if (result.state == RemoteToolInputResponseState.Completed && result.completed || result.errorCode == "request_not_found") {
                completeRequest(request.requestId)
                return@launch
            }

            val error = result.errorCode ?: result.state.name.lowercase()
            mutableState.value = mutableState.value.copy(
                submitting = false,
                statusText = "提交失败：${remoteWriteErrorText(error)}",
                errorCode = error,
            )
        }
    }

    fun cancel(requestId: String? = mutableState.value.activeRequest?.requestId) {
        val request = mutableState.value.activeRequest ?: return
        if (requestId != request.requestId) return
        if (mutableState.value.submitting || mutableState.value.canceling) {
            return
        }

        mutableState.value = mutableState.value.copy(
            canceling = true,
            statusText = "正在${request.dismissActionLabel}。",
            errorCode = null,
        )
        scope.launch {
            val result = canceler(request.requestId)
            if (mutableState.value.activeRequest !== request) return@launch
            if (result.completed || result.errorCode == "request_not_found") {
                completeRequest(request.requestId)
                return@launch
            }

            val error = result.errorCode ?: result.state.name.lowercase()
            mutableState.value = mutableState.value.copy(
                canceling = false,
                statusText = "${request.dismissActionLabel}失败：${remoteWriteErrorText(error)}",
                errorCode = error,
            )
        }
    }

    private fun normalizedAnswersFor(request: RemoteToolInputRequest): Map<String, List<String>>? {
        val result = linkedMapOf<String, List<String>>()
        for (question in request.questions) {
            val values = mutableState.value.answers[question.id].orEmpty()
            val normalized = if (question.isOther && question.options.isNotEmpty() && values.firstOrNull() == "__other__") {
                values.getOrNull(1)?.let { if (question.isSecret) it else it.trim() }?.takeIf { it.isNotEmpty() }?.let { listOf(it) }
            } else {
                values.map { if (question.isSecret) it else it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
            }

            if (normalized == null) {
                return null
            }

            result[question.id] = normalized
        }

        return result
    }

    private fun handleEvent(event: RemoteEventPayload) {
        when (event.eventType) {
            "tool.input.requested" -> enqueue(event.payload.toRemoteToolInputRequest().copy(requestId = event.interactionRequestId()))
            "tool.input.completed" -> completeRequest(event.interactionRequestId())
        }
    }

    private fun enqueue(request: RemoteToolInputRequest) {
        if (request.requestId.isBlank() || request.questions.isEmpty() || !seenRequestIds.add(request.requestId)) {
            return
        }

        if (mutableState.value.activeRequest == null) {
            mutableState.value = RemoteToolInputUiState(activeRequest = request)
            publishRequests()
            return
        }

        queue.addLast(request)
        publishRequests()
    }

    private fun completeRequest(requestId: String) {
        if (requestId.isBlank()) return
        seenRequestIds.remove(requestId)
        savedAnswers.remove(requestId)
        queue.removeAll { it.requestId == requestId }

        val active = mutableState.value.activeRequest
        if (active?.requestId == requestId) {
            val next = queue.removeFirstOrNull()
            mutableState.value = RemoteToolInputUiState(activeRequest = next, answers = next?.let { savedAnswers.remove(it.requestId) }.orEmpty())
        }
        publishRequests()
    }
}
