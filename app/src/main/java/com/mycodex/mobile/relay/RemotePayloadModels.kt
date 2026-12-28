package com.mycodex.mobile.relay

import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.util.UUID

data class RemoteCommandPayload(
    val requestId: String = newRemoteRequestId(),
    val operationId: String? = null,
    val commandType: String,
    val payload: JSONObject = JSONObject(),
    val timeoutMillis: Long? = null,
    val keepConnectionOnTimeout: Boolean = false,
)

data class RemoteEventPayload(
    val requestId: String?,
    val operationId: String?,
    val eventType: String,
    val payload: JSONObject = JSONObject(),
    val errorCode: String? = null,
    val replayed: Boolean = false,
    val sourceVersion: Int? = null,
)

interface RemoteCommandGateway {
    suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload?

    /** Forgets the operation ID kept for an uncertain write once the app knows it landed; see [PendingRemoteWrites.forget]. */
    fun forgetPendingWrite(command: RemoteCommandPayload) = Unit
}

interface RemoteEventSource {
    val remoteEvents: Flow<RemoteEventPayload>
}

internal fun pendingInteractionEvents(event: RemoteEventPayload?): List<RemoteEventPayload>? {
    if (event == null || event.errorCode != null || event.eventType != "interaction.pending.list.result") return null
    val items = event.payload.optJSONArray("events") ?: return null
    return (0 until items.length()).mapNotNull { index ->
        val item = items.getJSONObject(index)
        val type = item.getString("eventType")
        // A newer Windows build may list interaction kinds this app does not handle yet; skip them.
        if (type !in PendingInteractionRequestedTypes) return@mapNotNull null
        RemoteEventPayload(
            item.nonBlankString("requestId"),
            item.nonBlankString("operationId"),
            type,
            item.getJSONObject("payload"),
        )
    }
}

internal val PendingInteractionRequestedTypes = setOf("approval.requested", "tool.input.requested", "plan.execution.requested")

internal fun JSONObject.nonBlankString(name: String): String? = (opt(name) as? String)?.takeIf { it.isNotBlank() }

internal fun RemoteEventPayload.finishedTurnKey(): String? =
    payload.nonBlankString("turnId") ?: operationId?.takeIf(String::isNotBlank) ?: payload.nonBlankString("messageId")

internal fun RemoteEventPayload.interactionRequestId(): String = payload.nonBlankString("requestId") ?: requestId.orEmpty()

/** Serializes live completions and snapshot replay; tombstones last only for one refresh. */
internal class PendingInteractionReplay {
    private var generation = 0L
    private var active = false
    private val completed = mutableSetOf<String>()

    @Synchronized fun begin(): Long {
        completed.clear()
        active = true
        return ++generation
    }

    @Synchronized fun live(event: RemoteEventPayload, publish: (RemoteEventPayload) -> Unit) {
        if (active && event.eventType in setOf("approval.completed", "tool.input.completed", "plan.execution.completed")) {
            completed += key(event)
        }
        publish(event)
    }

    @Synchronized fun replay(token: Long, event: RemoteEventPayload, publish: (RemoteEventPayload) -> Unit) {
        if (active && generation == token && key(event) !in completed) publish(event)
    }

    @Synchronized fun end(token: Long) {
        if (generation == token) { active = false; completed.clear() }
    }

    private fun key(event: RemoteEventPayload): String = event.eventType.substringBeforeLast('.') + ":" + event.interactionRequestId()
}

internal fun newRemoteRequestId(): String {
    return "android-request-${UUID.randomUUID().toString().replace("-", "")}"
}
