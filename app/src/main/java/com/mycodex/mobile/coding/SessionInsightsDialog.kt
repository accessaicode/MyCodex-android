package com.mycodex.mobile.coding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mycodex.mobile.NativeAccessibleButton
import com.mycodex.mobile.TitledAlertDialog
import com.mycodex.mobile.destructiveTextButtonColors
import com.mycodex.mobile.relay.RemoteCommandPayload
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun SessionInsightsDialog(
    session: CodingSession,
    goals: Boolean,
    repository: SessionInsightsRepository,
    foregroundRefreshToken: Int,
    onClose: () -> Unit,
    onStarted: () -> Unit,
) {
    var data by remember(repository, session.id) { mutableStateOf<SessionInsights?>(null) }
    var reading by remember { mutableStateOf(true) }
    var writing by remember { mutableStateOf(false) }
    val busy = reading || writing
    var refresh by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("正在读取。") }
    var objective by rememberSaveable(session.id) { mutableStateOf("") }
    var budget by rememberSaveable(session.id) { mutableStateOf("") }
    var editedVersion by rememberSaveable(session.id) { mutableStateOf<String?>(null) }
    var confirmation by remember(repository) { mutableStateOf<RemoteCommandPayload?>(null) }
    var uncertain by rememberSaveable(session.id) { mutableStateOf(false) }
    var needsRefresh by rememberSaveable(session.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val conflict = editedVersion != null && editedVersion != data?.goalVersion

    fun useCurrent(current: SessionInsights) {
        objective = current.goal?.objective.orEmpty()
        budget = formatGoalBudget(current.goal?.tokenBudget)
        editedVersion = null
    }

    LaunchedEffect(session.id, repository, foregroundRefreshToken, refresh) {
        snapshotFlow { writing }.first { !it }
        reading = true
        confirmation = null
        status = "正在读取。"
        val result = repository.load(session.id, goals)
        reading = false
        val current = result.data
        if (current != null) {
            if (editedVersion == null) useCurrent(current)
            data = current
            needsRefresh = false
            status = when {
                uncertain -> "已读取电脑当前目标，未重新执行。请到会话核对上次任务是否启动。"
                editedVersion != null && editedVersion != current.goalVersion -> "电脑上的目标已变化，已保留你的草稿。"
                else -> "已刷新。"
            }
        } else {
            needsRefresh = true
            status = insightsError(result.error)
        }
    }

    fun execute(command: RemoteCommandPayload) {
        confirmation = null
        if (writing || reading || needsRefresh || command.payload.optString("expectedGoalVersion") != data?.goalVersion) return
        writing = true
        uncertain = true
        needsRefresh = true
        status = if (command.commandType.endsWith(".clear")) "正在清除目标。" else "正在设置目标并开始执行。"
        scope.launch {
            val result = try { repository.execute(command) } finally { writing = false }
            if (result.error != null) {
                uncertain = result.error in setOf("request_timeout", "unavailable", "connection_unavailable", "send_failed",
                    "invalid_response", "operation_outcome_unknown", "operation_conflict", "operation_expired", "operation_failed")
                status = if (uncertain) "操作结果未确认，请核实上次操作。核实只读取当前目标。" else insightsError(result.error)
            } else {
                uncertain = !result.started && !result.goalSaved && !result.cleared
                needsRefresh = uncertain
                data = result.data
                if (!uncertain) result.data?.let { useCurrent(it) }
                when {
                    result.started -> onStarted()
                    result.goalSaved -> status = "目标已设置，但未确认启动。请进入会话检查执行状态。"
                    result.cleared -> status = "目标已清除。"
                    else -> status = "操作结果尚未确认，请刷新查看。"
                }
            }
        }
    }

    val title = if (goals) "目标" else "统计"
    Dialog(onDismissRequest = { if (!writing) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, windowTitle = title)) {
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.padding(16.dp).fillMaxWidth().fillMaxHeight(0.9f)) {
            Column(Modifier.semantics { paneTitle = title }.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Text(session.title.take(4096), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                data?.let { current ->
                    (if (goals) goalDetailLines(current.goal) else current.lines).forEach { Text(it) }
                    if (goals && !current.goalSupported) Text("电脑当前运行时不支持目标模式。")
                    if (goals && current.goalSupported) {
                        if (!current.canManageGoal) Text("会话正在执行或压缩，请停止后再修改目标。")
                        OutlinedTextField(value = objective, onValueChange = { if (it.length <= 4000) { editedVersion = editedVersion ?: current.goalVersion; objective = it } },
                            label = { Text("目标内容") }, minLines = 3, enabled = !busy && !needsRefresh,
                            modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = budget, onValueChange = { if (it.length <= 32) { editedVersion = editedVersion ?: current.goalVersion; budget = it } },
                            label = { Text("Token 预算（万，可选）") }, singleLine = true, enabled = !busy && !needsRefresh,
                            modifier = Modifier.fillMaxWidth())
                        Text("留空表示不指定预算。例如 5 表示 5 万 Token，0.5 表示 5000 Token。")
                        if (conflict) TextButton(enabled = !busy, onClick = { useCurrent(current); status = "已载入电脑上的目标。" }) {
                            Text("放弃草稿，使用电脑上的目标")
                        }
                        NativeAccessibleButton(text = "设置并开始", enabled = !busy && current.canManageGoal && !needsRefresh,
                            testTag = "session_goal_set", restoreFocus = false, onFocusRestored = {},
                            onClick = {
                                try {
                                    require(objective.trim().length in 6..4000) { "目标需为 6 至 4000 个字符" }
                                    val command = repository.mutation(session.id, current.goalVersion, false, objective.trim(), parseGoalBudget(budget))
                                    if (current.goal != null || conflict || uncertain) confirmation = command else execute(command)
                                } catch (error: IllegalArgumentException) { status = error.message.orEmpty() }
                            }, modifier = Modifier.fillMaxWidth())
                        if (current.goal != null) NativeAccessibleButton(text = "清除目标",
                            testTag = "session_goal_clear", restoreFocus = false, onFocusRestored = {},
                            enabled = !busy && current.canManageGoal && !needsRefresh,
                            onClick = { confirmation = repository.mutation(session.id, current.goalVersion, true) },
                            modifier = Modifier.fillMaxWidth())
                    }
                }
                NativeAccessibleButton(text = if (needsRefresh && uncertain) "核实上次操作" else "刷新",
                    testTag = if (needsRefresh && uncertain) "session_goal_retry" else "session_insights_refresh",
                    restoreFocus = false, onFocusRestored = {}, enabled = !busy, onClick = { refresh++ }, modifier = Modifier.fillMaxWidth())
                NativeAccessibleButton(text = "关闭", testTag = "session_insights_close", restoreFocus = false,
                    onFocusRestored = {}, enabled = !writing, onClick = onClose, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    confirmation?.let { command ->
        val clear = command.commandType.endsWith(".clear")
        TitledAlertDialog(onDismissRequest = { confirmation = null }, title = if (clear) "清除目标" else "确认设置目标",
            text = { Text(when {
                clear -> "清除这条会话的目标？"
                uncertain -> "上次操作的执行结果未确认。请先核对会话，确定仍要设置目标并启动任务吗？"
                conflict -> "电脑上的目标已更改或清除。仍要使用当前草稿并开始执行吗？"
                else -> "这条会话已有目标。替换后将立即开始执行新目标。"
            }) },
            confirmButton = { TextButton(onClick = { execute(command) },
                colors = if (clear) destructiveTextButtonColors() else ButtonDefaults.textButtonColors()) { Text(if (clear) "清除" else "设置并开始") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } })
    }
}
