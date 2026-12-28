package com.mycodex.mobile.coding

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.mycodex.mobile.relay.PendingRemoteWrites
import org.json.JSONArray
import org.json.JSONObject

/**
 * A message send of this draft whose outcome is not known yet: in flight, or uncertain after a timeout, a lost
 * reply or a restart. Saved with the draft, so it survives rotation and process death.
 *
 * [operationId] is the host's at-most-once key for the message. Only sending this same text and these same
 * attachments again reuses it; any other send of the draft is a new message with a new ID.
 */
data class CodingDraftSubmission(
    val operationId: String,
    val text: String,
    val attachments: List<CodingInputAttachment>,
    val createdAtMillis: Long,
    /** Where the history ended when the message was sent; null until known. */
    val position: CodingHistoryPosition? = null,
)

class CodingDraftViewModel : ViewModel() {
    private var boundConversation: String? = null
    /** The bound conversation without its workspace: what unresolved sends are parked under (see [bindConversation]). */
    private var boundSessionKey: String? = null
    var readingMessageId by mutableStateOf<String?>(null)
    var readingOffset by mutableStateOf(0)
    /** The messages folded or unfolded in this chat, by ID. The reading position depends on them, so they are kept together. */
    var messageExpansion by mutableStateOf<Map<String, Boolean>>(emptyMap())
        private set

    /** Only the latest ones are kept: they are saved with every draft, and one chat can go on for months. */
    fun setMessageExpanded(messageId: String, expanded: Boolean) {
        val all = messageExpansion - messageId + (messageId to expanded)
        // Folding the message being read would move the reader.
        messageExpansion = all - all.keys.filter { it != readingMessageId }
            .take((all.size - MaxMessageExpansions).coerceAtLeast(0)).toSet()
    }
    var workspaceRestored = false

    private var composerText by mutableStateOf("")
    private var composerAttachments by mutableStateOf<List<CodingInputAttachment>>(emptyList())

    /** Editing the composer away from an unresolved send makes the next send a new message. */
    var text: String
        get() = composerText
        set(value) {
            if (value == composerText) return
            composerText = value
            dropSubmissionIfChanged()
        }
    var attachments: List<CodingInputAttachment>
        get() = composerAttachments
        set(value) {
            if (value == composerAttachments) return
            composerAttachments = value
            dropSubmissionIfChanged()
        }
    var sessionCreateTitle by mutableStateOf("")
    var forkTitle by mutableStateOf("")

    /** Shows "发送结果待确认" until the outcome of the last send is known. */
    var uncertainSend by mutableStateOf(false)

    var submission by mutableStateOf<CodingDraftSubmission?>(null)
        private set

    /**
     * Unresolved sends of other conversations of this mode, by session key. Opening another session keeps them, so
     * coming back shows the uncertain message again and sending it again reuses its operation ID.
     */
    private var parkedSubmissions by mutableStateOf<Map<String, CodingDraftSubmission>>(emptyMap())

    /**
     * A send of a build before draft submissions whose outcome is unknown: its operation ID is in the connection's
     * payload-keyed table, so the next send of this draft goes without an explicit ID to reuse it.
     */
    val tableKeyedUncertainSend: Boolean
        get() = uncertainSend && submission == null

    /**
     * Binds the composer to [conversation]. Unresolved sends are parked under [sessionKey], the device, mode and
     * session without the workspace: a chat opened from a notice may not know its workspace, and the same session
     * must find its send either way.
     */
    fun bindConversation(
        conversation: String,
        nowMillis: Long = System.currentTimeMillis(),
        sessionKey: String = conversationSessionKey(conversation),
    ) {
        if (boundConversation == conversation) {
            boundSessionKey = sessionKey
            return
        }
        val leaving = boundSessionKey
        if (boundConversation != null) {
            if (leaving != null) submission?.let { park(leaving, it, nowMillis) }
            clearComposer()
            clearThreadTitles()
        }
        boundConversation = conversation
        boundSessionKey = sessionKey
        val parked = parkedSubmissions[sessionKey]
        if (parked != null && submission == null && !uncertainSend && composerText.isBlank() && composerAttachments.isEmpty()) {
            parkedSubmissions = parkedSubmissions - sessionKey
            if (nowMillis - parked.createdAtMillis <= PendingRemoteWrites.RetentionMillis) {
                // The composer comes back as it was sent, with the banner and the operation ID of that send.
                composerText = parked.text
                composerAttachments = parked.attachments
                submission = parked
                uncertainSend = true
            }
        }
    }

    private fun park(sessionKey: String, submission: CodingDraftSubmission, nowMillis: Long) {
        parkedSubmissions = boundedParked(parkedSubmissions + (sessionKey to submission), nowMillis)
    }

    private fun boundedParked(parked: Map<String, CodingDraftSubmission>, nowMillis: Long): Map<String, CodingDraftSubmission> =
        parked.filterValues { nowMillis - it.createdAtMillis <= PendingRemoteWrites.RetentionMillis }
            .entries.sortedByDescending { it.value.createdAtMillis }
            .take(MaxParkedSubmissions)
            .associate { it.key to it.value }

    /** Forgets every parked copy of the send [operationId]: it was answered or confirmed. */
    private fun unpark(operationId: String) {
        if (parkedSubmissions.values.any { it.operationId == operationId }) {
            parkedSubmissions = parkedSubmissions.filterValues { it.operationId != operationId }
        }
    }

    /**
     * Restores [original] (Back from a notice on the same computer) without losing unresolved sends made since it was
     * saved: the live draft's parked sends and its own unresolved send (under its session) are carried over, the
     * newest per session.
     */
    fun restoreKeepingUnresolvedSends(original: JSONObject?, nowMillis: Long = System.currentTimeMillis()) {
        val carried = parkedSubmissions.toMutableMap()
        val liveKey = boundSessionKey
        val live = submission
        if (liveKey != null && live != null) carried[liveKey] = live
        restore(original)
        var merged = parkedSubmissions
        for ((key, value) in carried) {
            val existing = merged[key]
            if (existing == null || value.createdAtMillis >= existing.createdAtMillis) merged = merged + (key to value)
        }
        parkedSubmissions = boundedParked(withoutOwnSend(merged), nowMillis)
    }

    /** [parked] without copies of this draft's own send, which it keeps as [submission]. */
    private fun withoutOwnSend(parked: Map<String, CodingDraftSubmission>): Map<String, CodingDraftSubmission> {
        val own = submission ?: return parked
        return parked.filter { (key, value) -> key != boundSessionKey && value.operationId != own.operationId }
    }

    /**
     * Records that [text] and [attachments] are about to be sent and returns the submission to send them with. Sending
     * the same message again while its earlier send is unresolved reuses that operation (hosts refuse IDs older than
     * 30 days, so only within [PendingRemoteWrites.RetentionMillis]); anything else gets a new operation ID.
     */
    fun beginSubmission(
        text: String,
        attachments: List<CodingInputAttachment>,
        nowMillis: Long = System.currentTimeMillis(),
    ): CodingDraftSubmission {
        val submittedText = text.trim()
        // A clock set back makes the age negative; the host only refuses IDs that are too old.
        val reusable = submission?.takeIf {
            it.text == submittedText && it.attachments == attachments &&
                nowMillis - it.createdAtMillis <= PendingRemoteWrites.RetentionMillis
        }
        val next = reusable ?: CodingDraftSubmission(
            operationId = PendingRemoteWrites.newOperationId(nowMillis),
            text = submittedText,
            attachments = attachments,
            createdAtMillis = nowMillis,
        )
        submission = next
        uncertainSend = true
        return next
    }

    /** Keeps the first known history position of [operationId]: the message, if it landed, comes after it. */
    fun recordSubmissionPosition(operationId: String, position: CodingHistoryPosition) {
        val current = submission ?: return
        if (current.operationId == operationId && current.position == null) submission = current.copy(position = position)
    }

    /** The host answered the send of [operationId] with a rejection; the draft stays for editing. */
    fun rejectSubmission(operationId: String) {
        unpark(operationId)
        if (submission?.operationId != operationId) return
        submission = null
        uncertainSend = false
    }

    /**
     * The history shows the uncertain send [operationId] (null: a send without a draft submission), so it landed. Only
     * that send ends: a newer send of the same words keeps its own submission.
     */
    fun confirmSubmission(operationId: String?, text: String, attachments: List<CodingInputAttachment>) {
        val current = submission
        when {
            operationId == null -> if (current == null && uncertainSend) clearAccepted(text.trim(), attachments)
            current?.operationId == operationId -> clearAccepted(text.trim(), attachments)
            else -> unpark(operationId)
        }
    }

    fun snapshot(): JSONObject = JSONObject()
        .put("conversation", boundConversation)
        .put("sessionKey", boundSessionKey)
        .put("text", text)
        .put("readingMessageId", readingMessageId).put("readingOffset", readingOffset)
        .put("messageExpansion", JSONObject(messageExpansion))
        .put("sessionCreateTitle", sessionCreateTitle)
        .put("forkTitle", forkTitle)
        .put("uncertainSend", uncertainSend)
        .put("attachments", attachments.toJson())
        .put("submission", submission?.toJson())
        .put("parkedSubmissions", JSONArray().apply {
            parkedSubmissions.forEach { (key, value) -> put(value.toJson().put("sessionKey", key)) }
        })

    fun restore(snapshot: JSONObject?) {
        clearAll()
        if (snapshot == null) return
        boundConversation = snapshot.optString("conversation").takeIf { it.isNotEmpty() }
        boundSessionKey = draftSessionKey(snapshot)
        readingMessageId = snapshot.optString("readingMessageId").ifBlank { null }
        readingOffset = snapshot.optInt("readingOffset").coerceAtLeast(0)
        messageExpansion = snapshot.optJSONObject("messageExpansion")
            ?.let { saved -> saved.keys().asSequence().associateWith { saved.optBoolean(it) } }.orEmpty()
        composerText = snapshot.optString("text")
        sessionCreateTitle = snapshot.optString("sessionCreateTitle")
        forkTitle = snapshot.optString("forkTitle")
        uncertainSend = snapshot.optBoolean("uncertainSend")
        composerAttachments = (snapshot.optJSONArray("attachments") ?: JSONArray()).toAttachments()
        // A send that was in flight when the app stopped is uncertain now; one that cannot be read is dropped.
        submission = snapshot.optJSONObject("submission")?.toSubmission()
        if (submission != null) uncertainSend = true
        val parked = snapshot.optJSONArray("parkedSubmissions") ?: JSONArray()
        parkedSubmissions = withoutOwnSend((0 until parked.length()).mapNotNull { index ->
            val item = parked.optJSONObject(index) ?: return@mapNotNull null
            val key = parkedSessionKey(item) ?: return@mapNotNull null
            item.toSubmission()?.let { key to it }
        }.toMap())
    }

    fun clearAccepted(text: String, attachments: List<CodingInputAttachment>) {
        submission?.let { unpark(it.operationId) }
        submission = null
        uncertainSend = false
        if (this.text.trim() == text) this.text = ""
        if (this.attachments == attachments) this.attachments = emptyList()
    }

    fun clearComposer() {
        submission = null
        uncertainSend = false
        text = ""
        attachments = emptyList()
        boundConversation = null
        boundSessionKey = null
        readingMessageId = null
        readingOffset = 0
        messageExpansion = emptyMap()
    }

    fun clearSessionCreateTitle() {
        sessionCreateTitle = ""
    }

    fun clearThreadTitles() {
        forkTitle = ""
    }

    fun clearAll() {
        clearComposer()
        clearSessionCreateTitle()
        clearThreadTitles()
        parkedSubmissions = emptyMap()
    }

    private fun dropSubmissionIfChanged() {
        val current = submission
        // A send without a submission (from an older build) is unknown, so any edit leaves it behind as well.
        if (current == null || composerText.trim() != current.text || composerAttachments != current.attachments) {
            submission = null
            uncertainSend = false
        }
    }

    private fun CodingDraftSubmission.toJson(): JSONObject = JSONObject()
        .put("operationId", operationId)
        .put("text", text)
        .put("attachments", attachments.toJson())
        .put("createdAt", createdAtMillis)
        .put("positionKnown", position != null)
        .put("afterMessageId", position?.afterMessageId)

    private fun JSONObject.toSubmission(): CodingDraftSubmission? = try {
        val operationId = getString("operationId")
        if (PendingRemoteWrites.operationCreatedAtMillis(operationId) == null) {
            null
        } else {
            CodingDraftSubmission(
                operationId = operationId,
                text = getString("text"),
                attachments = (optJSONArray("attachments") ?: JSONArray()).toAttachments(),
                createdAtMillis = getLong("createdAt"),
                position = if (optBoolean("positionKnown")) CodingHistoryPosition(optionalString("afterMessageId")) else null,
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun List<CodingInputAttachment>.toJson(): JSONArray = JSONArray().apply {
        forEach { item ->
            put(JSONObject()
                .put("kind", item.kind.name).put("type", item.type).put("name", item.name)
                .put("displayName", item.displayName).put("path", item.path)
                .put("enabled", item.enabled).put("installed", item.installed)
                .put("sourceText", item.sourceText).put("scope", item.scope).put("summary", item.summary))
        }
    }

    private fun JSONArray.toAttachments(): List<CodingInputAttachment> = (0 until length()).map { index ->
        val item = getJSONObject(index)
        fun optional(key: String) = if (item.isNull(key)) null else item.optString(key).takeIf { it.isNotEmpty() }
        CodingInputAttachment(
            kind = CodingAttachmentKind.valueOf(item.getString("kind")), type = item.getString("type"),
            name = optional("name"), displayName = item.getString("displayName"), path = item.getString("path"),
            enabled = item.optBoolean("enabled"), installed = item.optBoolean("installed", true),
            sourceText = optional("sourceText"), scope = optional("scope"), summary = optional("summary"),
        )
    }
}

/**
 * Sends the draft's message under its submission's operation ID and keeps that submission in the draft until the
 * outcome is known. [onAccepted] runs when the host accepted it and should clear the draft (see
 * [CodingDraftViewModel.clearAccepted]).
 */
fun CodingConversationController.sendDraft(
    draft: CodingDraftViewModel,
    text: String,
    attachments: List<CodingInputAttachment>,
    nowMillis: Long = System.currentTimeMillis(),
    onPreparing: () -> Unit = {},
    onRejected: () -> Unit = {},
    onUnconfirmed: (Boolean) -> Unit = {},
    onQueued: () -> Unit = {},
    onAccepted: () -> Unit,
) {
    if (!canSend(text.trim(), attachments)) return
    onPreparing()
    if (draft.tableKeyedUncertainSend) {
        // The earlier build kept this send's ID keyed by its payload; sending without one lets the connection reuse it.
        send(text, attachments, onRejected = { draft.uncertainSend = false; onRejected() },
            onUnconfirmed = onUnconfirmed, onQueued = onQueued, onAccepted = onAccepted)
        return
    }
    val submission = draft.beginSubmission(text, attachments, nowMillis)
    // Any other unresolved send of this conversation was left behind when this one began.
    forgetUncertainSendsExcept(setOf(submission.operationId))
    send(
        text,
        attachments,
        operationId = submission.operationId,
        onSending = { position -> draft.recordSubmissionPosition(submission.operationId, position) },
        onRejected = { draft.rejectSubmission(submission.operationId); onRejected() },
        onUnconfirmed = onUnconfirmed,
        onQueued = onQueued,
        onAccepted = onAccepted,
    )
}

private const val MaxParkedSubmissions = 20
private const val MaxMessageExpansions = 200

/**
 * The session key of a conversation key `deviceId:mode:workspaceId:sessionId`: the same without the workspace, which
 * may be a path with colons of its own, so the session is taken from the end.
 */
internal fun conversationSessionKey(conversation: String): String {
    val parts = conversation.split(":")
    return if (parts.size >= 4) "${parts[0]}:${parts[1]}:${parts.last()}" else conversation
}

/** The session key a saved draft is bound to; drafts saved before session keys only have their conversation key. */
internal fun draftSessionKey(draft: JSONObject): String? =
    draft.optionalString("sessionKey") ?: draft.optionalString("conversation")?.let(::conversationSessionKey)

/** The session key of a saved parked send; earlier saves keyed it by conversation. */
internal fun parkedSessionKey(entry: JSONObject): String? =
    entry.optionalString("sessionKey") ?: entry.optionalString("conversation")?.let(::conversationSessionKey)

/** Lets a new controller confirm, from the history, a send the draft still remembers as unresolved. */
fun CodingConversationController.resumeDraftSubmission(draft: CodingDraftViewModel) {
    val submission = draft.submission ?: return
    restoreUncertainSend(submission.text, submission.attachments, submission.operationId, submission.position)
}
