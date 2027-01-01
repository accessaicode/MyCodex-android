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
        val startedAt = System.currentTimeMillis()
        var queued = 0
        var waitingForQueuedTurn = false
        var idleChecks = 0
        /** History reads started since the last one that succeeded. */
        var unansweredReads = 0
        var receivedAssistant = false
        var observedRunning = false
        val awaitingStart get() = !observedRunning && !receivedAssistant
    }
    private val tasks = mutableMapOf<RemoteTaskKey, Task>()
    private val recentEnds = linkedSetOf<Pair<RemoteTaskKey, String>>()
    fun activeTasks() = tasks.values.toList()
    fun task(mode: CodingRemoteMode, sessionId: String) = tasks[RemoteTaskKey(mode, sessionId)]

    val hasTasks: Boolean
        get() = tasks.isNotEmpty()

    fun clearTasks() = tasks.clear()

    fun clear() {
        clearTasks()
        recentEnds.clear()
    }

    fun add(mode: CodingRemoteMode, sessionId: String, latestAssistantMessageId: String?, lastEndedTurnId: String? = null) {
        val key = RemoteTaskKey(mode, sessionId)
        tasks.getOrPut(key) {
            // The chat can have read the previous result before this service first subscribed.
            if (lastEndedTurnId != null) recordEnd(key, lastEndedTurnId)
            Task(mode, sessionId, latestAssistantMessageId)
        }
    }

    fun remove(mode: CodingRemoteMode, sessionId: String) {
        tasks.remove(RemoteTaskKey(mode, sessionId))
    }

    fun handle(event: RemoteEventPayload): RemoteTaskEventAction {
        val sessionId = event.payload.nonBlankString("sessionId") ?: return RemoteTaskEventAction.Ignore
        val mode = CodingRemoteMode.entries.firstOrNull { event.eventType.startsWith("${it.eventPrefix}.") }
            ?: return RemoteTaskEventAction.Ignore
        val task = RemoteTaskKey(mode, sessionId)
        val action = when (event.eventType) {
            task.mode.event("session.updated") -> RemoteTaskEventAction.Refresh
            task.mode.event("message.completed") -> RemoteTaskEventAction.Completed
            task.mode.event("message.failed") -> RemoteTaskEventAction.Stop
            else -> return RemoteTaskEventAction.Ignore
        }
        // The host can report a failure before the phone registers the task. An end that is already known decides
        // nothing; the history tells whether the tracked turn is over.
        val turn = event.finishedTurnKey()
        if (action != RemoteTaskEventAction.Refresh && turn != null && !recordEnd(task, turn)) {
            return if (task in tasks) RemoteTaskEventAction.Refresh else RemoteTaskEventAction.Ignore
        }
        val tracked = tasks[task] ?: return RemoteTaskEventAction.Ignore
        if (action != RemoteTaskEventAction.Refresh) {
            if (tracked.queued > 0) {
                // A history read in flight belongs to the old Task, even within the same session.
                tasks[task] = Task(mode, sessionId, tracked.latestAssistant).apply {
                    queued = tracked.queued - 1
                    waitingForQueuedTurn = true
                }
                return RemoteTaskEventAction.Refresh
            }
            tasks.remove(task)
        }
        return action
    }

    private fun recordEnd(task: RemoteTaskKey, turn: String): Boolean {
        if (!recentEnds.add(task to turn)) return false
        if (recentEnds.size > 32) recentEnds.remove(recentEnds.first())
        return true
    }

    fun handleSnapshot(
        mode: CodingRemoteMode,
        sessionId: String,
        latestAssistantMessageId: String?,
        generating: Boolean?,
        terminalTurnId: String? = null,
    ): RemoteTaskEventAction {
        val task = RemoteTaskKey(mode, sessionId)
        val tracked = tasks[task] ?: return RemoteTaskEventAction.Ignore
        val previousTurn = terminalTurnId != null && (task to terminalTurnId) in recentEnds
        val newAssistant = !previousTurn && latestAssistantMessageId != null && latestAssistantMessageId != tracked.latestAssistant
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
        // An idle page may still be from the preceding turn. Only live events advance the queue.
        if (generating == false) {
            val refresh = previousTurn || tracked.queued > 0
            if ((refresh || tracked.awaitingStart) && ++tracked.idleChecks < 12) {
                return if (refresh) RemoteTaskEventAction.Refresh else RemoteTaskEventAction.Ignore
            }
            if (terminalTurnId != null) recordEnd(task, terminalTurnId)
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
