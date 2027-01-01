package com.mycodex.mobile.relay

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.mycodex.mobile.MainActivity
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.R
import com.mycodex.mobile.coding.CodingRemoteMode
import com.mycodex.mobile.coding.CodingLoadState
import com.mycodex.mobile.coding.CodingRemoteRepository
import com.mycodex.mobile.diagnostics.MobileDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RemoteTaskForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tracker get() = app.remoteTasks
    private val pendingChecks = mutableSetOf<RemoteTaskTracker.Task>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var hostId: String? = null
    private var generation: Long = 0
    private var connection: RelayDeviceConnectionManager? = null
    private var eventJob: Job? = null
    private var reconnectJob: Job? = null
    private var latestStartId = 0

    private val app get() = application as MyCodexApplication
    private val notices get() = app.cloudNotices
    private var promoted = false
    private var drainLastTask = false
    private var lastStatus: String? = null
    private var statusTone: ToneGenerator? = null
    private val connectionAlert = ConnectionAlert()

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            combine(notices.listening, notices.connected, app.deviceSelection.state, notices.revision) { _, _, _, _ -> Unit }
                .collect {
                    if (!promoted) return@collect
                    if (!isCurrentSelection() || connection?.let { !notices.permitted(it.currentBinding) } == true) clearTasks()
                    if (!tracker.hasTasks && !notices.listening.value) stopMonitoring()
                    else if (lastStatus != connectionStatus()) startAsForeground(hostId, generation)
                }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == ACTION_STOP_LISTENING) {
            notices.setBackground(false)
            if (!tracker.hasTasks) stopMonitoring()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_LISTEN) {
            try { startAsForeground(hostId, generation) } finally { foregroundStarts.delivered() }
            if (!notices.listening.value && !tracker.hasTasks) stopMonitoring()
            return START_NOT_STICKY
        }
        val requestedHost = intent?.getStringExtra(EXTRA_HOST_ID)
        val requestedGeneration = intent?.getLongExtra(EXTRA_GENERATION, 0) ?: 0
        val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val mode = intent?.getStringExtra(EXTRA_MODE)?.let { value ->
            CodingRemoteMode.entries.firstOrNull { it.name == value }
        }
        val selection = (application as MyCodexApplication).deviceSelection
        val plan = planRemoteTaskIntent(
            action = intent?.action,
            selectionCurrent = selection.isCurrent(requestedHost, requestedGeneration),
            validTask = sessionId.isNotBlank() && mode != null,
        )
        for (step in plan) when (step) {
            RemoteTaskStep.StartForeground -> try {
                // A START for the current selection is adopted next, so its notification already opens that selection.
                if (selection.isCurrent(requestedHost, requestedGeneration)) startAsForeground(requestedHost, requestedGeneration)
                else startAsForeground(hostId, generation)
            } finally { foregroundStarts.delivered() }
            RemoteTaskStep.AdoptSelection -> {
                if (hostId != requestedHost || generation != requestedGeneration) {
                    clearTasks()
                }
                hostId = requestedHost
                generation = requestedGeneration
            }
            RemoteTaskStep.Track -> {
                val taskMode = checkNotNull(mode)
                if (tracker.task(taskMode, sessionId) == null) {
                    tracker.add(taskMode, sessionId, intent.getStringExtra(EXTRA_ASSISTANT_MESSAGE_ID),
                        intent.getStringExtra(EXTRA_LAST_ENDED_TURN_ID))
                    tracker.task(taskMode, sessionId)?.let {
                        // The service had lost this task, so the update that came before this start found nothing to count.
                        if (intent.getBooleanExtra(EXTRA_QUEUED, false)) it.queued++
                        pendingChecks.add(it)
                    }
                    wake.trySend(Unit)
                }
                MobileDiagnostics.info("RemoteTask", "monitoring_started mode=${taskMode.name}")
                connectToCurrentDevice()
            }
            RemoteTaskStep.Refresh -> tracker.task(checkNotNull(mode), sessionId)?.let { task ->
                if (intent?.getBooleanExtra(EXTRA_QUEUED, false) == true) task.queued++
                pendingChecks.add(task)
                wake.trySend(Unit)
            }
            RemoteTaskStep.Remove -> tracker.remove(checkNotNull(mode), sessionId)
            RemoteTaskStep.StopWhenIdle -> if (!isCurrentSelection() || !tracker.hasTasks) stopMonitoring()
        }
        return START_NOT_STICKY
    }

    /** Leaves the foreground state and stops, unless a newer start is already queued and will decide again. */
    private fun stopMonitoring(afterTask: Boolean = false) {
        clearTasks()
        if (notices.listening.value && promoted) return
        foregroundStarts.stopIfIdle {
            promoted = false
            drainLastTask = afterTask
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(latestStartId)
        }
    }

    private fun clearTasks() {
        tracker.clearTasks()
        pendingChecks.clear()
        eventJob?.cancel()
        reconnectJob?.cancel()
        connection = null
        hostId = null
        generation = 0
    }

    override fun onDestroy() {
        clearTasks()
        statusTone?.release()
        serviceScope.cancel()
        notices.setMonitoring(false, drainLastTask)
        super.onDestroy()
    }

    private fun connectToCurrentDevice() {
        val manager = (application as MyCodexApplication).deviceSelection.currentConnection(hostId, generation) ?: run {
            stopMonitoring()
            return
        }
        if (connection === manager && eventJob?.isActive == true && reconnectJob?.isActive == true) {
            return
        }

        connection = manager
        eventJob?.cancel()
        reconnectJob?.cancel()
        eventJob = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.remoteEvents.collect(::handleEvent)
        }
        reconnectJob = serviceScope.launch {
            var lastEpoch = manager.connectionEpoch
            var failures = 0
            var connectedSince = 0L
            var lastConnected = SystemClock.uptimeMillis()
            while (isActive && tracker.hasTasks && isCurrentSelection()) {
                wake.tryReceive()
                if (!tracker.hasTasks || !notices.permitted(manager.currentBinding)) {
                    stopMonitoring()
                    return@launch
                }
                if (manager.connectForForegroundEvents()) {
                    failures = 0
                    lastConnected = SystemClock.uptimeMillis()
                    val epoch = manager.connectionEpoch
                    if (epoch != null && epoch != lastEpoch) {
                        lastEpoch = epoch
                        connectedSince = System.currentTimeMillis()
                        notices.updateConnection(restart = true)
                        pendingChecks.clear()
                        pendingChecks.addAll(tracker.activeTasks())
                    }
                    for (task in pendingChecks.toList()) {
                        pendingChecks.remove(task)
                        try {
                            if (!refreshTask(manager, task)) pendingChecks.add(task)
                        } catch (_: CancellationException) {
                            // A foreground reader can cancel a shared history read while this service still owns the task.
                            currentCoroutineContext().ensureActive()
                            pendingChecks.add(task)
                        }
                    }
                    // Only time with a connection counts, and a failed read says nothing: a task sent just before
                    // the connection was lost may be running there.
                    val neverStarted = tracker.activeTasks().filter {
                        it.awaitingStart && System.currentTimeMillis() - maxOf(it.startedAt, connectedSince) > 120000 &&
                            (it.unansweredReads == 0 || it.unansweredReads >= 12)
                    }
                    neverStarted.forEach { tracker.remove(it.mode, it.sessionId) }
                    if (neverStarted.isNotEmpty() && !tracker.hasTasks) {
                        stopMonitoring()
                        return@launch
                    }
                } else {
                    failures++
                    if (SystemClock.uptimeMillis() - lastConnected > MAX_OFFLINE_MILLIS) {
                        MobileDiagnostics.info("RemoteTask", "monitoring_gave_up_offline")
                        stopMonitoring()
                        return@launch
                    }
                }
                withTimeoutOrNull(reconnectDelayMillis(failures)) { wake.receive() }
            }
        }
    }

    private fun isCurrentSelection(): Boolean = (application as MyCodexApplication).deviceSelection.isCurrent(hostId, generation)

    private fun handleEvent(event: RemoteEventPayload) {
        if (!isCurrentSelection()) return
        val action = tracker.handle(event)
        val sessionId = event.payload.optString("sessionId")
        MobileDiagnostics.info("RemoteTask", "event type=${event.eventType} action=${action.name}")
        if (action == RemoteTaskEventAction.Refresh) {
            val task = CodingRemoteMode.entries.find { event.eventType.startsWith(it.eventPrefix + ".") }
                ?.let { tracker.task(it, sessionId) } ?: return
            pendingChecks.add(task)
            wake.trySend(Unit)
            return
        }
        if (!tracker.hasTasks) stopMonitoring(afterTask = true)
    }

    private suspend fun refreshTask(manager: RelayDeviceConnectionManager, task: RemoteTaskTracker.Task): Boolean {
        if (tracker.task(task.mode, task.sessionId) !== task) return true
        task.unansweredReads++
        val epoch = manager.connectionEpoch ?: return false
        val result = CodingRemoteRepository(manager, mode = task.mode).loadMessagePage(task.sessionId)
        if (!isCurrentSelection() || connection !== manager || tracker.task(task.mode, task.sessionId) !== task) return true
        if (manager.connectionEpoch != epoch || result.state != CodingLoadState.Loaded) return false
        task.unansweredReads = 0
        val action = tracker.handleSnapshot(task.mode, task.sessionId, result.latestAssistantMessageId, result.generating, result.terminalTurnId)
        if (!tracker.hasTasks) stopMonitoring(afterTask = true)
        return action != RemoteTaskEventAction.Refresh && !task.awaitingStart
    }

    private fun connectionStatus() = when {
        !notices.listening.value -> "正在等待当前任务的消息"
        notices.connected.value -> "已连接，正在接收已授权电脑的消息"
        else -> "正在重新连接提醒服务"
    }

    private fun playStatusTone(): Boolean {
        if (!app.notificationSounds.usesAppSound(notices.connectionChannel)) return false
        return try {
            val player = statusTone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75).also { statusTone = it }
            player.startTone(if (notices.connected.value) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_BEEP2)
        } catch (_: RuntimeException) { false }
    }

    private fun startAsForeground(host: String?, selectionGeneration: Long) {
        val status = connectionStatus()
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .setAction("com.mycodex.mobile.OPEN_TASK.$selectionGeneration")
                .putExtra(EXTRA_HOST_ID, host)
                .putExtra(EXTRA_GENERATION, selectionGeneration),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val listening = notices.listening.value
        val alert = listening && connectionAlert.changed(notices.connected.value, notices.resumed)
        val silent = !alert || playStatusTone()
        val notification = Notification.Builder(this, notices.connectionChannel)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (listening) "MyCodex 后台接收任务提醒" else "MyCodex 远程任务")
            .setContentText(status)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .apply {
                if (silent) setGroup(notices.connectionChannel).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                if (listening) {
                    val stop = PendingIntent.getService(this@RemoteTaskForegroundService, 0,
                        Intent(this@RemoteTaskForegroundService, RemoteTaskForegroundService::class.java).setAction(ACTION_STOP_LISTENING),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(null, "停止后台接收", stop).build())
                }
            }.build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        lastStatus = status
        promoted = true
        drainLastTask = false
        notices.setMonitoring(true)
    }

    companion object {
        const val EXTRA_HOST_ID = "host_id"
        const val EXTRA_GENERATION = "selection_generation"
        private val foregroundStarts = ForegroundStartGate()

        fun listen(context: Context): Boolean {
            val app = context.applicationContext as MyCodexApplication
            val notices = app.cloudNotices
            if (app.cloudDirectory.sessions.identity.value == null || !notices.allowed() || !notices.channelEnabled()) return false
            return try {
                foregroundStarts.start({ true }) {
                    ContextCompat.startForegroundService(context,
                        Intent(context, RemoteTaskForegroundService::class.java).setAction(ACTION_LISTEN))
                }
            } catch (ex: IllegalStateException) {
                MobileDiagnostics.warn("RemoteTask", "background_listen_refused", ex)
                false
            } catch (_: SecurityException) { false }
        }

        /** Only selection-specific monitoring ends on a switch. Pending foreground starts must promote first. */
        fun revoke(context: Context) {
            if ((context.applicationContext as MyCodexApplication).cloudNotices.listening.value) return
            foregroundStarts.stopIfIdle { context.stopService(Intent(context, RemoteTaskForegroundService::class.java)) }
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }

        private const val ACTION_LISTEN = "com.mycodex.mobile.remote.LISTEN"
        private const val ACTION_STOP_LISTENING = "com.mycodex.mobile.remote.STOP_LISTENING"
        internal const val ACTION_START = "com.mycodex.mobile.remote.START"
        internal const val ACTION_REFRESH = "com.mycodex.mobile.remote.REFRESH"
        internal const val ACTION_STOP = "com.mycodex.mobile.remote.STOP"
        private const val EXTRA_SESSION_ID = "session_id"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_QUEUED = "queued"
        private const val EXTRA_ASSISTANT_MESSAGE_ID = "assistant_message_id"
        private const val EXTRA_LAST_ENDED_TURN_ID = "last_ended_turn_id"
        private const val NOTIFICATION_ID = 1001
        /** A computer that stays away this long, not counting the phone's sleep, is not waited for any more. */
        private const val MAX_OFFLINE_MILLIS = 6 * 60 * 60_000L

        fun start(
            context: Context,
            sessionId: String,
            mode: CodingRemoteMode,
            latestAssistantMessageId: String?,
            hostId: String?,
            generation: Long,
            lastEndedTurnId: String? = null,
            queued: Boolean = false,
        ) {
            val selection = (context.applicationContext as MyCodexApplication).deviceSelection
            try {
                foregroundStarts.start({ selection.isCurrent(hostId, generation) }) {
                    ContextCompat.startForegroundService(
                        context,
                        intent(context, ACTION_START, sessionId, mode, hostId, generation)
                            .putExtra(EXTRA_ASSISTANT_MESSAGE_ID, latestAssistantMessageId)
                            .putExtra(EXTRA_LAST_ENDED_TURN_ID, lastEndedTurnId)
                            .putExtra(EXTRA_QUEUED, queued),
                    )
                }
            } catch (ex: IllegalStateException) {
                // Android refuses foreground service starts while the app is in the background.
                MobileDiagnostics.warn("RemoteTask", "foreground_start_refused", ex)
            }
        }

        fun updateTracking(context: Context, sessionId: String, mode: CodingRemoteMode, hostId: String?, generation: Long, stopped: Boolean, queued: Boolean = false) {
            if (!(context.applicationContext as MyCodexApplication).deviceSelection.isCurrent(hostId, generation)) return
            try {
                val action = if (stopped) ACTION_STOP else ACTION_REFRESH
                context.startService(intent(context, action, sessionId, mode, hostId, generation).putExtra(EXTRA_QUEUED, queued))
            } catch (ex: IllegalStateException) {
                // The service also reconciles its own events when Android refuses background starts.
                MobileDiagnostics.warn("RemoteTask", "tracking_update_refused", ex)
            }
        }

        private fun intent(context: Context, action: String, sessionId: String, mode: CodingRemoteMode, hostId: String?, generation: Long): Intent {
            return Intent(context, RemoteTaskForegroundService::class.java)
                .setAction(action)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_HOST_ID, hostId)
                .putExtra(EXTRA_GENERATION, generation)
        }
    }
}

/** 5 seconds between checks; a computer that is asleep or switched off is asked less and less often, up to once a minute. */
internal fun reconnectDelayMillis(failures: Int): Long = minOf(60_000L, 5_000L shl (failures - 1).coerceIn(0, 4))

/**
 * Decides which connection changes make a sound: a connection lost while the app is not on screen, and its return.
 * Connecting for the first time never does, even if the app was left before that was done.
 */
internal class ConnectionAlert {
    private var last: Boolean? = null
    private var lossSounded = false

    fun changed(connected: Boolean, onScreen: Boolean): Boolean {
        val before = last
        last = connected
        if (before == null || before == connected) return false
        val sound = !onScreen && (!connected || lossSounded)
        lossSounded = sound && !connected
        return sound
    }
}

/** One step of handling a service intent, in the order [planRemoteTaskIntent] returns them. */
internal enum class RemoteTaskStep { StartForeground, AdoptSelection, Track, Refresh, Remove, StopWhenIdle }

/**
 * A START intent comes from startForegroundService, so it reaches startForeground before anything may stop the service,
 * even when the selection changed meanwhile or the intent is malformed; otherwise Android kills the app for a
 * foreground service that never started. Other intents never promote the service.
 */
internal fun planRemoteTaskIntent(action: String?, selectionCurrent: Boolean, validTask: Boolean): List<RemoteTaskStep> {
    val steps = mutableListOf<RemoteTaskStep>()
    if (action == RemoteTaskForegroundService.ACTION_START) steps += RemoteTaskStep.StartForeground
    val operation = when (action) {
        RemoteTaskForegroundService.ACTION_START -> RemoteTaskStep.Track
        RemoteTaskForegroundService.ACTION_REFRESH -> RemoteTaskStep.Refresh
        RemoteTaskForegroundService.ACTION_STOP -> RemoteTaskStep.Remove
        else -> null
    }
    if (operation == null || !selectionCurrent || !validTask) {
        steps += RemoteTaskStep.StopWhenIdle
        return steps
    }
    steps += RemoteTaskStep.AdoptSelection
    steps += operation
    if (operation != RemoteTaskStep.Track) steps += RemoteTaskStep.StopWhenIdle
    return steps
}

/** Counts foreground starts the service has not received yet; the service must not be stopped while one is owed. */
internal class ForegroundStartGate {
    private var pending = 0

    /** Runs [start] (a startForegroundService call) when [allowed]; a start that throws is not counted. */
    @Synchronized
    fun start(allowed: () -> Boolean, start: () -> Unit): Boolean {
        if (!allowed()) return false
        pending++
        try {
            start()
        } catch (error: Throwable) {
            pending--
            throw error
        }
        return true
    }

    /** The service received one start and has called startForeground for it. */
    @Synchronized
    fun delivered() {
        if (pending > 0) pending--
    }

    /** Runs [stop] only when no foreground start is in flight. */
    @Synchronized
    fun stopIfIdle(stop: () -> Unit): Boolean {
        if (pending != 0) return false
        stop()
        return true
    }
}
