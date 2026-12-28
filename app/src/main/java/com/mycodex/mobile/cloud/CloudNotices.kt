package com.mycodex.mobile.cloud

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.mycodex.mobile.MainActivity
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.R
import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.notifications.NotificationSoundCue
import com.mycodex.mobile.notifications.enabled
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.RemoteTaskForegroundService
import com.mycodex.mobile.relay.nonBlankString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

internal class CloudNotices(
    private val context: Context, private val cloud: CloudDirectory, private val scope: CoroutineScope,
) {
    private val store = context.getSharedPreferences("v2_notice_links", Context.MODE_PRIVATE)
    private val state = context.getSharedPreferences("v2_notice_state", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val sounds get() = (context.applicationContext as MyCodexApplication).notificationSounds
    // Android cannot add sound to an existing silent channel. Keep any settings the user chose.
    val connectionChannel = manager.getNotificationChannel("remote_task_connection")?.takeIf {
        it.importance != NotificationManager.IMPORTANCE_LOW || it.sound != null ||
            (Build.VERSION.SDK_INT >= 29 && it.hasUserSetImportance()) ||
            (Build.VERSION.SDK_INT >= 30 && it.hasUserSetSound())
    }?.id ?: "remote_task_connection_v2"
    val open = MutableStateFlow<CloudNotice?>(null)
    val background = MutableStateFlow(state.getBoolean("background", true))
    val previews = MutableStateFlow(state.getBoolean("preview", true))
    // A missing permission or session can pause reception without changing the user's choice.
    val listening = MutableStateFlow(false)
    val connected = MutableStateFlow(false)
    val revision = MutableStateFlow(0L)
    /** The app is on screen. */
    var resumed = false
        private set
    private var monitoring = false
    private var drain: Job? = null
    private val revoked = mutableMapOf<String, Int>()
    private val awaitingPreview = mutableMapOf<String, Job>()
    private var connection: Job? = null
    private var lastCleanup = 0L
    private var window = state.getString("window", null)?.let { runCatching { NoticeWindow.read(JSONObject(it)) }.getOrNull() }
    var viewing: Triple<String, String, String>? = null

    init {
        createChannel(CHANNEL, "任务完成与审批")
        createChannel(connectionChannel, "后台连接状态")
    }

    private fun createChannel(id: String, name: String) {
        if (manager.getNotificationChannel(id) != null) return
        manager.createNotificationChannel(NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(Settings.System.DEFAULT_NOTIFICATION_URI, Notification.AUDIO_ATTRIBUTES_DEFAULT)
        })
    }

    fun allowed() = manager.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    fun channelEnabled() = (manager.getNotificationChannel(CHANNEL)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE

    fun channelStatus(id: String): String {
        val channel = manager.getNotificationChannel(id) ?: return "渠道未开启"
        return when {
            channel.importance == NotificationManager.IMPORTANCE_NONE -> "渠道已关闭"
            channel.importance < NotificationManager.IMPORTANCE_DEFAULT || channel.sound == null -> "渠道已静音，点按设置提示音"
            else -> "渠道已开启提示音"
        }
    }

    fun test(): Boolean {
        if (!allowed() || !channelEnabled()) return false
        val played = sounds.playNotification(CHANNEL, NotificationSoundCue.TurnCompleted)
        manager.notify(TEST_ID, Notification.Builder(context, CHANNEL).setSmallIcon(R.mipmap.ic_launcher)
            .apply { if (played) setGroup("notice_test").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }
            .setContentTitle("MyCodex 测试通知").setContentText("请确认能听到任务提醒的提示音。未测试远程连接。")
            .setTimeoutAfter(30000).setAutoCancel(true).build())
        return true
    }

    fun setResumed(value: Boolean) {
        resumed = value
        refreshAccess()
    }

    fun refreshAccess() {
        if (!resumed) {
            updateConnection()
            return
        }
        val enabled = allowed() && channelEnabled()
        val changed = enabled != state.getBoolean("enabled", true)
        if (enabled && changed) window = null
        state.edit {
            if (enabled && changed) remove("window")
            putBoolean("enabled", enabled)
        }
        updateConnection(restart = changed)
        if (!enabled || cloud.sessions.identity.value == null || !background.value) listening.value = false
        else if (!listening.value) listening.value = RemoteTaskForegroundService.listen(context)
    }

    fun setMonitoring(value: Boolean, drainLastTask: Boolean = false) {
        if (value && monitoring) return
        drain?.cancel()
        monitoring = value
        if (!value) listening.value = false
        if (!value && drainLastTask && !resumed && connection?.isActive == true) {
            // The last snapshot may reach idle just before the computer commits its completion to Cloud.
            drain = scope.launch { delay(8000); updateConnection() }
        } else updateConnection()
    }

    fun setBackground(value: Boolean) {
        state.edit { putBoolean("background", value) }
        background.value = value
        if (value) refreshAccess() else listening.value = false
    }

    fun setPreview(value: Boolean) {
        state.edit { putBoolean("preview", value) }
        previews.value = value
        if (!value) cancelDisplayed()
        updateConnection(restart = true)
    }

    fun updateConnection(restart: Boolean = false) {
        val owner = cloud.sessions.identity.value
        val active = owner != null && (resumed || monitoring)
        if (active && !restart && connection?.isActive == true) return
        connection?.cancel()
        // Refreshing a subscription (for example after changing previews) isn't a disconnect.
        if (owner == null || !active) {
            connected.value = false
            return
        }
        val principal = owner.accountId + "/" + owner.deviceId
        if (state.getString("owner", principal) != principal) logout()
        state.edit { putString("owner", principal) }
        connection = scope.launch {
            var cursor = ""
            var wait = 1000L
            while (isActive && cloud.sessions.owns(owner.accountId, owner.deviceId)) {
                try {
                    val response = try { cloud.liveNotices(cursor, previews.value && allowed() && channelEnabled()) }
                    catch (e: CloudError) {
                        if (e.status != 404) throw e
                        connected.value = false
                        listening.value = false
                        refreshHistory(owner)
                        return@launch
                    }
                    val snapshot = response.optJSONObject("snapshot")
                    if (snapshot != null) {
                        if (!cloud.sessions.owns(owner.accountId, owner.deviceId)) return@launch
                        val next = NoticeWindow.read(snapshot)
                        reconcileGrants(next)
                        val events = snapshot.getJSONArray("events")
                        val rows = List(events.length()) { events.getJSONObject(it) }
                        val current = window
                        val more = if (current != null && next.floor > current.floor && next.events.none(current.events::contains)) {
                            val history = catchUp(next.floor, current)
                            // Paging can outlive the grant that authorized this snapshot, including its previews.
                            if (currentBindings() != next.bindings) {
                                cursor = ""
                                continue
                            }
                            history
                        } else emptyList()
                        ensureActive()
                        if (!cloud.sessions.owns(owner.accountId, owner.deviceId)) return@launch
                        applySnapshot(next, rows, more)
                        cursor = response.getString("cursor")
                    }
                    connected.value = true
                    wait = 1000L
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) {
                    connected.value = false
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(30000L)
                }
            }
        }
    }

    private suspend fun currentBindings() = cloud.targets().filter { it.grant == "approved" }.associate { it.id to it.bindingVersion }

    /** A rolling server upgrade can leave the original history available without live delivery. */
    private suspend fun refreshHistory(owner: CloudSessionStore.Identity) {
        val bindings = currentBindings()
        val (rows, cursor) = cloud.notices()
        val previous = window
        val next = NoticeWindow(bindings, previous?.invites.orEmpty(), rows.mapTo(mutableSetOf()) { it.historyKey }, cursor)
        if (!cloud.sessions.owns(owner.accountId, owner.deviceId)) return
        reconcileGrants(next)
        val more = if (previous != null && cursor > previous.floor && next.events.none(previous.events::contains)) {
            val history = catchUp(cursor, previous)
            if (currentBindings() != bindings) return
            history
        } else emptyList()
        if (cloud.sessions.owns(owner.accountId, owner.deviceId)) applySnapshot(next, emptyList(), rows + more)
    }

    private suspend fun catchUp(before: Long, previous: NoticeWindow): List<CloudNotice> {
        val result = mutableListOf<CloudNotice>()
        var cursor = before
        while (cursor > previous.floor) {
            val (page, older) = cloud.notices(cursor)
            result.addAll(page.filter { it.fresh(java.time.Instant.now()) })
            if (page.any { it.historyKey in previous.events } || older >= cursor) break
            cursor = older
        }
        return result
    }

    private fun reconcileGrants(next: NoticeWindow) {
        val previous = window
        val now = System.currentTimeMillis()
        if (previous?.bindings == next.bindings && previous.invites == next.invites && now - lastCleanup < 86400000) return
        lastCleanup = now
        previous?.bindings?.forEach { (target, version) ->
            if (next.bindings[target] != version) revoked[target] = version
        }
        next.bindings.keys.forEach(revoked::remove)
        store.edit {
            for ((id, raw) in store.all) {
                val row = runCatching { JSONObject(raw as String) }.getOrNull()
                val target = row?.optString("targetId")
                val version = row?.optInt("bindingVersion") ?: 0
                val expired = row == null || now - row.optLong("time") > 7L * 86400000
                val lost = if (row?.optString("kind") == "invite") row.optString("eventId") !in next.invites
                    else target !in next.bindings || version > 0 && next.bindings[target] != version
                if (expired || lost) {
                    awaitingPreview.remove(id)?.cancel()
                    manager.cancel(id, 1)
                    row?.optString("group")?.let { manager.cancel(it, 2) }
                    remove(id)
                }
            }
        }
    }

    private fun applySnapshot(next: NoticeWindow, rows: List<JSONObject>, older: List<CloudNotice>) {
        val previous = window
        val now = java.time.Instant.now()
        if (previous != null) {
            fun accept(event: CloudNotice, row: JSONObject?) {
                if (!previous.accepts(event, next) || !event.fresh(now)) return
                val notice = event.copy(bindingVersion = next.bindings.getValue(event.targetId),
                    kind = if (event.kind == "approval") "request" else event.kind)
                post(notice, row)
            }
            older.asReversed().forEach { accept(it, null) }
            rows.asReversed().forEach { accept(CloudNotice.read(it), it) }
            if (!resumed) for (request in next.invites - previous.invites) {
                post(CloudNotice(request, "", "", "", "invite"), null)
            }
        }
        window = next
        state.edit { putString("window", next.encode()) }
        revision.value++
    }

    // Return true only for the open conversation. Background notices handle their own sound.
    fun onRelay(binding: DeviceBinding, event: RemoteEventPayload): Boolean {
        if (!cloud.owns(binding) || event.replayed || event.errorCode != null) return false
        val notice = event.notice(binding.hostId, binding.bindingVersion) ?: return resumed
        if ((event.sourceVersion != null && event.sourceVersion != binding.bindingVersion) || !permitted(binding)) return false
        return post(notice, null, event.payload.optBoolean("isSubAgent"))
    }

    fun permitted(binding: DeviceBinding): Boolean {
        val version = binding.bindingVersion
        return cloud.owns(binding) && (revoked[binding.hostId] ?: -1) < version &&
            (window?.bindings?.get(binding.hostId) ?: 0) <= version
    }

    private fun post(notice: CloudNotice, row: JSONObject?, subAgent: Boolean = false): Boolean {
        val account = cloud.accountId() ?: return false
        val device = cloud.sessions.deviceId ?: return false
        val visible = isViewing(notice)
        val session = listOf(account, device, notice.targetId, notice.bindingVersion, notice.mode, notice.sessionId).joinToString("/")
        val group = if (notice.kind == "invite") notice.eventId else UUID.nameUUIDFromBytes(session.toByteArray()).toString()
        val id = UUID.nameUUIDFromBytes((session + "/" + notice.eventId).toByteArray()).toString()
        val existing = store.getString(id, null)?.let(::JSONObject)
        val refine = existing?.optString("kind") == "request" && notice.kind != "request"
        val route = existing ?: JSONObject().put("account", account).put("device", device).put("targetId", notice.targetId)
            .put("sessionId", notice.sessionId).put("eventId", notice.eventId).put("bindingVersion", notice.bindingVersion)
            .put("mode", notice.mode).put("kind", notice.kind).put("group", group).put("time", System.currentTimeMillis())
            .put("visible", visible).put("subAgent", subAgent)
        if (refine) route.put("kind", notice.kind)
        val cue = visible && row == null && route.optBoolean("visible") && !route.optBoolean("played")
        if (cue) route.put("played", true)
        if (existing == null || refine || cue) store.edit { putString(id, route.toString()) }
        if (visible) {
            awaitingPreview.remove(id)?.cancel()
            return cue
        }
        if (existing?.optBoolean("visible") == true || !allowed() || !channelEnabled()) return false
        val preview = row?.takeIf { canPreview() && (it.nonBlankString("title") != null || it.nonBlankString("text") != null) }
        if (existing != null && preview == null && !refine) return false

        // Android can mute the first alert if a silent update replaces it before the sound starts.
        val pending = awaitingPreview.remove(id)
        pending?.cancel()
        if (existing == null && row == null && notice.kind != "invite" && canPreview()) {
            awaitingPreview[id] = scope.launch {
                delay(500)
                awaitingPreview.remove(id)
                display(id, null, update = false)
            }
        } else if (existing != null && pending == null) {
            // Let the original alert play before adding a late preview or a more specific request type.
            scope.launch {
                delay(1500)
                display(id, preview, update = true)
            }
        } else display(id, preview, update = false)
        return false
    }

    private fun isViewing(notice: CloudNotice) =
        resumed && viewing == Triple(notice.targetId, notice.mode, notice.sessionId) && unlocked()

    private fun canPreview() = previews.value && unlocked()

    private fun unlocked() = context.getSystemService(PowerManager::class.java).isInteractive &&
        !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun display(id: String, row: JSONObject?, update: Boolean) {
        val route = store.getString(id, null)?.let(::JSONObject) ?: return
        if (!cloud.sessions.owns(route.getString("account"), route.getString("device")) || !allowed() || !channelEnabled()) return
        val notice = CloudNotice.read(route)
        if (isViewing(notice)) return
        val group = route.getString("group")
        val showText = canPreview()
        val preview = row?.takeIf { showText }
        val active = manager.activeNotifications
        val prior = active.firstOrNull { it.tag == id && it.id == 1 }
        if (update && prior == null) return
        val priorText = prior?.notification?.takeIf { showText && it.visibility == Notification.VISIBILITY_SECRET }?.extras
        val title = preview?.nonBlankString("title") ?: priorText?.getString(Notification.EXTRA_SUB_TEXT)
        val text = preview?.nonBlankString("text") ?: priorText?.getString(Notification.EXTRA_TEXT)
        val body = text ?: if (notice.kind == "invite") "打开 MyCodex 查看邀请" else "打开会话查看电脑上的最新状态"
        val visibility = if (title != null || text != null) Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE
        val launch = Intent(context, MainActivity::class.java).setAction(PREFIX + id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val intent = PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun builder() = Notification.Builder(context, CHANNEL).setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(intent).setAutoCancel(true).setGroup(group).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
        val hidden = builder().setContentTitle("MyCodex 有新提醒").build()
        val cue = when {
            notice.kind != "completed" -> NotificationSoundCue.ApprovalRequested
            route.optBoolean("subAgent") -> NotificationSoundCue.SubAgentCompleted
            else -> NotificationSoundCue.TurnCompleted
        }
        val appHandled = !sounds.currentSettings().enabled(cue) || !update && sounds.playNotification(CHANNEL, cue)
        val notification = builder().setContentTitle("MyCodex ${notice.label}").setSubText(title).setContentText(body)
            .apply { if (appHandled) setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }
            .setStyle(Notification.BigTextStyle().bigText(body)).setVisibility(visibility)
            .setPublicVersion(hidden).setOnlyAlertOnce(update).build()
        manager.notify(id, 1, notification)
        if (active.any { it.id == 1 && it.tag != id && it.notification.group == group }) {
            manager.notify(group, 2, builder().setGroupSummary(true).setContentTitle("MyCodex 会话提醒")
                .setContentText("打开查看最新消息").build())
        }
    }

    fun receive(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        if (!action.startsWith(PREFIX)) return false
        val id = action.removePrefix(PREFIX)
        val record = store.getString(id, null)
        if (record != null) {
            val row = runCatching { JSONObject(record) }.getOrNull() ?: return true
            if (row.optString("account") == cloud.accountId() && row.optString("device") == cloud.sessions.deviceId)
                open.value = CloudNotice.read(row)
        }
        return true
    }

    private fun cancelDisplayed() {
        manager.activeNotifications.filter { it.notification.channelId == CHANNEL }.forEach { manager.cancel(it.tag, it.id) }
    }

    fun logout() {
        connection?.cancel()
        awaitingPreview.values.forEach { it.cancel() }
        awaitingPreview.clear()
        connected.value = false
        listening.value = false
        window = null
        revoked.clear()
        drain?.cancel()
        viewing = null
        cancelDisplayed()
        state.edit { remove("owner"); remove("window"); remove("enabled") }
        store.edit { clear() }
        open.value = null
    }

    companion object {
        const val CHANNEL = "cloud_task_events_v2"
        private const val TEST_ID = 1002
        private const val PREFIX = "com.mycodex.mobile.CLOUD_NOTICE."
    }
}
