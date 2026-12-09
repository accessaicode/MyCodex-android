package com.mycodex.mobile.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mycodex.mobile.AppSettingsGroup
import com.mycodex.mobile.AppSettingsGroupDivider
import com.mycodex.mobile.AppSettingsHeading
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.NativeAccessibleActionRow
import com.mycodex.mobile.relay.RemoteTaskForegroundService

@Composable
internal fun BackgroundNotificationSettingsContent() {
    val context = LocalContext.current
    val app = context.applicationContext as MyCodexApplication
    val notifications = app.backgroundNotifications
    val settings by notifications.settings.collectAsState()
    val status by notifications.status.collectAsState()
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAction by rememberSaveable { mutableStateOf<String?>(null) }
    var externalOrigin by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreTarget by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refresh++
        restoreTarget = externalOrigin
        externalOrigin = null
    }
    val permitted = remember(refresh) { notifications.allowed() }
    val notificationManager = context.getSystemService(NotificationManager::class.java)
    val requestChannel = remember(refresh) { notificationManager.getNotificationChannel(BackgroundNotifications.REQUEST_CHANNEL) }
    val completionChannel = remember(refresh) { notificationManager.getNotificationChannel(BackgroundNotifications.COMPLETION_CHANNEL) }
    val batteryExempt = remember(refresh) { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }

    fun save(value: BackgroundNotificationSettings) {
        if (!notifications.save(value)) { feedback = "无法保存通知设置，请重试。"; return }
        feedback = null
        RemoteTaskForegroundService.updateMonitoring(context)
    }
    fun perform(action: String) {
        if (action == "enable") save(settings.copy(enabled = true))
        else feedback = if (notifications.testNotification()) "已发送本地测试通知，请在通知栏查看。这不代表电脑连接成功。" else "通知未能显示，请检查系统通知权限。"
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh++
        val action = pendingAction
        pendingAction = null
        if (granted && action != null) perform(action)
        else feedback = "尚未允许通知，请打开系统通知设置。"
    }
    fun request(action: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingAction = action
            externalOrigin = if (action == "enable") "background_notifications_enabled" else "background_notifications_test"
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!notifications.allowed()) feedback = "系统通知已关闭，请打开系统通知设置。"
        else perform(action)
    }
    fun openSettings(intent: Intent, origin: String) {
        try { externalOrigin = origin; context.startActivity(intent) }
        catch (_: android.content.ActivityNotFoundException) { feedback = "此手机没有对应设置入口，请在系统设置中搜索本应用。" }
    }
    @Composable
    fun Row(title: String, body: String, tag: String, onClick: () -> Unit) {
        NativeAccessibleActionRow(title = title, body = body, testTag = tag,
            restoreFocus = restoreTarget == tag, restoreFocusGeneration = refresh.toLong(),
            onFocusRestored = { restoreTarget = null }, onClick = onClick,
            modifier = Modifier.fillMaxWidth(), contentDescription = "$title，$body")
    }

    Column {
        AppSettingsHeading("后台通知")
        AppSettingsGroup {
            Row("持续接收后台通知", if (settings.enabled) "已开启" else "已关闭", "background_notifications_enabled") {
                if (settings.enabled) save(settings.copy(enabled = false)) else request("enable")
            }
            AppSettingsGroupDivider()
            Row("输入、审批和计划请求", if (settings.requests) "已开启" else "已关闭", "background_notifications_requests") { save(settings.copy(requests = !settings.requests)) }
            AppSettingsGroupDivider()
            Row("任务完成通知", if (settings.completed) "已开启" else "已关闭", "background_notifications_completed") { save(settings.copy(completed = !settings.completed)) }
            AppSettingsGroupDivider()
            Row("通知范围", if (settings.allSessions) "当前电脑的全部会话" else "编码与办公各自当前选中的会话", "background_notifications_scope") { save(settings.copy(allSessions = !settings.allSessions)) }
            AppSettingsGroupDivider()
            Row("发送本地测试通知", "只验证通知显示与点击", "background_notifications_test") { request("test") }
            AppSettingsGroupDivider()
            Row("系统通知设置", if (permitted) "已允许通知" else "尚未允许通知", "background_notifications_permission") {
                openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), "background_notifications_permission")
            }
            AppSettingsGroupDivider()
            Row("输入请求提醒方式", channelDescription(requestChannel), "background_notifications_request_channel") {
                openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, BackgroundNotifications.REQUEST_CHANNEL), "background_notifications_request_channel")
            }
            AppSettingsGroupDivider()
            Row("任务完成提醒方式", channelDescription(completionChannel), "background_notifications_completion_channel") {
                openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, BackgroundNotifications.COMPLETION_CHANNEL), "background_notifications_completion_channel")
            }
            AppSettingsGroupDivider()
            Row("电池优化设置", if (batteryExempt) "已忽略电池优化" else "建议将 MyCodex 设置为不优化", "background_notifications_battery") {
                openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), "background_notifications_battery")
            }
            AppSettingsGroupDivider()
            Row("应用系统设置", "可检查自启动、后台联网和省电策略", "background_notifications_system") {
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")), "background_notifications_system")
            }
        }
        Text(if (settings.enabled) status else "后台接收已关闭", modifier = Modifier.padding(top = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite })
        Text("开启后仅监听当前连接的电脑，在后台收到事件时提醒。通知不含对话内容。请允许后台运行；保持接收会增加耗电。手机重启或系统停止应用后，请重新打开 MyCodex。",
            modifier = Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        feedback?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

private fun channelDescription(channel: NotificationChannel?): String {
    if (channel == null) return "收到通知后可设置"
    if (channel.importance == NotificationManager.IMPORTANCE_NONE) return "系统已关闭此类通知"
    val display = if (channel.importance >= NotificationManager.IMPORTANCE_HIGH) "横幅已开启" else "横幅未开启"
    val vibration = if (channel.shouldVibrate()) "振动已开启" else "振动未开启"
    return "$display，$vibration"
}
