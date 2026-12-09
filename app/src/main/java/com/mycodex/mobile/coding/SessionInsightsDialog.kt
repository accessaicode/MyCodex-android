package com.mycodex.mobile.coding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mycodex.mobile.NativeAccessibleButton
import com.mycodex.mobile.relay.RemoteCommandPayload
import kotlinx.coroutines.launch

@Composable
internal fun SessionInsightsDialog(
    session: CodingSession,
    goals: Boolean,
    repository: SessionInsightsRepository,
    onClose: () -> Unit,
    onStarted: () -> Unit,
) {
    var data by remember { mutableStateOf<SessionInsights?>(null) }
    var busy by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("正在读取。") }
    var objective by rememberSaveable { mutableStateOf("") }
    var budget by rememberSaveable { mutableStateOf("") }
    var confirmation by remember { mutableStateOf<RemoteCommandPayload?>(null) }
    var unresolved by remember { mutableStateOf<RemoteCommandPayload?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load() {
        busy = true
        status = "正在读取。"
        val result = repository.load(session.id, goals)
        busy = false
        if (result.data != null) {
            if (data == null) {
                objective = result.data.goal?.objective.orEmpty()
                budget = formatGoalBudget(result.data.goal?.tokenBudget)
            }
            data = result.data
            status = if (unresolved == null) "已刷新。" else "已读取当前目标；请核实上次操作以确认是否已启动。"
        } else status = insightsError(result.error)
    }

    fun execute(command: RemoteCommandPayload) {
        confirmation = null
        busy = true
        status = if (command.commandType.endsWith(".clear")) "正在清除目标。" else "正在设置目标并开始执行。"
        scope.launch {
            val result = repository.execute(command)
            busy = false
            if (result.error != null) {
                unresolved = if (result.error in setOf("request_timeout", "unavailable")) command else null
                status = insightsError(result.error)
            } else {
                unresolved = null
                data = result.data
                when {
                    result.started -> onStarted()
                    result.goalSaved -> status = "目标已设置，但未确认启动。请进入会话检查执行状态。"
                    result.cleared -> {
                        objective = ""
                        budget = ""
                        status = "目标已清除。"
                    }
                    else -> status = "操作结果尚未确认，请刷新查看。"
                }
            }
        }
    }

    LaunchedEffect(session.id, repository) { load() }
    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.padding(16.dp).fillMaxWidth().fillMaxHeight(0.9f)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (goals) "目标" else "统计", style = MaterialTheme.typography.titleLarge)
                Text(session.title, style = MaterialTheme.typography.titleMedium)
                Text(status, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    data?.let { current ->
                        (if (goals) goalDetailLines(current.goal) else current.lines).forEach { Text(it) }
                        if (goals && !current.goalSupported) Text("电脑当前运行时不支持目标模式。")
                        if (goals && current.goalSupported) {
                            if (!current.canManageGoal) Text("会话正在执行或压缩，请停止后再修改目标。")
                            OutlinedTextField(value = objective, onValueChange = { if (it.length <= 4000) objective = it },
                                label = { Text("目标内容") }, minLines = 3, enabled = !busy && unresolved == null,
                                modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = budget, onValueChange = { if (it.length <= 32) budget = it },
                                label = { Text("Token 预算（万，可选）") }, singleLine = true, enabled = !busy && unresolved == null,
                                modifier = Modifier.fillMaxWidth())
                            Text("留空表示不指定预算。例如 5 表示 5 万 Token，0.5 表示 5000 Token。")
                            NativeAccessibleButton(text = "设置并开始", enabled = !busy && current.canManageGoal && unresolved == null,
                                testTag = "session_goal_set", restoreFocus = false, onFocusRestored = {},
                                onClick = {
                                    try {
                                        require(objective.trim().length in 6..4000) { "目标需为 6 至 4000 个字符" }
                                        val command = repository.mutation(session.id, current.goalVersion, false, objective.trim(), parseGoalBudget(budget))
                                        if (current.goal != null) confirmation = command else execute(command)
                                    } catch (error: IllegalArgumentException) { status = error.message.orEmpty() }
                                }, modifier = Modifier.fillMaxWidth())
                            if (current.goal != null) NativeAccessibleButton(text = "清除目标",
                                testTag = "session_goal_clear", restoreFocus = false, onFocusRestored = {},
                                enabled = !busy && current.canManageGoal && unresolved == null,
                                onClick = { confirmation = repository.mutation(session.id, current.goalVersion, true) },
                                modifier = Modifier.fillMaxWidth())
                        }
                    }
                    unresolved?.let { command ->
                        NativeAccessibleButton(text = "核实上次操作", testTag = "session_goal_retry", restoreFocus = false, onFocusRestored = {}, enabled = !busy, onClick = { execute(command) }, modifier = Modifier.fillMaxWidth())
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NativeAccessibleButton(text = "刷新", testTag = "session_insights_refresh", restoreFocus = false, onFocusRestored = {}, enabled = !busy, onClick = { scope.launch { load() } })
                    NativeAccessibleButton(text = "关闭", testTag = "session_insights_close", restoreFocus = false, onFocusRestored = {}, enabled = !busy, onClick = onClose)
                }
            }
        }
    }
    confirmation?.let { command ->
        val clear = command.commandType.endsWith(".clear")
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(if (clear) "清除目标" else "替换目标") },
            text = { Text(if (clear) "清除这条会话的目标？" else "这条会话已有目标。替换后将立即开始执行新目标。") },
            confirmButton = { TextButton(onClick = { execute(command) }) { Text(if (clear) "清除" else "替换并开始") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } })
    }
}
