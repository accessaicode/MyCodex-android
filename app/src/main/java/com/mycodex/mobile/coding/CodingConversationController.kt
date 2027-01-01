package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.finishedTurnKey
import com.mycodex.mobile.relay.nonBlankString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/**
 * Where the conversation ended when a message was sent: only messages after [afterMessageId] can be that message.
 * A null [afterMessageId] means the conversation was empty.
 */
data class CodingHistoryPosition(val afterMessageId: String?)

/** A send whose outcome was uncertain that the host history now shows; [operationId] names that send. */
data class CodingConfirmedSend(
    val sessionId: String,
    val text: String,
    val attachments: List<CodingInputAttachment>,
    val operationId: String?,
)

class CodingConversationController(
    private val sessionId: String,
    private val repository: CodingConversationRepository,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /**
     * Called when a send whose outcome was uncertain (timeout or operation_outcome_unknown) turns up in the host
     * history after the position it was sent at. The app ends the draft submission with that operation ID here, so a
     * later identical message is a new operation.
     */
    private val onUncertainSendConfirmed: (CodingConfirmedSend) -> Unit = {},
) {
    private val mutableState = MutableStateFlow(CodingConversationState())
    private val historyLock = Mutex()
    private var started = false
    private var lifecycleGeneration = 0L
    private var eventJob: Job? = null
    private var loadJob: Job? = null
    private var pageLoadJob: Job? = null
    private var tailRefreshJob: Job? = null
    private var sendJob: Job? = null
    private var stopJob: Job? = null
    private var latestJob: Job? = null
    private var refreshQueued = false
    private var tailRefreshQueued = false
    private val pendingUserMessages = mutableListOf<PendingUserMessage>()
    /** Host messages that already confirmed a local message, so they cannot confirm another one. */
    private val claimedMessageIds = mutableSetOf<String>()
    /** Counts history requests, so an accepted attachment send can wait for a page requested after acceptance. */
    private var historyRequestCount = 0L
    /** Counts conversation events; a tail learned before the latest event may be out of date. */
    private var conversationEventCount = 0L
    private val endedTurns = linkedSetOf<String>()
    private var displayedRevision: String? = null
    private var knownTail: CodingHistoryPosition? = null
    private var knownTailEventCount = -1L
    private var olderCursor: String? = null
    private var newerCursor: String? = null
    private var historyRebuildAnchorId: String? = null
    /** How many turns still have to end before the host takes up the last message it queued. */
    private var queuedSends = 0
    private var readingAnchorId: String? = null
    private var readerAtBottom: Boolean = true

    val state: StateFlow<CodingConversationState> = mutableState.asStateFlow()
    internal val lastEndedTurnId: String? get() = endedTurns.lastOrNull()

    fun start() {
        if (started) {
            return
        }

        started = true
        eventJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            repository.remoteEvents.collect { event ->
                if (event.isHistoryChangedEvent()) {
                    historyRebuildAnchorId = readingAnchorId ?: mutableState.value.messages.firstOrNull()?.id
                    olderCursor = null
                    newerCursor = null
                    pendingUserMessages.clear()
                    claimedMessageIds.clear()
                    // A rewritten history has no comparable tail: neither new messages nor send positions carry over.
                    knownTail = null
                    endedTurns.clear()
                    conversationEventCount += 1
                    clearQueuedSends()
                    mutableState.value = mutableState.value.copy(
                        hasOlder = false,
                        hasNewer = false,
                        tailConnected = true,
                        errorCode = "history_changed",
                        turnNotice = null,
                    )
                    requestMessageRefresh()
                    return@collect
                }
                if (event.isCurrentConversationEvent()) {
                    val current = mutableState.value
                    val id = event.payload.nonBlankString("noticeId")
                    val turnId = event.payload.nonBlankString("turnId")
                    // Replayed failures must not end the next turn, even before the first failure is in history.
                    if (id != null && current.messages.any { it.id == id }) return@collect
                    val notice = event.nextNotice(current, id, turnId)
                    if (turnId != null && turnId in endedTurns) {
                        if (id != null && current.turnNotice?.id == id && current.turnNotice.kind == "failed") {
                            mutableState.value = current.copy(turnNotice = notice)
                        }
                        if (current.tailConnected && !current.generating && !current.sending) requestTailRefresh()
                        return@collect
                    }
                    mutableState.value = current.copy(turnNotice = notice)
                    conversationEventCount += 1
                    if (event.isCurrentGenerationFinishedEvent()) {
                        // Failures can be reported more than once for one turn, so turns are counted by their ID.
                        if (turnId != null) recordEnd(turnId)
                        val turn = event.finishedTurnKey()
                        pendingUserMessages.filter { it.outcome != PendingSendOutcome.Uncertain }.forEach { pending ->
                            if (turn == null) pending.anonymousFinishedTurns += 1 else pending.finishedTurnKeys += turn
                        }
                        if (queuedSends > 1) queuedSends -= 1 else clearQueuedSends()
                        mutableState.value = mutableState.value.copy(
                            generating = false,
                            stopping = false,
                        )
                    }
                    refreshOrNotify()
                }
            }
        }
        requestMessageRefresh()
    }

    /** Whether [send] would send now; a draft records its submission only for a send that happens. */
    fun canSend(text: String, attachments: List<CodingInputAttachment> = emptyList()): Boolean {
        val current = mutableState.value
        return (text.isNotBlank() || attachments.isNotEmpty()) && !current.sending && !current.stopping
    }

    /**
     * Sends a message. [operationId] is the host's at-most-once key for it (from the draft's submission); a send that
     * repeats an uncertain one with the same ID keeps that local message instead of adding a second. [onSending] gets
     * the history position the message was sent at, just before it goes out.
     */
    fun send(
        text: String,
        attachments: List<CodingInputAttachment> = emptyList(),
        operationId: String? = null,
        onSending: (CodingHistoryPosition) -> Unit = {},
        onRejected: () -> Unit = {},
        onUnconfirmed: (dispatched: Boolean) -> Unit = {},
        onQueued: () -> Unit = {},
        onAccepted: () -> Unit = {},
    ) {
        val submittedText = text.trim()
        if (!canSend(submittedText, attachments)) {
            return
        }
        val current = mutableState.value
        val queuedBefore = queuedSends

        sendJob?.cancel()
        val sendGeneration = lifecycleGeneration
        val retried = pendingUserMessages.firstOrNull { pending ->
            if (operationId != null) {
                pending.operationId == operationId
            } else {
                pending.outcome == PendingSendOutcome.Uncertain && pending.text == submittedText && pending.attachments == attachments
            }
        }
        val pending = retried ?: PendingUserMessage(
            message = CodingMessage(
                id = "$LocalUserMessageIdPrefix${UUID.randomUUID()}",
                role = CodingMessageRole.User,
                content = submittedText.ifBlank { attachments.joinToString("、") { it.name?.takeIf(String::isNotBlank) ?: it.path } },
                createdAt = null,
            ),
            text = submittedText,
            attachments = attachments,
            operationId = operationId,
            shownMessageIds = current.messages.filterNot { it.id.startsWith(LocalUserMessageIdPrefix) }.mapTo(mutableSetOf()) { it.id },
        )
        if (retried == null) pendingUserMessages += pending
        pending.outcome = PendingSendOutcome.InFlight
        mutableState.value = current.copy(
            messages = if (current.tailConnected && current.messages.none { it.id == pending.message.id }) {
                current.messages + pending.message
            } else {
                current.messages
            },
            sending = true,
            turnNotice = null,
            composerStatusText = null,
            errorCode = null,
        )
        var dispatched = false
        var settled = false
        sendJob = scope.launch {
            // Only messages after the current end of the conversation can confirm a new message, so learn that end
            // first. A repeated send keeps what its first attempt knew: had that attempt landed, the message would sit
            // before today's end, so a later position would hide it.
            if (retried == null) {
                if (!tailIsCurrent()) learnTailQuickly()
                if (sendGeneration != lifecycleGeneration) return@launch
                pending.position = knownTail?.takeIf { tailIsCurrent() }
                pending.position?.let(onSending)
            }

            dispatched = true
            val result = repository.sendMessage(sessionId, submittedText, attachments, operationId)
            if (sendGeneration != lifecycleGeneration) return@launch
            if (result.accepted) {
                settled = true
                pending.outcome = PendingSendOutcome.Accepted
                pending.acceptedAfterRequest = historyRequestCount
                pending.acceptedAtMillis = nowMillis()
                pending.queued = result.dispatchMode == "queue"
                if (pending.text.isBlank() && pending in pendingUserMessages) scheduleAttachmentFallback(pending)
                if (pending.queued) queuedSends = (queuedBefore + 1 - pending.finishedTurns).coerceAtLeast(0)
                // The turn that was running before this one may end first.
                val earlierTurns = if (current.generating && result.dispatchMode == "start") 1 else 0
                mutableState.value = mutableState.value.copy(
                    sending = false,
                    // A terminal event can arrive before the host acknowledges the send.
                    generating = pending.queued || pending.finishedTurns <= earlierTurns,
                    composerStatusText = if (pending.queued && queuedSends > 0) QueuedStatusText else null,
                    errorCode = null,
                )
                if (pending.queued && current.generating) onQueued()
                onAccepted()
                goToLatest()
                return@launch
            }

            val errorCode = result.errorCode ?: result.state.name.lowercase()
            if (result.state == CodingSendState.Unavailable || errorCode in UncertainSendErrorCodes) {
                if (pending.confirmed) {
                    // The history already showed this message while the request was waiting, so it did land.
                    mutableState.value = mutableState.value.copy(sending = false, composerStatusText = null, errorCode = null)
                    onUncertainSendConfirmed(CodingConfirmedSend(sessionId, submittedText, attachments, operationId))
                    return@launch
                }
                pending.outcome = PendingSendOutcome.Uncertain
                mutableState.value = mutableState.value.copy(
                    sending = false,
                    composerStatusText = UncertainSendStatusText,
                    errorCode = "send_result_unknown",
                )
                return@launch
            }
            pendingUserMessages.remove(pending)
            pending.fallbackJob?.cancel()
            settled = true
            onRejected()
            mutableState.value = mutableState.value.copy(
                messages = mutableState.value.messages.filterNot { it.id == pending.message.id },
                sending = false,
                composerStatusText = "发送失败：${remoteWriteErrorText(errorCode)}",
                errorCode = errorCode,
            )
        }
        sendJob?.invokeOnCompletion {
            if (!settled) onUnconfirmed(dispatched)
        }
    }

    /**
     * Shows a send that a draft still remembers as unresolved from before this controller (rotation, leaving the chat,
     * a restart), so the history can confirm it. Without a [position] the history cannot tell it apart from earlier
     * messages; sending it again then settles it.
     */
    fun restoreUncertainSend(
        text: String,
        attachments: List<CodingInputAttachment>,
        operationId: String,
        position: CodingHistoryPosition?,
    ) {
        if (pendingUserMessages.any { it.operationId == operationId }) return
        val submittedText = text.trim()
        if (submittedText.isBlank() && attachments.isEmpty()) return
        pendingUserMessages += PendingUserMessage(
            message = CodingMessage(
                id = "$LocalUserMessageIdPrefix${UUID.randomUUID()}",
                role = CodingMessageRole.User,
                content = submittedText.ifBlank { attachments.joinToString("、") { it.name?.takeIf(String::isNotBlank) ?: it.path } },
                createdAt = null,
            ),
            text = submittedText,
            attachments = attachments,
            operationId = operationId,
            shownMessageIds = emptySet(),
        ).apply {
            outcome = PendingSendOutcome.Uncertain
            this.position = position
        }
        val current = mutableState.value
        if (current.loadState == CodingLoadState.Loaded && current.tailConnected) {
            mutableState.value = current.copy(messages = appendPendingUserMessages(current.messages))
        }
    }

    /**
     * Forgets uncertain sends whose draft submission ended without an answer (the draft was edited, cleared or sent
     * as a new message): only [operationIds] are still unresolved. Their local messages disappear and can no longer
     * take a host message for themselves.
     */
    fun forgetUncertainSendsExcept(operationIds: Set<String>) {
        val abandoned = pendingUserMessages.filter {
            it.outcome == PendingSendOutcome.Uncertain && it.operationId != null && it.operationId !in operationIds
        }
        if (abandoned.isEmpty()) return
        pendingUserMessages.removeAll(abandoned)
        val ids = abandoned.mapTo(hashSetOf()) { it.message.id }
        val current = mutableState.value
        val noneLeft = pendingUserMessages.none { it.outcome == PendingSendOutcome.Uncertain }
        mutableState.value = current.copy(
            messages = current.messages.filterNot { it.id in ids },
            composerStatusText = current.composerStatusText.takeUnless { noneLeft && it == UncertainSendStatusText },
            errorCode = current.errorCode.takeUnless { noneLeft && it == "send_result_unknown" },
        )
    }

    fun stopGeneration(onStopped: () -> Unit = {}) {
        val current = mutableState.value
        if (!current.generating || current.sending || current.stopping) {
            return
        }

        stopJob?.cancel()
        stopJob = scope.launch {
            mutableState.value = mutableState.value.copy(
                stopping = true,
                composerStatusText = null,
                errorCode = null,
            )

            val result = repository.stopGeneration(sessionId)
            if (result.state == CodingStopState.Completed && result.stopped) {
                onStopped()
                mutableState.value = mutableState.value.copy(
                    generating = false,
                    stopping = false,
                    errorCode = null,
                )
                // The host may add a line about the interruption: a reader at the end stays there.
                reload()
                return@launch
            }

            val errorCode = result.errorCode ?: result.state.name.lowercase()
            mutableState.value = mutableState.value.copy(
                stopping = false,
                composerStatusText = "停止失败：${remoteWriteErrorText(errorCode)}",
                errorCode = errorCode,
            )
        }
    }

    fun reload() {
        // A reload follows reconnecting or returning to the app: events may have been missed, so the known end of
        // the conversation is out of date until a page requested now arrives.
        conversationEventCount += 1
        if (readerAtBottom && mutableState.value.tailConnected) requestTailRefresh() else requestMessageRefresh()
    }

    // A change event can precede the history write. Check one message without replacing a reader's page.
    internal suspend fun checkForUpdates() {
        val before = mutableState.value
        if (!started || historyLock.isLocked || before.sending || before.stopping ||
            (!before.tailConnected && before.hasNewMessagesAwayFromBottom)) return
        val request = historyRequestCount
        val tail = try {
            repository.peekConversationEnd(sessionId, forRefresh = true)
        } catch (_: CancellationException) {
            // A shared read may have been cancelled by its other owner.
            currentCoroutineContext().ensureActive()
            return
        }
        val current = mutableState.value
        if (!started || request != historyRequestCount || current.sending || current.stopping ||
            tail.state != CodingLoadState.Loaded || !tail.tailConnected) return

        val last = tail.items.lastOrNull()
        val changed = when {
            tail.historyRevision != null -> tail.historyRevision != displayedRevision
            !current.tailConnected -> (tail.tailMessageId ?: last?.id) != knownTail?.afterMessageId
            else -> {
                val shown = current.messages.lastOrNull { !it.id.startsWith(LocalUserMessageIdPrefix) }
                last?.id != shown?.id || last?.contentVersion != shown?.contentVersion || last?.content != shown?.content
            }
        }
        if (changed || current.loadState != CodingLoadState.Loaded ||
            (current.tailConnected && tail.generating != null && tail.generating != current.generating)) {
            conversationEventCount += 1
            refreshOrNotify()
        }
    }

    private fun clearQueuedSends() {
        queuedSends = 0
        val shown = mutableState.value
        if (shown.composerStatusText == QueuedStatusText) mutableState.value = shown.copy(composerStatusText = null)
    }

    private fun refreshOrNotify() {
        val current = mutableState.value
        if (current.tailConnected) requestTailRefresh()
        else mutableState.value = current.copy(hasNewMessagesAwayFromBottom = true)
    }

    fun loadOlder(viewportAnchor: CodingPagingViewportAnchor? = null) = loadPage(
        direction = PageDirection.Older,
        viewportAnchor = viewportAnchor,
    ) {
        repository.loadMessagePage(sessionId, beforeCursor = olderCursor)
    }

    fun loadNewer(viewportAnchor: CodingPagingViewportAnchor? = null) = loadPage(
        direction = PageDirection.Newer,
        viewportAnchor = viewportAnchor,
    ) {
        repository.loadMessagePage(sessionId, afterCursor = newerCursor)
    }

    /**
     * Loads the latest page and scrolls to it. A request while another load runs waits for it instead of being
     * dropped, so going to the latest after an accepted send or a tap during a refresh still happens.
     */
    fun goToLatest() {
        if (latestJob?.isActive == true) return
        latestJob = scope.launch {
            loadPageNow(PageDirection.Latest, restoreBoundaryFocus = true, followTail = false) {
                repository.loadMessagePage(sessionId)
            }
        }
    }

    fun retryGoToLatest() { if (mutableState.value.needsRetryLatest) goToLatest() }

    fun onPagingFocusRestored(messageId: String) {
        if (mutableState.value.restoreFocusMessageId == messageId) {
            mutableState.value = mutableState.value.copy(restoreFocusMessageId = null)
        }
    }

    fun onPagingViewportRestored(restore: CodingPagingViewportRestore, targetWasPositioned: Boolean) {
        val current = mutableState.value
        if (current.pendingPagingViewportRestore != restore) {
            return
        }

        mutableState.value = current.copy(
            pendingPagingViewportRestore = null,
            restoreFocusMessageId = if (targetWasPositioned) restore.messageId else null,
            restoreFocusGeneration = if (targetWasPositioned) current.restoreFocusGeneration + 1 else current.restoreFocusGeneration,
        )
    }

    fun updateReadingAnchor(messageId: String?) { readingAnchorId = messageId }

    fun updateReaderAtBottom(atBottom: Boolean) {
        readerAtBottom = atBottom
        if (atBottom && mutableState.value.hasNewMessagesAwayFromBottom) {
            mutableState.value = mutableState.value.copy(hasNewMessagesAwayFromBottom = false)
        }
    }

    fun stop() {
        lifecycleGeneration += 1
        eventJob?.cancel()
        loadJob?.cancel()
        pageLoadJob?.cancel()
        tailRefreshJob?.cancel()
        sendJob?.cancel()
        stopJob?.cancel()
        latestJob?.cancel()
        pendingUserMessages.forEach { it.fallbackJob?.cancel() }
        eventJob = null
        loadJob = null
        pageLoadJob = null
        tailRefreshJob = null
        sendJob = null
        stopJob = null
        latestJob = null
        started = false
    }

    private fun requestMessageRefresh() {
        if (loadJob?.isActive == true) {
            refreshQueued = true
            return
        }

        loadJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            do {
                refreshQueued = false
                refreshMessages()
            } while (refreshQueued)
        }
    }

    private fun requestTailRefresh() {
        if (tailRefreshJob?.isActive == true) {
            tailRefreshQueued = true
            return
        }

        tailRefreshJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            do {
                tailRefreshQueued = false
                awaitExistingConversationLoad()
                if (!mutableState.value.tailConnected) {
                    continue
                }

                // A newer cursor names the history revision it was made for, so after any new message the host
                // rejects it as history_changed. At the tail, reload the latest page directly instead.
                refreshMessages(followTail = readerAtBottom)
            } while (tailRefreshQueued)
        }
    }

    private suspend fun awaitExistingConversationLoad() {
        loadJob?.takeIf { it.isActive }?.join()
        pageLoadJob?.takeIf { it.isActive }?.join()
    }

    private fun hasInvalidatedPagingCursor(): Boolean = mutableState.value.errorCode in InvalidatedCursorErrorCodes

    private fun tailIsCurrent(): Boolean = knownTail != null && knownTailEventCount == conversationEventCount

    private fun recordEnd(turnId: String) {
        endedTurns.add(turnId)
        if (endedTurns.size > 16) endedTurns.remove(endedTurns.first())
    }

    /**
     * Asks the host where the conversation ends, briefly and without touching the visible messages. A send waits at
     * most [QuickTailMillis] for it; without an answer the message simply has no known position.
     */
    private suspend fun learnTailQuickly() {
        val eventCount = conversationEventCount
        val page = withTimeoutOrNull(QuickTailMillis) { repository.peekConversationEnd(sessionId) } ?: return
        if (page.state == CodingLoadState.Loaded) noteTail(page, page.tailConnected, eventCount)
    }

    /** Loads the tail once the fallback time of an accepted attachment-only message is up, so it settles on time. */
    private fun scheduleAttachmentFallback(pending: PendingUserMessage) {
        pending.fallbackJob?.cancel()
        pending.fallbackJob = scope.launch {
            delay(AttachmentSettleFallbackMillis)
            pending.fallbackElapsed = true
            if (pending in pendingUserMessages) requestTailRefresh()
        }
    }

    /**
     * Learns where the conversation ends from a page: the host names its newest message, or a page that reaches
     * the end shows it. Returns that position, or null when the page says nothing about it.
     */
    private fun noteTail(result: CodingMessagePageResult, reachesTail: Boolean, eventCountAtRequest: Long): CodingHistoryPosition? {
        if (reachesTail && eventCountAtRequest == conversationEventCount) {
            result.terminalTurnId?.let(::recordEnd)
            // Nothing runs, so nothing waits: the events that said so were missed or are still on their way.
            if (result.generating == false) clearQueuedSends()
        }
        val position = when {
            result.tailMessageId != null -> CodingHistoryPosition(result.tailMessageId)
            reachesTail -> CodingHistoryPosition(result.items.lastOrNull()?.id)
            else -> return null
        }
        knownTail = position
        knownTailEventCount = eventCountAtRequest
        return position
    }

    private suspend fun refreshMessages(followTail: Boolean = false) = historyLock.withLock {
        val before = mutableState.value
        // The last failure stays until this read ends, so TalkBack does not repeat it while reads keep failing.
        mutableState.value = before.copy(
            loading = true,
            errorCode = null,
        )

        // A refresh while the reader is up in the history rebuilds around what they are reading.
        val anchor = historyRebuildAnchorId ?: readingAnchorId.takeUnless { readerAtBottom }
        var eventCountAtRequest = conversationEventCount
        var requestNumber = ++historyRequestCount
        var result = repository.loadMessagePage(sessionId, anchorMessageId = anchor)
        if (anchor != null && result.state == CodingLoadState.Loaded && !result.anchorFound) {
            eventCountAtRequest = conversationEventCount
            requestNumber = ++historyRequestCount
            result = repository.loadMessagePage(sessionId)
        }
        when (result.state) {
            CodingLoadState.Loaded -> {
                val previousTail = knownTail
                val tail = noteTail(result, result.tailConnected, eventCountAtRequest)
                val confirmed = if (result.tailConnected) reconcilePendingUserMessages(result, requestNumber) else emptyList()
                val snapshot = snapshotMessages(result, PageDirection.Latest)
                val messages = if (result.tailConnected) appendPendingUserMessages(snapshot) else snapshot
                val previous = mutableState.value
                // The reader may have left the bottom while the page was on its way.
                val follow = followTail && readerAtBottom && messages != before.messages
                displayedRevision = result.historyRevision
                mutableState.value = previous.copy(
                    loadState = CodingLoadState.Loaded,
                    messages = messages,
                    turnNotice = previous.turnNotice?.takeUnless {
                        it.coveredBy(messages, result.generating.takeIf { eventCountAtRequest == conversationEventCount && result.tailConnected })
                    },
                    loading = false,
                    generating = result.generating?.takeIf { eventCountAtRequest == conversationEventCount } ?: previous.generating,
                    stopping = previous.stopping && (eventCountAtRequest != conversationEventCount || result.generating != false),
                    historyErrorText = null,
                    errorCode = null,
                    hasOlder = result.hasOlder,
                    hasNewer = result.hasNewer,
                    tailConnected = result.tailConnected,
                    latestAssistantMessageId = result.latestAssistantMessageId,
                    pagingSupported = result.capabilityState == RemoteHostCapabilityState.Supported,
                    // Messages that arrive below a reader who is up in the history are pointed out instead of scrolled
                    // to. Only a changed end of the conversation counts; a rebuilt window around the reader does not.
                    hasNewMessagesAwayFromBottom = when {
                        follow -> false
                        previousTail != null && tail != null && tail != previousTail -> true
                        else -> previous.hasNewMessagesAwayFromBottom
                    },
                    scrollToLatestGeneration = if (follow) {
                        previous.scrollToLatestGeneration + 1
                    } else {
                        previous.scrollToLatestGeneration
                    },
                )
                olderCursor = result.olderCursor
                newerCursor = result.newerCursor
                historyRebuildAnchorId = null
                settleConfirmedSends(confirmed)
            }

            CodingLoadState.Unavailable -> {
                mutableState.value = mutableState.value.copy(
                    loadState = CodingLoadState.Unavailable,
                    loading = false,
                    historyErrorText = null,
                    errorCode = null,
                )
            }

            CodingLoadState.Error -> {
                val errorCode = result.errorCode ?: "operation_failed"
                val current = mutableState.value
                mutableState.value = current.copy(
                    loadState = CodingLoadState.Error,
                    loading = false,
                    errorCode = errorCode,
                    // With no messages the list itself shows the failure.
                    historyErrorText = if (current.messages.isEmpty()) null else "消息刷新失败：${remoteErrorText(errorCode)}",
                )
            }
        }
    }

    private fun loadPage(
        direction: PageDirection,
        restoreBoundaryFocus: Boolean = true,
        viewportAnchor: CodingPagingViewportAnchor? = null,
        operation: suspend () -> CodingMessagePageResult,
    ) {
        val current = mutableState.value
        if (current.loading || current.sending) return
        pageLoadJob = scope.launch {
            loadPageNow(direction, restoreBoundaryFocus, viewportAnchor, false, operation)
            if (direction != PageDirection.Latest && hasInvalidatedPagingCursor()) refreshMessages()
        }
    }

    /**
     * Loads one page under the history lock. [PageDirection.Refresh] loads the latest page quietly: it neither
     * scrolls on its own nor reports a failure.
     */
    private suspend fun loadPageNow(
        direction: PageDirection,
        restoreBoundaryFocus: Boolean,
        viewportAnchor: CodingPagingViewportAnchor? = null,
        followTail: Boolean,
        operation: suspend () -> CodingMessagePageResult,
    ) = historyLock.withLock {
        val current = mutableState.value
        if (current.sending && direction == PageDirection.Older) return@withLock
        val boundaryMessageId = when {
            direction == PageDirection.Older -> current.messages.firstOrNull()?.id
            direction == PageDirection.Newer -> current.messages.lastOrNull()?.id
            else -> null
        }
        mutableState.value = current.copy(
            loading = true,
            loadingOlder = direction == PageDirection.Older,
            loadingNewer = direction == PageDirection.Newer,
            historyErrorText = current.historyErrorText.takeIf { direction == PageDirection.Refresh },
            errorCode = null,
        )
        val eventCountAtRequest = conversationEventCount
        val requestNumber = ++historyRequestCount
        val result = operation()
        if (result.state != CodingLoadState.Loaded) {
            val failed = mutableState.value
            val code = result.errorCode ?: if (result.state == CodingLoadState.Unavailable) "unavailable" else "operation_failed"
            // A changed history is rebuilt right away by the caller, and an empty list shows the failure itself.
            val reported = direction != PageDirection.Refresh && failed.messages.isNotEmpty() &&
                (direction == PageDirection.Latest || code !in InvalidatedCursorErrorCodes)
            mutableState.value = failed.copy(
                loading = false,
                loadingOlder = false,
                loadingNewer = false,
                errorCode = result.errorCode.takeUnless { direction == PageDirection.Refresh },
                needsRetryLatest = direction == PageDirection.Latest,
                historyErrorText = when {
                    reported -> "${direction.failureSubject()}失败：${remoteErrorText(code)}"
                    direction == PageDirection.Refresh -> failed.historyErrorText
                    else -> null
                },
            )
            return@withLock
        }
        // An older page says nothing about the tail and a newer page nothing about the head,
        // so each direction only updates the boundary it loaded.
        val updatesHead = direction != PageDirection.Newer
        val updatesTail = direction != PageDirection.Older
        if (updatesHead) olderCursor = result.olderCursor
        if (updatesTail) {
            newerCursor = result.newerCursor
            displayedRevision = result.historyRevision
        }
        noteTail(result, updatesTail && result.tailConnected, eventCountAtRequest)
        val previous = mutableState.value
        val viewportRestore = if (restoreBoundaryFocus && boundaryMessageId != null) {
            CodingPagingViewportRestore(
                messageId = boundaryMessageId,
                scrollOffset = viewportAnchor
                    ?.takeIf { it.messageId == boundaryMessageId }
                    ?.scrollOffset
                    ?: 0,
                generation = previous.pagingViewportRestoreGeneration + 1,
            )
        } else {
            null
        }
        val tailConnected = if (updatesTail) result.tailConnected else previous.tailConnected
        val confirmed = if (updatesTail && result.tailConnected) reconcilePendingUserMessages(result, requestNumber) else emptyList()
        val existing = previous.messages.filterNot { it.id.startsWith(LocalUserMessageIdPrefix) }
        val merged = mergeMessages(existing, result.items, direction)
        mutableState.value = previous.copy(
            loadState = CodingLoadState.Loaded,
            // Unconfirmed local messages belong after the newest message, so they only show while the tail is loaded.
            messages = if (tailConnected) appendPendingUserMessages(merged) else merged,
            turnNotice = previous.turnNotice?.takeUnless {
                it.coveredBy(merged, result.generating.takeIf {
                    eventCountAtRequest == conversationEventCount && updatesTail && result.tailConnected
                })
            },
            loading = false,
            loadingOlder = false,
            loadingNewer = false,
            generating = result.generating?.takeIf { eventCountAtRequest == conversationEventCount } ?: previous.generating,
            hasOlder = if (updatesHead) result.hasOlder else previous.hasOlder,
            hasNewer = if (updatesTail) result.hasNewer else previous.hasNewer,
            tailConnected = tailConnected,
            latestAssistantMessageId = if (updatesTail) result.latestAssistantMessageId else previous.latestAssistantMessageId,
            pagingSupported = result.capabilityState == RemoteHostCapabilityState.Supported,
            hasNewMessagesAwayFromBottom = if (updatesTail) !result.tailConnected else previous.hasNewMessagesAwayFromBottom,
            pendingPagingViewportRestore = viewportRestore,
            pagingViewportRestoreGeneration = viewportRestore?.generation ?: previous.pagingViewportRestoreGeneration,
            restoreFocusMessageId = null,
            scrollToLatestGeneration = if (direction == PageDirection.Latest || followTail) previous.scrollToLatestGeneration + 1 else previous.scrollToLatestGeneration,
            needsRetryLatest = false,
            historyErrorText = null,
            errorCode = null,
        )
        settleConfirmedSends(confirmed)
    }

    private fun mergeMessages(existing: List<CodingMessage>, incoming: List<CodingMessage>, direction: PageDirection): List<CodingMessage> {
        if (direction == PageDirection.Latest || direction == PageDirection.Refresh) return incoming
        if (existing.isEmpty()) return incoming
        if (incoming.isEmpty()) return existing
        if (direction == PageDirection.Older) {
            val pageIds = incoming.mapTo(hashSetOf()) { it.id }
            return incoming + existing.filterNot { it.id in pageIds }
        }
        val updates = incoming.associateByTo(linkedMapOf()) { it.id }
        return existing.map { updates.remove(it.id) ?: it } + updates.values
    }

    private fun snapshotMessages(result: CodingMessagePageResult, direction: PageDirection): List<CodingMessage> =
        if (result.capabilityState == RemoteHostCapabilityState.Legacy) result.items else mergeMessages(mutableState.value.messages, result.items, direction)

    /**
     * Removes local messages that [page] (which reaches the end of the conversation) now shows and returns them.
     * Only user messages after the position a message was sent at can be that message. [requestNumber] is the
     * history request that returned the page, counted by [historyRequestCount].
     */
    private fun reconcilePendingUserMessages(page: CodingMessagePageResult, requestNumber: Long): List<PendingUserMessage> {
        if (pendingUserMessages.isEmpty()) {
            return emptyList()
        }

        val items = page.items
        val confirmed = mutableListOf<PendingUserMessage>()
        // Sends known to have landed (or still waiting) claim host messages before uncertain ones may.
        val ordered = pendingUserMessages.sortedBy {
            when (it.outcome) {
                PendingSendOutcome.Accepted -> 0
                PendingSendOutcome.InFlight -> 1
                PendingSendOutcome.Uncertain -> 2
            }
        }
        for (pending in ordered) {
            val (positioned, candidates) = pending.candidates(items)
            val available = candidates.filter { it.id !in claimedMessageIds }
            // After its position the first match is the closest to the send; without one the newest is the likeliest.
            val match = if (positioned) available.firstOrNull { pending.isShownAs(it) } else available.lastOrNull { pending.isShownAs(it) }
            val settled = match != null || pending.settlesWithoutText(available, requestNumber)
            if (!settled) continue
            match?.let { claimedMessageIds += it.id }
            pendingUserMessages.remove(pending)
            pending.fallbackJob?.cancel()
            confirmed += pending
        }
        confirmed.forEach { it.confirmed = true }
        if (pendingUserMessages.isEmpty()) claimedMessageIds.clear()
        return confirmed
    }

    /**
     * User messages of [items] that can be this message, and whether they come from its position (those after it)
     * rather than the fallback for an accepted send without one.
     */
    private fun PendingUserMessage.candidates(items: List<CodingMessage>): Pair<Boolean, List<CodingMessage>> {
        val users = items.filter { it.role == CodingMessageRole.User && !it.id.startsWith(LocalUserMessageIdPrefix) }
        val position = position
        if (position != null) {
            val after = position.afterMessageId ?: return true to users
            val index = items.indexOfFirst { it.id == after }
            if (index >= 0) return true to users.filter { items.indexOf(it) > index }
        }
        // Without a usable position only an accepted send, which certainly landed, may match messages it did not
        // see when it was sent; an uncertain one would risk taking an earlier identical message for itself.
        return false to if (outcome == PendingSendOutcome.Accepted) users.filter { it.id !in shownMessageIds } else emptyList()
    }

    /**
     * An accepted message the host may list with other text or not at all (skills add no text): it is settled by a
     * new user message after its position, by the end of its turn (the second turn when it was queued), or after
     * [AttachmentSettleFallbackMillis] at the latest, each seen on a page requested after acceptance.
     */
    private fun PendingUserMessage.settlesWithoutText(candidates: List<CodingMessage>, requestNumber: Long): Boolean {
        if (text.isNotBlank() || outcome != PendingSendOutcome.Accepted || requestNumber <= acceptedAfterRequest) return false
        return candidates.isNotEmpty() ||
            finishedTurns >= (if (queued) 2 else 1) ||
            fallbackElapsed ||
            nowMillis() - acceptedAtMillis >= AttachmentSettleFallbackMillis
    }

    /** Ends the "result unknown" state of sends the history has now confirmed and reports them to the app. */
    private fun settleConfirmedSends(confirmed: List<PendingUserMessage>) {
        val uncertain = confirmed.filter { it.outcome == PendingSendOutcome.Uncertain }
        if (uncertain.isEmpty()) return
        val current = mutableState.value
        if (pendingUserMessages.none { it.outcome == PendingSendOutcome.Uncertain }) {
            mutableState.value = current.copy(
                composerStatusText = current.composerStatusText.takeUnless { it == UncertainSendStatusText },
                errorCode = current.errorCode.takeUnless { it == "send_result_unknown" },
            )
        }
        uncertain.forEach { onUncertainSendConfirmed(CodingConfirmedSend(sessionId, it.text, it.attachments, it.operationId)) }
    }

    private fun appendPendingUserMessages(messages: List<CodingMessage>): List<CodingMessage> {
        if (pendingUserMessages.isEmpty()) {
            return messages
        }

        val knownIds = messages.mapTo(mutableSetOf()) { it.id }
        return messages + pendingUserMessages.map { it.message }.filter { knownIds.add(it.id) }
    }

    private enum class PendingSendOutcome { InFlight, Accepted, Uncertain }

    /** A message sent from this phone that the host history does not show yet. */
    private class PendingUserMessage(
        val message: CodingMessage,
        val text: String,
        val attachments: List<CodingInputAttachment>,
        val operationId: String?,
        /** Host messages on screen when it was sent; a fallback for accepted sends whose position is unknown. */
        val shownMessageIds: Set<String>,
    ) {
        var outcome = PendingSendOutcome.InFlight
        var position: CodingHistoryPosition? = null
        /** The last history request started before the host accepted this send. */
        var acceptedAfterRequest = Long.MAX_VALUE
        var acceptedAtMillis = Long.MAX_VALUE
        var queued = false
        /** Turns that finished since it was sent, by turn ID; reports without an ID count one each. */
        val finishedTurnKeys = mutableSetOf<String>()
        var anonymousFinishedTurns = 0
        val finishedTurns: Int get() = finishedTurnKeys.size + anonymousFinishedTurns
        var fallbackJob: Job? = null
        var fallbackElapsed = false
        /** Set once the history showed this message, even while its send request is still waiting. */
        var confirmed = false

        fun isShownAs(remote: CodingMessage): Boolean {
            val remoteText = remote.content.replace("\r\n", "\n")
            if (text.isBlank()) {
                // Windows lists attached files as "Attached 1 file: <name>"; skills add nothing to match.
                val mentions = attachments.filter { it.kind == CodingAttachmentKind.Plugin }
                return mentions.isNotEmpty() && mentions.size == attachments.size && mentions.all { attachment ->
                    listOfNotNull(attachment.name, attachment.displayName).any { it.isNotBlank() && remoteText.contains(it) }
                }
            }
            if (remote.contentTruncated) {
                val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                if (remote.contentVersion == "c1." + Base64.getUrlEncoder().withoutPadding().encodeToString(hash)) return true
            }
            val localText = text.replace("\r\n", "\n")
            // Windows lists attached files after the typed text ("text\nAttached 1 file: …").
            return (!remote.contentTruncated && remoteText == localText) ||
                (attachments.isNotEmpty() && remoteText.startsWith("$localText\n"))
        }
    }

    /** [Refresh] is the latest page loaded quietly before a send. */
    private enum class PageDirection { Refresh, Older, Newer, Latest }

    private fun PageDirection.failureSubject(): String = when (this) {
        PageDirection.Older -> "加载更早消息"
        PageDirection.Newer -> "加载更新消息"
        PageDirection.Latest -> "转到底部"
        PageDirection.Refresh -> "消息刷新"
    }

    private companion object {
        const val LocalUserMessageIdPrefix = "local-user-"
        const val QueuedStatusText = "消息已排队"
        /** After this long an accepted attachment-only message stops waiting to be listed. */
        const val AttachmentSettleFallbackMillis = 5 * 60_000L
        /** How long a send waits to learn where the conversation ends. */
        const val QuickTailMillis = 4_000L
        val UncertainSendErrorCodes = setOf("request_timeout", "operation_outcome_unknown")
        val InvalidatedCursorErrorCodes = setOf("history_changed", "invalid_cursor")
    }

    private fun RemoteEventPayload.nextNotice(current: CodingConversationState, id: String?, turnId: String?): TurnNotice? {
        if (payload.optBoolean("turnStarted") || eventType == repository.mode.event("message.completed")) return null
        val kind = payload.optString("noticeKind")
        val previous = current.turnNotice
        val text = turnNoticeText(kind) ?: return if (
            previous == null && !current.stopping && eventType == repository.mode.event("message.failed")
        ) {
            // Older hosts send the same event for a failure and a user interruption.
            TurnNotice(null, turnId, "legacy", "本轮已停止或失败，请在电脑端查看详情。")
        } else previous?.takeUnless {
            // Another turn is running (old hosts send no turnStarted), or the retry got through.
            eventType == repository.mode.event("session.updated") && turnId != null && it.turnId != null &&
                ((it.kind == "legacy" && it.turnId != turnId) || (it.kind == "retrying" && it.turnId == turnId))
        }
        if (kind == "failed" && id != null && previous?.id == id) return previous
        return TurnNotice(id, turnId, kind, text).takeUnless { it.coveredBy(current.messages) }
    }

    private fun RemoteEventPayload.isCurrentConversationEvent(): Boolean {
        val eventSessionId = payload.optString("sessionId")
        if (eventSessionId != sessionId) {
            return false
        }

        return eventType == repository.mode.event("session.updated") ||
            eventType == repository.mode.event("goal.updated") ||
            eventType == repository.mode.event("message.completed") ||
            eventType == repository.mode.event("message.failed")
    }

    private fun RemoteEventPayload.isHistoryChangedEvent(): Boolean =
        payload.optString("sessionId") == sessionId && eventType == repository.mode.event("session.history.changed")

    private fun RemoteEventPayload.isCurrentGenerationFinishedEvent(): Boolean {
        return eventType == repository.mode.event("message.completed") ||
            eventType == repository.mode.event("message.failed")
    }
}
