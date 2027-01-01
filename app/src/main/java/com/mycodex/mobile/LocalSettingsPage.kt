package com.mycodex.mobile

import android.Manifest
import androidx.core.content.edit
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.mycodex.mobile.cloud.CloudNotices
import androidx.compose.material3.TextButton
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mycodex.mobile.notifications.NotificationSoundCue
import com.mycodex.mobile.notifications.NotificationSoundSettings
import com.mycodex.mobile.ui.theme.ThemeMode

@Composable
internal fun NotificationPermissionPrompt() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("notice_permission", 0) }
    var asked by remember { mutableStateOf(preferences.getBoolean("asked", false)) }
    val notices = (context.applicationContext as MyCodexApplication).cloudNotices
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notices.refreshAccess() }
    if (asked || notices.allowed()) return
    val lifecycle by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    fun dismiss() {
        preferences.edit { putBoolean("asked", true) }
        asked = true
    }
    if (lifecycle == Lifecycle.State.RESUMED) TitledAlertDialog(onDismissRequest = ::dismiss, title = "接收任务提醒",
        text = { Text("任务完成或需要你处理时，MyCodex 会发送通知。后台接收和正文预览默认开启，可在本机设置中分别关闭。") },
        confirmButton = { TextButton(onClick = { dismiss(); permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("继续") } },
        dismissButton = { TextButton(onClick = ::dismiss) { Text("暂不开启") } })
}

@Composable
internal fun LocalSettingsPage(
    themeMode: ThemeMode,
    focusRequest: ThemeFocusRequest?,
    onFocusRestored: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Boolean,
    notificationSoundSettings: NotificationSoundSettings,
    onNotificationSoundSettingChanged: (NotificationSoundCue, Boolean) -> Boolean,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    val notices = (context.applicationContext as MyCodexApplication).cloudNotices
    var systemNotifications by remember { mutableStateOf(notices.allowed()) }
    var channelEnabled by remember { mutableStateOf(notices.channelEnabled()) }
    var taskSound by remember { mutableStateOf(notices.channelStatus(CloudNotices.CHANNEL)) }
    var connectionSound by remember { mutableStateOf(notices.channelStatus(notices.connectionChannel)) }
    val background by notices.background.collectAsState()
    val listening by notices.listening.collectAsState()
    val previews by notices.previews.collectAsState()
    val connected by notices.connected.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        systemNotifications = notices.allowed()
        channelEnabled = notices.channelEnabled()
        taskSound = notices.channelStatus(CloudNotices.CHANNEL)
        connectionSound = notices.channelStatus(notices.connectionChannel)
    }
    var errorText by rememberSaveable { mutableStateOf<String?>(null) }
    var failureGeneration by rememberSaveable { mutableIntStateOf(0) }
    val composerPreferences = (context.applicationContext as MyCodexApplication).composerPreferences
    val enterSends by composerPreferences.enterSends.collectAsState()
    val simplifyMarkdown by composerPreferences.simplifyMarkdown.collectAsState()

    fun updateSoundSetting(cue: NotificationSoundCue, enabled: Boolean) {
        if (onNotificationSoundSettingChanged(cue, enabled)) {
            errorText = null
        } else {
            failureGeneration += 1
            errorText = "无法保存音效设置，请重试。"
        }
    }

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        errorText?.let { message ->
            key(failureGeneration) {
                Text(message, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { AppSettingsHeading("主题") }
            item {
                ThemeSettingsGroup(
                    themeMode = themeMode,
                    focusRequest = focusRequest,
                    onFocusRestored = onFocusRestored,
                    onThemeModeSelected = { mode ->
                        if (onThemeModeSelected(mode)) {
                            errorText = null
                        } else {
                            failureGeneration += 1
                            errorText = "无法保存主题设置，请重试。"
                        }
                    },
                )
            }
            item { AppSettingsHeading("消息") }
            item {
                AppSettingsGroup {
                    AppSwitchRow("简化 Markdown 格式", simplifyMarkdown, "local_simplify_markdown") { enabled ->
                        if (composerPreferences.setSimplifyMarkdown(enabled)) {
                            errorText = null
                        } else {
                            failureGeneration++
                            errorText = "无法保存消息设置，请重试。"
                        }
                    }
                }
            }
            item { AppSettingsHeading("输入") }
            item {
                AppSettingsGroup {
                    AppSwitchRow("回车发送", enterSends, "local_enter_sends") { enabled ->
                        if (composerPreferences.setEnterSends(enabled)) {
                            errorText = null
                        } else {
                            failureGeneration += 1
                            errorText = "无法保存输入设置，请重试。"
                        }
                    }
                }
            }
            // Its own heading, so TalkBack heading navigation does not file it under the theme group.
            item { AppSettingsHeading("通知") }
            item {
                fun settings(channel: String? = null) {
                    try {
                        val action = if (channel != null) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS
                        context.startActivity(Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, channel))
                    } catch (_: ActivityNotFoundException) {
                        failureGeneration++
                        errorText = "无法打开系统通知设置，请在系统设置中查看 MyCodex 的通知权限。"
                    }
                }
                AppSettingsGroup {
                    WorkRow("系统通知", if (systemNotifications) "已允许" else "未允许") { settings() }
                    AppSettingsGroupDivider()
                    WorkRow("任务完成与审批", taskSound) { settings(CloudNotices.CHANNEL) }
                    AppSettingsGroupDivider()
                    WorkRow("后台连接状态", connectionSound) { settings(notices.connectionChannel) }
                    AppSettingsGroupDivider()
                    WorkRow("发送测试通知", "检查本机通知和提示音") {
                        if (!notices.test()) settings(CloudNotices.CHANNEL.takeIf { notices.allowed() })
                    }
                }
            }
            item {
                AppSettingsGroup {
                    AppSwitchRow("后台接收任务提醒", background, "local_background_notices",
                        detail = "会显示常驻通知并增加耗电，深度休眠时可能延迟。") { notices.setBackground(it) }
                    AppSettingsGroupDivider()
                    AppSwitchRow("显示通知正文预览", previews, "local_preview_notices",
                        detail = "亮屏且已解锁时，通知可显示会话标题和回复。") { notices.setPreview(it) }
                }
            }
            item {
                val status = when {
                    !background -> ""
                    !systemNotifications || !channelEnabled -> "允许系统通知并开启任务提醒渠道后，将自动接收。"
                    !listening -> "后台接收尚未启动，请检查登录状态。"
                    connected -> "已连接。"
                    else -> "正在重新连接。"
                }
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (line in listOf(status, "后台和锁屏时也会响铃。默认使用 MyCodex 音效，音量跟随系统通知音量。不在应用内时，后台连接断开或恢复用短音提示。")) {
                        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { AppSettingsHeading("音效提示") }
            item {
                AppSettingsGroup {
                    AppSwitchRow("对话结束", notificationSoundSettings.turnCompletedEnabled, "local_sound_turn_completed") {
                        updateSoundSetting(NotificationSoundCue.TurnCompleted, it)
                    }
                    AppSettingsGroupDivider()
                    AppSwitchRow("子代理结束", notificationSoundSettings.subAgentCompletedEnabled, "local_sound_subagent_completed") {
                        updateSoundSetting(NotificationSoundCue.SubAgentCompleted, it)
                    }
                    AppSettingsGroupDivider()
                    AppSwitchRow("收到审批或提问", notificationSoundSettings.approvalRequestedEnabled, "local_sound_approval_requested") {
                        updateSoundSetting(NotificationSoundCue.ApprovalRequested, it)
                    }
                    AppSettingsGroupDivider()
                    AppSwitchRow("消息发送成功", notificationSoundSettings.messageSentEnabled, "local_sound_message_sent") {
                        updateSoundSetting(NotificationSoundCue.MessageSent, it)
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeSettingsGroup(
    themeMode: ThemeMode,
    focusRequest: ThemeFocusRequest?,
    onFocusRestored: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
) {
    Box(Modifier.testTag("local_theme_group")) {
        AppSettingsGroup {
            ThemeMode.entries.forEachIndexed { index, mode ->
                val tag = "local_theme_${mode.persistedValue}"
                key(tag) {
                    NativeAccessibleActionRow(
                        title = when (mode) {
                            ThemeMode.System -> "跟随系统"
                            ThemeMode.Light -> "浅色"
                            ThemeMode.Dark -> "深色"
                        },
                        body = "",
                        testTag = tag,
                        restoreFocus = focusRequest?.targetTag == tag,
                        restoreFocusGeneration = focusRequest?.generation,
                        onFocusRestored = onFocusRestored,
                        onClick = {
                            if (mode != themeMode) {
                                onThemeModeSelected(mode)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        selected = mode == themeMode,
                    )
                }
                if (index != ThemeMode.entries.lastIndex) AppSettingsGroupDivider()
            }
        }
    }
}
