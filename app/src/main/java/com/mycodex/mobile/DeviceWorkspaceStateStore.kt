package com.mycodex.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import com.mycodex.mobile.coding.CodingDraftViewModel
import com.mycodex.mobile.coding.draftSessionKey
import com.mycodex.mobile.coding.parkedSessionKey
import java.util.Base64

/** Separate from pairing storage: never rewrites keys, bindings, pins, or device preferences. */
internal class DeviceWorkspaceStateStore(
    private val read: (String) -> String?,
    private val write: (String, String) -> Boolean,
    private val writeInBackground: (String, String) -> Unit,
) {
    constructor(read: (String) -> String?, write: (String, String) -> Boolean) :
        this(read, write, { key, value -> write(key, value) })
    constructor(context: Context) : this(
        read = { key -> context.getSharedPreferences("device_workspace_state", Context.MODE_PRIVATE).getString(key, null) },
        write = { key, value -> context.getSharedPreferences("device_workspace_state", Context.MODE_PRIVATE).edit().putString(key, value).commit() },
        writeInBackground = { key, value -> context.getSharedPreferences("device_workspace_state", Context.MODE_PRIVATE).edit().putString(key, value).apply() },
    )
    fun load(account: String, hostId: String): JSONObject? = read(workspaceKey(account, hostId))?.let { encoded ->
        JSONObject(encoded).also { value ->
            // Validate the entire retained document before changing selection or any live draft.
            CodingDraftViewModel().restore(value.optJSONObject("coding"))
            CodingDraftViewModel().restore(value.optJSONObject("office"))
            listOf("codingWorkspaceIndex", "codingWorkspaceOffset", "codingSessionIndex", "codingSessionOffset", "officeSessionIndex", "officeSessionOffset")
                .forEach { require(value.optInt(it) >= 0) }
        }
    }
    fun save(account: String, hostId: String, state: JSONObject) {
        require(hostId.isNotBlank())
        check(write(workspaceKey(account, hostId), state.toString())) { "workspace_state_save_failed" }
    }
    /** For autosaves while typing: queues the write off the UI thread. Saves that must land before going on use [save]. */
    fun saveInBackground(account: String, hostId: String, state: JSONObject) {
        require(hostId.isNotBlank())
        writeInBackground(workspaceKey(account, hostId), state.toString())
    }
    fun saveNoticeDrafts(account: String, drafts: JSONObject) {
        check(write("notice_" + key(account), drafts.toString())) { "notice_context_save_failed" }
    }
    fun noticeDrafts(account: String): JSONObject? = read("notice_" + key(account))
        ?.takeIf(String::isNotEmpty)?.let(::JSONObject)
    fun hasSavedNoticeDrafts(account: String, host: String): Boolean {
        val saved = load(account, host) ?: return false
        val original = noticeDrafts(account) ?: return false
        return listOf("coding", "office").all { mode ->
            val draft = original.optJSONObject(mode) ?: return false
            saved.optJSONObject(mode)?.toString() == draft.toString()
        }
    }

    fun clearNoticeDrafts(account: String) = writeInBackground("notice_" + key(account), "")

    companion object {
        private const val PREFERENCES = "device_workspace_state"
        private fun key(id: String) = "host_" + Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray(Charsets.UTF_8))
        private fun workspaceKey(account: String, hostId: String): String {
            require(account.isNotBlank() && hostId.isNotBlank())
            return key(account) + "/" + key(hostId)
        }

        /** Every stored key that belongs to [account]: each target's workspace and the notice draft backup. */
        fun accountKeys(keys: Collection<String>, account: String): List<String> {
            val workspaces = key(account) + "/"
            val notice = "notice_" + key(account)
            return keys.filter { it.startsWith(workspaces) || it == notice }
        }

        /** Removes the drafts, pages and notice backup of a deleted account. Other accounts are untouched. */
        fun purgeAccount(context: Context, account: String) {
            val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            val edit = preferences.edit()
            accountKeys(preferences.all.keys, account).forEach { edit.remove(it) }
            check(edit.commit()) { "workspace_state_purge_failed" }
        }

        fun migrateOwnedLegacy(context: Context, account: String, ownedHosts: List<String>) {
            val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            // Only bindings already present at upgrade can establish ownership of unscoped legacy data.
            if (preferences.contains("account_scoped")) return
            val edit = preferences.edit()
            ownedHosts.forEach { host ->
                preferences.getString(key(host), null)?.let { old ->
                    val scoped = workspaceKey(account, host)
                    if (!preferences.contains(scoped)) edit.putString(scoped, old)
                    edit.remove(key(host))
                }
            }
            check(edit.putBoolean("account_scoped", true).commit())
        }
    }
}


// The notice can point straight back into the open conversation. In that case its newest draft is already live.
// On the same computer, sends left unresolved during the notice keep their operation IDs (parked by session).
internal fun restoreNoticeDraft(draft: CodingDraftViewModel, original: JSONObject?, sameHost: Boolean) {
    if (!sameHost || draft.snapshot().optString("conversation") != original?.optString("conversation")) {
        if (sameHost) draft.restoreKeepingUnresolvedSends(original) else draft.restore(original)
    }
}

/** Whether a draft snapshot holds something the user would lose: text, attachments or a send not yet confirmed. */
internal fun draftHasContent(draft: JSONObject?): Boolean = draft != null &&
    (draft.optString("text").isNotBlank() || (draft.optJSONArray("attachments")?.length() ?: 0) > 0 ||
        draft.optBoolean("uncertainSend") || draft.optJSONObject("submission") != null)

/** The navigation fields that pick each mode's conversation; the rest of the navigation is the page itself. */
private val NoticeModeNavigation = mapOf(
    "coding" to listOf("codingWorkspaceId", "codingWorkspaceTitle", "codingSessionId", "codingSessionTitle"),
    "office" to listOf("officeWorkspaceId", "officeWorkspaceTitle", "officeSessionId", "officeSessionTitle"),
)

/**
 * What ending a notice context outside Back writes into the origin's record: [record] is null when [saved] stays as
 * it is. [droppedModes] lists modes ("coding", "office") whose pre-notice draft was not kept because the notice-era
 * draft of the same mode also had content; the caller must tell the user.
 */
internal data class NoticeOriginMerge(val record: JSONObject?, val droppedModes: List<String>)

/**
 * Decides per mode between the pre-notice draft ([drafts]) and the notice-era draft in [saved], the origin's record:
 * - a saved draft still bound to the original conversation is the newer copy and is kept;
 * - a notice-era draft with content is kept (if the pre-notice draft of that mode had content too, it is reported);
 * - otherwise a pre-notice draft with content is written back with that mode's conversation from before the notice.
 * The page before the notice ([route]) comes back too, as Back would, unless a notice-era draft with content is kept;
 * then the notice-era page stays. Nothing is written when no pre-notice draft needs restoring.
 */
internal fun mergeNoticeOrigin(saved: JSONObject?, drafts: JSONObject, route: JSONObject): NoticeOriginMerge {
    val restore = mutableListOf<String>()
    val emptyOnBothSides = mutableListOf<String>()
    val noticeEraKept = mutableListOf<String>()
    val dropped = mutableListOf<String>()
    for (mode in NoticeModeNavigation.keys) {
        val original = drafts.optJSONObject(mode)
        val current = saved?.optJSONObject(mode)
        if (current != null && original != null && current.optString("conversation") == original.optString("conversation")) continue
        when {
            draftHasContent(current) -> {
                noticeEraKept += mode
                if (draftHasContent(original)) dropped += mode
            }
            draftHasContent(original) -> restore += mode
            original != null -> emptyOnBothSides += mode
        }
    }
    // An unresolved send's operation ID is what makes resending it safe, so it outlives whichever draft is kept.
    // The notice-era draft is the live draft carried through the notice: its parked sends are the current ones (a
    // send resolved meanwhile is gone from it), so the pre-notice draft only adds its own send, parked under its
    // session when that draft is dropped.
    val parkFromDropped = dropped.filter { mode -> ownParkedSend(drafts.optJSONObject(mode)) != null }
    if (restore.isEmpty() && parkFromDropped.isEmpty()) return NoticeOriginMerge(null, dropped)
    val record = JSONObject((saved ?: JSONObject()).toString())
    for (mode in parkFromDropped) {
        record.put(mode, withParked(record.getJSONObject(mode), listOfNotNull(ownParkedSend(drafts.getJSONObject(mode)))))
    }
    if (restore.isEmpty()) return NoticeOriginMerge(record, dropped)
    val origin = JSONObject(route.toString()).apply { remove("noticeAccount") }
    val originPage = noticeEraKept.isEmpty()
    // Back would also have brought back the reading position of a mode with nothing typed on either side.
    val fromOrigin = if (originPage) restore + emptyOnBothSides else restore
    val navigation = if (originPage) origin else JSONObject((record.optJSONObject("navigation") ?: JSONObject()).toString())
    for (mode in fromOrigin) {
        // The notice-era draft being replaced holds the current parked sends (including any from other chats of the
        // notice); they replace the pre-notice list, without a copy of the restored draft's own send.
        val restored = JSONObject(drafts.getJSONObject(mode).toString())
        val noticeEra = record.optJSONObject(mode)
        if (noticeEra != null) restored.put("parkedSubmissions", JSONArray(parkedOf(noticeEra)))
        record.put(mode, withParked(restored, emptyList()))
        for (field in NoticeModeNavigation.getValue(mode)) {
            if (origin.has(field)) navigation.put(field, origin.get(field)) else navigation.remove(field)
        }
    }
    return NoticeOriginMerge(record.put("navigation", navigation), dropped)
}

private fun parkedOf(draft: JSONObject?): List<JSONObject> =
    draft?.optJSONArray("parkedSubmissions")?.let { list -> (0 until list.length()).mapNotNull(list::optJSONObject) }.orEmpty()

/** A saved draft's own unresolved send as a parked entry under its session, or null. */
private fun ownParkedSend(draft: JSONObject?): JSONObject? {
    val submission = draft?.optJSONObject("submission") ?: return null
    val key = draftSessionKey(draft) ?: return null
    return JSONObject(submission.toString()).put("sessionKey", key)
}

/**
 * [draft] with [extra] parked sends added: keyed by session, the newest per session, at most 20, as the draft itself
 * keeps them, and never a copy of the draft's own send (by session or operation ID).
 */
private fun withParked(draft: JSONObject, extra: List<JSONObject>): JSONObject {
    val own = draft.optJSONObject("submission")
    val ownKey = own?.let { draftSessionKey(draft) }
    val ownOperation = own?.optString("operationId")
    val merged = (parkedOf(draft) + extra)
        .mapNotNull { entry -> parkedSessionKey(entry)?.let { key -> JSONObject(entry.toString()).apply { remove("conversation") }.put("sessionKey", key) } }
        .filter { it.optString("operationId").isNotEmpty() }
        .filterNot { it.optString("sessionKey") == ownKey || it.optString("operationId") == ownOperation }
        .sortedByDescending { it.optLong("createdAt") }
        .distinctBy { it.optString("sessionKey") }
        .take(20)
    return draft.put("parkedSubmissions", JSONArray(merged))
}
