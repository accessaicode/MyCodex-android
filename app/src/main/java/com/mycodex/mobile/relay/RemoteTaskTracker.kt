package com.mycodex.mobile.relay

import com.mycodex.mobile.coding.CodingRemoteMode

internal enum class RemoteTaskEventAction {
    Ignore,
    Refresh,
    Completed,
    Stop,
}

internal class RemoteTaskTracker {
    class Task(val mode: CodingRemoteMode, val sessionId: String, var latestAssistant: String?) {
        var startedAt = System.currentTimeMillis()
        var queued = 0
        val finishedTurns = mutableSetOf<String>()
        var waitingForQueuedTurn = false
        var idleChecks = 0
        var receivedAssistant = false
        var observedRunning = false
        val awaitingStart get() = !observedRunning && !receivedAssistant
    }
    private val tasks = mutableMapOf<RemoteTaskKey, Task>()
    fun activeTasks() = tasks.values.toList()
    fun task(mode: CodingRemoteMode, sessionId: String) = tasks[RemoteTaskKey(mode, sessionId)]

    val hasTasks: Boolean
        get() = tasks.isNotEmpty()

    fun clear() { tasks.clear() }

    fun add(mode: CodingRemoteMode, sessionId: String, latestAssistantMessageId: String?) {
        tasks.getOrPut(RemoteTaskKey(mode, sessionId)) { Task(mode, sessionId, latestAssistantMessageId) }
    }

    fun remove(mode: CodingRemoteMode, sessionId: String) {
        tasks.remove(RemoteTaskKey(mode, sessionId))
    }

    fun handle(event: RemoteEventPayload): RemoteTaskEventAction {
        val sessionId = event.payload.optString("sessionId")
        val task = tasks.keys.firstOrNull { it.sessionId == sessionId && event.eventType.startsWith("${it.mode.eventPrefix}.") }
            ?: return RemoteTaskEventAction.Ignore
        val action = when (event.eventType) {
            task.mode.event("session.updated") -> RemoteTaskEventAction.Refresh
            task.mode.event("message.completed") -> RemoteTaskEventAction.Completed
            task.mode.event("message.failed") -> RemoteTaskEventAction.Stop
            else -> return RemoteTaskEventAction.Ignore
        }
        if (action != RemoteTaskEventAction.Refresh) {
            val tracked = tasks.getValue(task)
            val turn = event.finishedTurnKey()
            if (turn != null && !tracked.finishedTurns.add(turn)) return RemoteTaskEventAction.Ignore
            if (advanceQueue(tracked)) return RemoteTaskEventAction.Refresh
            tasks.remove(task)
        }
        return action
    }

    private fun advanceQueue(task: Task): Boolean {
        if (task.queued == 0) return false
        task.queued--
        task.waitingForQueuedTurn = true
        task.startedAt = System.currentTimeMillis()
        task.idleChecks = 0
        task.receivedAssistant = false
        task.observedRunning = false
        return true
    }

    fun handleSnapshot(
        mode: CodingRemoteMode,
        sessionId: String,
        latestAssistantMessageId: String?,
        generating: Boolean?,
    ): RemoteTaskEventAction {
        val task = RemoteTaskKey(mode, sessionId)
        val tracked = tasks[task] ?: return RemoteTaskEventAction.Ignore
        val newAssistant = latestAssistantMessageId != null && latestAssistantMessageId != tracked.latestAssistant
        if (generating == true) {
            tracked.idleChecks = 0
            tracked.observedRunning = true
            tracked.waitingForQueuedTurn = false
        }
        if (newAssistant) {
            tracked.latestAssistant = latestAssistantMessageId
            // The first idle page after the previous completion can already contain that turn's reply.
            if (!tracked.waitingForQueuedTurn) tracked.receivedAssistant = true
        }
        // Idle history has no terminal turn ID. Only a terminal event may advance the queue.
        if (generating == false) {
            if ((tracked.queued > 0 || tracked.awaitingStart) && ++tracked.idleChecks < 12) {
                return if (tracked.queued > 0) RemoteTaskEventAction.Refresh else RemoteTaskEventAction.Ignore
            }
            tasks.remove(task)
            return RemoteTaskEventAction.Stop
        }
        return RemoteTaskEventAction.Ignore
    }

    private data class RemoteTaskKey(
        val mode: CodingRemoteMode,
        val sessionId: String,
    )
}
