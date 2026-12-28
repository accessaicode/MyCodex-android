package com.mycodex.mobile

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal data class RecentSession(
    val target: String, val targetName: String, val mode: String, val workspace: String?,
    val workspaceName: String?, val session: String, val title: String,
)

internal class RecentSessions(private val preferences: SharedPreferences, private val account: String) {
    private fun JSONObject.session() = RecentSession(getString("target"), getString("targetName"), getString("mode"),
        optString("workspace").ifBlank { null }, optString("workspaceName").ifBlank { null },
        getString("session"), getString("title"))

    private fun RecentSession.json() = JSONObject().put("target", target).put("targetName", targetName)
        .put("mode", mode).put("workspace", workspace).put("workspaceName", workspaceName)
        .put("session", session).put("title", title)

    fun list(): List<RecentSession> {
        val rows = try { JSONArray(preferences.getString(account, "[]")) }
            catch (_: org.json.JSONException) { return emptyList() }
        return (0 until rows.length()).mapNotNull { index ->
            try { rows.optJSONObject(index)?.session() } catch (_: org.json.JSONException) { null }
        }
    }

    fun lastForTarget(target: String, mode: String? = null): RecentSession? {
        val key = "$account/$target/${mode ?: "latest"}"
        val saved = preferences.getString(key, null)?.let {
            try { JSONObject(it).session() } catch (_: org.json.JSONException) { null }
        }
        return saved?.takeIf { it.target == target && (mode == null || it.mode == mode) }
            ?: list().firstOrNull { it.target == target && (mode == null || it.mode == mode) }
    }

    fun record(entry: RecentSession, rememberForTarget: Boolean = true): List<RecentSession> {
        val rows = (listOf(entry) + list()).distinctBy { Triple(it.target, it.mode, it.session) }.take(3)
        val serialized = entry.json().toString()
        val edit = preferences.edit().putString(account, JSONArray(rows.map { it.json() }).toString())
        if (rememberForTarget) {
            edit.putString("$account/${entry.target}/latest", serialized)
                .putString("$account/${entry.target}/${entry.mode}", serialized)
        }
        edit.apply()
        return rows
    }

    /** Forgets this account's recent sessions and per-target "last session" entries, e.g. after the account is deleted. */
    fun purge() {
        val edit = preferences.edit()
        recentSessionKeys(preferences.all.keys, account).forEach { edit.remove(it) }
        check(edit.commit()) { "recent_sessions_purge_failed" }
    }
}

/** The list stored under the account id and the "account/target/mode" entries. Other accounts' keys never match. */
internal fun recentSessionKeys(keys: Collection<String>, account: String): List<String> =
    keys.filter { it == account || it.startsWith("$account/") }
