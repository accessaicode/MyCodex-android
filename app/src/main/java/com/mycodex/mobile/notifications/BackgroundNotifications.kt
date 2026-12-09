package com.mycodex.mobile.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mycodex.mobile.MainActivity
import com.mycodex.mobile.R
import com.mycodex.mobile.coding.CodingRemoteMode
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.security.MessageDigest

/** Only fixed notification text and opaque navigation IDs leave the encrypted app channel. */
internal class BackgroundNotifications(private val context: Context) {
    private val preferences = context.getSharedPreferences("background_notifications", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(BackgroundNotificationSettings(
        enabled = preferences.getBoolean("enabled", false),
        requests = preferences.getBoolean("requests", true),
        completed = preferences.getBoolean("completed", true),
        allSessions = preferences.getBoolean("all_sessions", true),
    ))
    val settings = mutableSettings.asStateFlow()
    val status = MutableStateFlow("后台接收尚未启动")
    private val seen = LinkedHashSet(preferences.getStringSet("seen", emptySet()).orEmpty())
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun save(value: BackgroundNotificationSettings): Boolean {
        if (!preferences.edit().putBoolean("enabled", value.enabled).putBoolean("requests", value.requests)
                .putBoolean("completed", value.completed).putBoolean("all_sessions", value.allSessions).commit()) return false
        mutableSettings.value = value
        if (!value.enabled) cancelEvents()
        return true
    }

    fun selectSessions(hostId: String?, coding: String?, office: String?) {
        preferences.edit().putString("selected_host", hostId)
            .putStringSet("selected_sessions", setOfNotNull(coding, office)).apply()
    }

    fun selectedSessions(hostId: String): Set<String> =
        if (preferences.getString("selected_host", null) == hostId)
            preferences.getStringSet("selected_sessions", emptySet()).orEmpty().toSet() else emptySet()

    fun allowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun handle(event: RemoteEventPayload, hostId: String, foreground: Boolean) {
        observeGoal(event, hostId)
        if (event.eventType in setOf("approval.completed", "tool.input.completed", "plan.execution.completed")) {
            val identity = event.payload.optString("requestId").ifBlank { event.requestId.orEmpty() }
            val requestedType = event.eventType.removeSuffix(".completed") + ".requested"
            manager.cancel(tag(JSONArray(listOf(hostId, requestedType, "", identity)).toString()), EVENT_ID)
            return
        }
        val notice = taskNotification(event, settings.value, selectedSessions(hostId)) ?: return
        val key = tag(notice.key(hostId))
        if (key in seen) {
            if (goalNotificationTitle(event) != null) forgetGoal(hostId, notice.mode, notice.sessionId)
            return
        }
        // Visible requests are already presented by the app; reconnect replay must not alert them again.
        if (foreground || (allowed() && post(notice, hostId, key))) {
            remember(key)
            if (goalNotificationTitle(event) != null) forgetGoal(hostId, notice.mode, notice.sessionId)
        }
    }

    fun pendingGoals(hostId: String): List<Pair<CodingRemoteMode, String>> =
        preferences.getStringSet("goals_${tag(hostId)}", emptySet()).orEmpty().mapNotNull { value ->
            val parts = value.split(':', limit = 2)
            val mode = CodingRemoteMode.entries.firstOrNull { it.name == parts.firstOrNull() }
            if (mode != null && parts.size == 2 && parts[1].isNotBlank()) mode to parts[1] else null
        }

    fun forgetGoal(hostId: String, mode: String?, sessionId: String) {
        val key = "goals_${tag(hostId)}"
        val values = preferences.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        values.remove("$mode:$sessionId")
        preferences.edit().putStringSet(key, values).apply()
    }

    private fun observeGoal(event: RemoteEventPayload, hostId: String) {
        if (!settings.value.enabled || event.errorCode != null) return
        val mode = CodingRemoteMode.entries.firstOrNull { event.eventType.startsWith(it.eventPrefix + ".") } ?: return
        val session = event.payload.optString("sessionId").takeIf { it.isNotBlank() && it.length <= 512 } ?: return
        if (event.eventType == mode.event("goal.updated") && event.payload.optString("goalStatus") == "cleared") {
            forgetGoal(hostId, mode.name, session)
            return
        }
        if (!event.payload.optBoolean("goalManaged") && event.eventType != mode.event("goal.updated")) return
        if (!settings.value.allSessions && session !in selectedSessions(hostId)) return
        val key = "goals_${tag(hostId)}"
        val values = LinkedHashSet(preferences.getStringSet(key, emptySet()).orEmpty())
        values.add("${mode.name}:$session")
        while (values.size > 128) values.remove(values.first())
        preferences.edit().putStringSet(key, values).apply()
    }

    fun reconcilePending(hostId: String, pending: Map<String, Set<String>>) {
        for (entry in manager.activeNotifications) {
            if (entry.tag?.startsWith(TAG_PREFIX) != true) continue
            val extras = entry.notification.extras
            val type = extras.getString("request_type") ?: continue
            if (extras.getString("host_id") == hostId && extras.getString("request_id") !in pending[type].orEmpty()) {
                manager.cancel(entry.tag, entry.id)
            }
        }
    }

    fun cancelEvents() {
        manager.activeNotifications.filter { it.tag?.startsWith(TAG_PREFIX) == true }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    fun testNotification(): Boolean {
        if (!allowed()) return false
        createChannels()
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_TEST, true)
            .setData(Uri.parse("${context.packageName}://notification-test"))
        return try {
            manager.notify("${TAG_PREFIX}test", EVENT_ID, NotificationCompat.Builder(context, REQUEST_CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher).setContentText("本地通知测试")
                .setTicker("本地通知测试")
                .setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).build())
            true
        } catch (_: SecurityException) { false }
    }

    private fun post(notice: TaskNotification, hostId: String, key: String): Boolean {
        createChannels()
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .setData(Uri.Builder().scheme(context.packageName).authority("notification").appendPath(key).build())
            .putExtra(EXTRA_HOST, hostId).putExtra(EXTRA_SESSION, notice.sessionId).putExtra(EXTRA_MODE, notice.mode)
        val extras = Bundle().apply {
            putString("host_id", hostId)
            if (notice.request) { putString("request_type", notice.eventType); putString("request_id", notice.identity) }
        }
        val notification = NotificationCompat.Builder(context, if (notice.request) REQUEST_CHANNEL else COMPLETION_CHANNEL)
            // Notification listeners need the standard body; keep the fixed label in one visible place.
            .setSmallIcon(R.mipmap.ic_launcher).setContentText(notice.title)
            // Android sends ticker text in TYPE_NOTIFICATION_STATE_CHANGED for accessibility services.
            .setTicker(notice.title)
            .setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(if (notice.request) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_STATUS)
            .addExtras(extras).build()
        return try { manager.notify(key, EVENT_ID, notification); true } catch (_: SecurityException) { false }
    }

    private fun createChannels() {
        manager.createNotificationChannels(listOf(
            NotificationChannel(REQUEST_CHANNEL, "需要处理的请求", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
            NotificationChannel(COMPLETION_CHANNEL, "任务完成", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
        ))
    }

    private fun remember(key: String) {
        seen.add(key)
        while (seen.size > 512) seen.remove(seen.first())
        preferences.edit().putStringSet("seen", seen.toSet()).apply()
    }

    private fun tag(key: String): String = TAG_PREFIX + MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private const val TAG_PREFIX = "mycodex_event:"
        private const val EVENT_ID = 2001
        internal const val REQUEST_CHANNEL = "remote_requests"
        internal const val COMPLETION_CHANNEL = "remote_completions"
        private const val EXTRA_HOST = "notification_host"
        private const val EXTRA_SESSION = "notification_session"
        private const val EXTRA_MODE = "notification_mode"
        private const val EXTRA_TEST = "notification_test"

        fun destination(intent: Intent?): NotificationDestination? {
            if (intent?.getBooleanExtra(EXTRA_TEST, false) == true) return NotificationDestination(null, null, null, test = true)
            val host = intent?.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() && it.length <= 512 } ?: return null
            val session = intent.getStringExtra(EXTRA_SESSION)?.takeIf { it.isNotBlank() && it.length <= 512 } ?: return null
            val mode = intent.getStringExtra(EXTRA_MODE)?.takeIf { it == "Coding" || it == "Office" }
            return NotificationDestination(host, session, mode)
        }
    }
}
