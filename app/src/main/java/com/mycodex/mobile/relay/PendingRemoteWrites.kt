package com.mycodex.mobile.relay

import android.content.SharedPreferences
import com.mycodex.mobile.devices.DeviceBinding
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * Durable operation IDs for writes the host must apply at most once. The same action on the same target reuses its ID
 * until the host answers it, across reconnects and app restarts. Hosts reject IDs older than 30 days
 * (`operation_expired`), so an entry is only reused within [RetentionMillis] of its creation.
 *
 * A command that already names its operation is not tracked here: message sends take theirs from the draft that is
 * being sent, because an identical payload typed again later is a new message, not a retry.
 */
class PendingRemoteWrites(
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Pending(val key: String, val operation: String)

    private data class Record(val operation: String, val createdAt: Long)

    @Synchronized
    fun prepare(binding: DeviceBinding, command: RemoteCommandPayload): Pending? {
        if (command.commandType !in protectedCommands || command.operationId != null) return null
        val key = key(binding, command)
        val current = now()
        val edit = prefs.edit()
        var existing: Record? = null
        for ((storedKey, value) in prefs.all) {
            if (!StoredKey.matches(storedKey)) continue
            val record = read(value)
            if (record == null || current - record.createdAt > RetentionMillis) edit.remove(storedKey)
            else if (storedKey == key) existing = record
        }
        val operation = existing?.operation ?: newOperationId(current)
        if (existing == null) edit.putString(key, JSONObject().put("operation", operation).put("time", current).toString())
        check(edit.commit())
        return Pending(key, operation)
    }

    /** Only an answer that names this operation and is not an uncertain outcome retires the ID. */
    @Synchronized
    fun acknowledge(pending: Pending, response: RemoteEventPayload?) {
        if (response == null) return
        // The host never accepts an expired ID again, so the next attempt of the same action needs a fresh one.
        val expired = response.errorCode == "operation_expired" && response.operationId.let { it == null || it == pending.operation }
        if (!expired && (response.eventType == "system.error" || response.operationId != pending.operation ||
                response.errorCode in setOf("operation_outcome_unknown", "operation_conflict", "operation_expired"))
        ) return
        if (read(prefs.all[pending.key])?.operation == pending.operation) check(prefs.edit().remove(pending.key).commit())
    }

    /**
     * Drops the remembered ID for [command] on [binding], e.g. once history shows an uncertain send actually landed, so
     * a later identical action is sent as a new operation instead of replaying the earlier outcome.
     */
    @Synchronized
    fun forget(binding: DeviceBinding, command: RemoteCommandPayload) {
        if (command.commandType !in protectedCommands) return
        val key = key(binding, command)
        // Called from the UI thread; apply() keeps disk I/O off it. A lost forget only keeps the earlier behaviour.
        if (prefs.contains(key)) prefs.edit().remove(key).apply()
    }

    companion object {
        /** One day short of the host's 30-day limit so a reused ID is never refused as expired. */
        const val RetentionMillis = 29L * 24 * 60 * 60 * 1000

        private val StoredKey = Regex("[0-9a-f]{64}")
        private val OperationPattern = Regex("v2\\.([1-9][0-9]{0,15})\\.[0-9a-f]{32}")

        /** A new operation ID, `v2.<UTC Unix seconds>.<32 lowercase hex>`, as the host expects. */
        fun newOperationId(nowMillis: Long): String =
            "v2." + (nowMillis / 1000L) + "." + UUID.randomUUID().toString().replace("-", "")

        /** When [operation] was created, or null when it is not a valid operation ID. */
        fun operationCreatedAtMillis(operation: String): Long? =
            OperationPattern.matchEntire(operation)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 1000L }

        private val protectedCommands = setOf("coding.message.send", "office.message.send", "coding.session.create", "office.session.create",
            "coding.session.goal.set", "coding.session.goal.clear", "office.session.goal.set", "office.session.goal.clear",
            "approval.respond", "tool.input.respond", "tool.input.cancel", "plan.execution.respond")

        private fun key(binding: DeviceBinding, command: RemoteCommandPayload): String {
            val identity = listOf(binding.tenantId, binding.hostId, binding.deviceId, command.commandType, canonical(command.payload)).joinToString("\n")
            return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }

        /** Current entries are `{"operation","time"}`; older builds stored the bare ID, whose seconds give its age. */
        private fun read(value: Any?): Record? {
            val text = value as? String ?: return null
            return try {
                if (text.startsWith("{")) {
                    val json = JSONObject(text)
                    val operation = json.getString("operation")
                    if (!OperationPattern.matches(operation)) null else Record(operation, json.getLong("time"))
                } else {
                    val seconds = OperationPattern.matchEntire(text)?.groupValues?.get(1)?.toLongOrNull() ?: return null
                    Record(text, seconds * 1000L)
                }
            } catch (_: Exception) {
                // org.json's JSONException is a checked exception on Android (a RuntimeException only on the JVM).
                null
            }
        }

        private fun canonical(value: Any?): String = when (value) {
            is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
            is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
            is String -> JSONObject.quote(value)
            else -> value.toString()
        }
    }
}
