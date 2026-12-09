package com.mycodex.mobile.relay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import com.mycodex.mobile.MainActivity
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.R
import com.mycodex.mobile.coding.CodingRemoteMode
import com.mycodex.mobile.coding.CodingLoadState
import com.mycodex.mobile.coding.CodingMessageRole
import com.mycodex.mobile.coding.CodingRemoteRepository
import com.mycodex.mobile.diagnostics.MobileDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONObject

class RemoteTaskForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tracker = RemoteTaskTracker()
    private var hostId: String? = null
    private var generation: Long = 0
    private var connection: RelayDeviceConnectionManager? = null
    private var eventJob: Job? = null
    private var reconnectJob: Job? = null
    private val app get() = application as MyCodexApplication
    private var connectionStatus = "正在连接电脑"
    private fun persistentMonitoring() = app.backgroundNotifications.settings.value.enabled

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestedHost = intent?.getStringExtra(EXTRA_HOST_ID)
        val requestedGeneration = intent?.getLongExtra(EXTRA_GENERATION, 0) ?: 0
        val selection = (application as MyCodexApplication).deviceSelection
        if (!selection.isCurrent(requestedHost, requestedGeneration)) {
            if (!isCurrentSelection()) stopSelf()
            return START_NOT_STICKY
        }
        if (hostId != requestedHost || generation != requestedGeneration) {
            tracker.clear()
            eventJob?.cancel()
            reconnectJob?.cancel()
        }
        hostId = requestedHost
        generation = requestedGeneration
        if (intent?.action == ACTION_MONITOR) {
            if (persistentMonitoring() || tracker.hasTasks) {
                startAsForeground()
                connectToCurrentDevice()
            } else stopSelf()
            return START_NOT_STICKY
        }
        val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val mode = intent?.getStringExtra(EXTRA_MODE)?.let { value ->
            CodingRemoteMode.entries.firstOrNull { it.name == value }
        }
        if (sessionId.isBlank() || mode == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent.action == ACTION_STOP) {
            MobileDiagnostics.info("RemoteTask", "monitoring_stopped mode=${mode.name}")
            tracker.remove(mode, sessionId)
            if (!tracker.hasTasks && !persistentMonitoring()) {
                stopSelf()
            }
            return START_NOT_STICKY
        }

        startAsForeground()
        tracker.add(mode, sessionId, intent.getStringExtra(EXTRA_ASSISTANT_MESSAGE_ID))
        MobileDiagnostics.info("RemoteTask", "monitoring_started mode=${mode.name}")
        connectToCurrentDevice()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        eventJob?.cancel()
        reconnectJob?.cancel()
        serviceScope.cancel()
        app.backgroundNotifications.status.value = if (persistentMonitoring()) "后台接收已停止，请打开应用恢复" else "后台接收已关闭"
        super.onDestroy()
    }

    private fun connectToCurrentDevice() {
        val manager = (application as MyCodexApplication).deviceSelection.currentConnection(hostId, generation) ?: run {
            stopSelf()
            return
        }
        if (connection === manager && eventJob?.isActive == true) {
            return
        }

        connection = manager
        eventJob?.cancel()
        reconnectJob?.cancel()
        eventJob = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.remoteEvents.collect(::handleEvent)
        }
        reconnectJob = serviceScope.launch {
            monitorRemoteConnection(
                connected = manager.connectionEstablished,
                isNeeded = { (tracker.hasTasks || persistentMonitoring()) && isCurrentSelection() },
                connect = manager::connectForForegroundEvents,
                onConnected = {
                    updateConnectionStatus("已连接，正在后台接收")
                    if (persistentMonitoring()) {
                        val pending = manager.refreshPendingInteractions()
                        if (isCurrentSelection() && pending != null) app.backgroundNotifications.reconcilePending(requireNotNull(hostId), pending)
                        app.backgroundNotifications.pendingGoals(requireNotNull(hostId)).forEach { (mode, session) ->
                            recoverGoal(mode, session)
                        }
                    }
                    tracker.pendingTasks().forEach { (mode, sessionId) ->
                        refreshTask(RemoteEventPayload(null, null, mode.event("session.updated"), JSONObject().put("sessionId", sessionId)))
                    }
                },
                onRetry = { error ->
                    updateConnectionStatus("连接暂时中断，正在重试")
                    if (error != null) MobileDiagnostics.warn("RemoteTask", "background_reconnect_failed", error)
                },
            )
        }
    }

    private fun updateConnectionStatus(text: String) {
        app.backgroundNotifications.status.value = text
        if (connectionStatus != text) {
            connectionStatus = text
            startAsForeground()
        }
    }

    private fun isCurrentSelection(): Boolean = (application as MyCodexApplication).deviceSelection.isCurrent(hostId, generation)

    private fun handleEvent(event: RemoteEventPayload) {
        if (!isCurrentSelection()) return
        app.backgroundNotifications.handle(event, requireNotNull(hostId), app.notificationForeground)
        if (persistentMonitoring() && event.payload.optString("status") == "running") {
            val mode = CodingRemoteMode.entries.firstOrNull { event.eventType == it.event("session.updated") }
            val session = event.payload.optString("sessionId")
            val settings = app.backgroundNotifications.settings.value
            if (mode != null && session.isNotBlank() &&
                (settings.allSessions || session in app.backgroundNotifications.selectedSessions(requireNotNull(hostId)))) {
                tracker.observeRunning(mode, session)
            }
        }
        val action = tracker.handle(event)
        if (action != RemoteTaskEventAction.Ignore && action != RemoteTaskEventAction.Refresh) {
            MobileDiagnostics.info("RemoteTask", "event type=${event.eventType} action=${action.name}")
        }
        if (action == RemoteTaskEventAction.Refresh) {
            // Persistent reception uses completion events and reconnect snapshots, not a history fetch per token.
            if (!persistentMonitoring()) refreshTask(event)
            return
        }
        finishAction(action)
    }

    private fun refreshTask(event: RemoteEventPayload) {
        val mode = CodingRemoteMode.entries.firstOrNull { event.eventType == it.event("session.updated") } ?: return
        val sessionId = event.payload.optString("sessionId").takeIf { it.isNotBlank() } ?: return
        val manager = connection ?: return
        serviceScope.launch {
            if (mode to sessionId in app.backgroundNotifications.pendingGoals(requireNotNull(hostId))) {
                recoverGoal(mode, sessionId)
                return@launch
            }
            val result = CodingRemoteRepository(manager, mode = mode).loadMessages(sessionId)
            if (!isCurrentSelection() || connection !== manager || result.state != CodingLoadState.Loaded) {
                return@launch
            }
            val latestAssistantMessageId = result.items.lastOrNull { it.role == CodingMessageRole.Assistant }?.id
            val action = tracker.handleSnapshot(mode, sessionId, latestAssistantMessageId, result.generating, notifyOnEnd = persistentMonitoring())
            if (action == RemoteTaskEventAction.Vibrate && result.generating == false) {
                val last = result.items.lastOrNull { it.role == CodingMessageRole.Assistant }
                app.backgroundNotifications.handle(
                    RemoteEventPayload(null, null, mode.event("message.completed"), JSONObject()
                        .put("sessionId", sessionId).put("turnId", last?.turnId ?: last?.id).put("recoveredState", true)),
                    requireNotNull(hostId), app.notificationForeground,
                )
            }
            MobileDiagnostics.info("RemoteTask", "snapshot generating=${result.generating} action=${action.name}")
            finishAction(action)
        }
    }

    private suspend fun recoverGoal(mode: CodingRemoteMode, sessionId: String) {
        val manager = connection ?: return
        val result = CodingRemoteRepository(manager, mode = mode).insights.load(sessionId, goal = true)
        if (!isCurrentSelection() || connection !== manager) return
        if (result.error == "session_not_found" || (result.data != null && result.data.goal == null)) {
            app.backgroundNotifications.forgetGoal(requireNotNull(hostId), mode.name, sessionId)
            tracker.remove(mode, sessionId)
            return
        }
        val payload = result.data?.goalNotification ?: return
        val event = RemoteEventPayload(null, payload.optString("goalEventId"), mode.event("goal.updated"), payload)
        app.backgroundNotifications.handle(event, requireNotNull(hostId), app.notificationForeground)
        finishAction(tracker.handle(event))
    }

    private fun finishAction(action: RemoteTaskEventAction) {
        if (!isCurrentSelection()) return
        when (action) {
            RemoteTaskEventAction.Vibrate -> if (!persistentMonitoring() || app.notificationForeground) vibrateForNewMessage()
            RemoteTaskEventAction.Stop,
            RemoteTaskEventAction.Ignore,
            RemoteTaskEventAction.Refresh,
            -> Unit
        }
        if (!tracker.hasTasks && !persistentMonitoring()) {
            stopSelf()
        }
    }

    private fun startAsForeground() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "远程任务", NotificationManager.IMPORTANCE_LOW).apply {
                description = "保持远程任务连接"
                enableVibration(false)
                setSound(null, null)
            },
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .setAction("com.mycodex.mobile.OPEN_TASK.$generation")
                .putExtra(EXTRA_HOST_ID, hostId)
                .putExtra(EXTRA_GENERATION, generation),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (persistentMonitoring()) "MyCodex 后台通知接收" else "MyCodex 远程任务")
            .setContentText(connectionStatus)
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun vibrateForNewMessage() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (vibrator.hasVibrator()) {
            MobileDiagnostics.info("RemoteTask", "completion_vibration")
            vibrator.vibrate(VibrationEffect.createOneShot(VIBRATION_MILLIS, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    companion object {
        const val EXTRA_HOST_ID = "host_id"
        const val EXTRA_GENERATION = "selection_generation"
        fun revoke(context: Context) {
            context.stopService(Intent(context, RemoteTaskForegroundService::class.java))
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }

        private const val ACTION_START = "com.mycodex.mobile.remote.START"
        private const val ACTION_STOP = "com.mycodex.mobile.remote.STOP"
        private const val ACTION_MONITOR = "com.mycodex.mobile.remote.MONITOR"
        private const val EXTRA_SESSION_ID = "session_id"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_ASSISTANT_MESSAGE_ID = "assistant_message_id"
        private const val CHANNEL_ID = "remote_task_connection"
        private const val NOTIFICATION_ID = 1001
        private const val VIBRATION_MILLIS = 250L

        fun updateMonitoring(context: Context) {
            val app = context.applicationContext as MyCodexApplication
            val state = app.deviceSelection.state.value
            // Initial device verification revokes monitoring; starting before it finishes can crash Android.
            if (state.currentHostId == null || state.switching || !state.connected) {
                app.backgroundNotifications.status.value = "请先配对并连接电脑"
                return
            }
            try {
                val intent = Intent(context, RemoteTaskForegroundService::class.java)
                    .setAction(ACTION_MONITOR).putExtra(EXTRA_HOST_ID, state.currentHostId)
                    .putExtra(EXTRA_GENERATION, state.generation)
                if (app.backgroundNotifications.settings.value.enabled) ContextCompat.startForegroundService(context, intent)
                else context.startService(intent)
            } catch (error: IllegalStateException) {
                app.backgroundNotifications.status.value = "无法启动后台接收，请返回应用后重试"
                MobileDiagnostics.warn("RemoteTask", "background_start_refused", error)
            } catch (error: SecurityException) {
                app.backgroundNotifications.status.value = "后台服务权限不足，请检查系统设置"
                MobileDiagnostics.warn("RemoteTask", "background_permission_denied", error)
            }
        }

        fun start(
            context: Context,
            sessionId: String,
            mode: CodingRemoteMode,
            latestAssistantMessageId: String?,
            hostId: String?,
            generation: Long,
        ) {
            val selection = (context.applicationContext as MyCodexApplication).deviceSelection
            if (!selection.isCurrent(hostId, generation)) return
            try {
                ContextCompat.startForegroundService(
                    context,
                    intent(context, ACTION_START, sessionId, mode, hostId, generation)
                        .putExtra(EXTRA_ASSISTANT_MESSAGE_ID, latestAssistantMessageId),
                )
            } catch (ex: IllegalStateException) {
                // Android refuses foreground service starts while the app is in the background.
                MobileDiagnostics.warn("RemoteTask", "foreground_start_refused", ex)
            }
        }

        fun stop(context: Context, sessionId: String, mode: CodingRemoteMode, hostId: String?, generation: Long) {
            if (!(context.applicationContext as MyCodexApplication).deviceSelection.isCurrent(hostId, generation)) return
            try {
                context.startService(intent(context, ACTION_STOP, sessionId, mode, hostId, generation))
            } catch (ex: IllegalStateException) {
                // A background app cannot start services; a stop request is moot if the service is not running.
                MobileDiagnostics.warn("RemoteTask", "stop_request_refused", ex)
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
