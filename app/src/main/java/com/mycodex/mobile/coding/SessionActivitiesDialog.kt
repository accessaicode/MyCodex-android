package com.mycodex.mobile.coding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mycodex.mobile.NativeAccessibleActionRow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

@Composable
internal fun SessionActivitiesDialog(
    repository: CodingRemoteRepository,
    sessionId: String,
    connected: Boolean,
    close: () -> Unit,
) {
    var list by remember { mutableStateOf<SessionActivities?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    val id = selected
    var detail by remember(id) { mutableStateOf<CommandActivity?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var retry by remember(id) { mutableStateOf(0) }
    var loadMore by remember(id) { mutableStateOf(false) }
    var reading by remember(id, connected, repository) { mutableStateOf(false) }
    var restoreId by remember { mutableStateOf<String?>(null) }
    val title = if (id == null) "活动列表" else "命令详情"
    val listState = rememberLazyListState()
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    fun back() {
        if (id == null) close() else {
            restoreId = id
            selected = null
        }
    }
    fun copy(value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("MyCodex", value))
    }

    LaunchedEffect(owner, repository, connected, id, retry) {
        if (!connected) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                reading = true
                try {
                    if (id == null) {
                        val result = repository.activityResponse(sessionId)
                        currentCoroutineContext().ensureActive()
                        list = SessionActivities(result)
                    } else {
                        val old = detail
                        val result = repository.activityResponse(sessionId, id, old?.cursor, statusOnly = old?.more == true && !loadMore)
                        currentCoroutineContext().ensureActive()
                        detail = CommandActivity(result.getJSONObject("activity"), id, old, loadMore)
                        loadMore = false
                    }
                    error = null
                    if (detail?.row?.running == false) break
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    currentCoroutineContext().ensureActive()
                    val code = (failure as? ActivityError)?.code
                    error = when (code) {
                        "activity_not_found" -> "这条活动已不可用，请返回活动列表刷新。"
                        "activity_busy" -> "正在读取活动，稍后自动重试。"
                        else -> insightsError(code)
                    }
                    if (!isTransientActivityError(code)) {
                        loadMore = false
                        break
                    }
                } finally {
                    reading = false
                }
                delay(if (error == null) 2000L else 5000L)
            }
        }
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, windowTitle = title)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.semantics { paneTitle = title }.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    TextButton(onClick = ::back) { Text("返回") }
                    Text(title,
                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { retry++ }, enabled = connected && !reading) { Text("刷新") }
                }
                if (!connected) Text("目标尚未连接，重新连接后自动刷新。")
                else error?.let { Text(it) }
                if (id == null) {
                    LazyColumn(state = listState) {
                        val page = list
                        if (page == null && error == null && connected) item { Text("正在读取活动…") }
                        if (page != null) {
                            if (page.historyUnavailable) item { Text("暂时无法读取历史活动。") }
                            if (page.limited) item { Text("仅显示最近 40 条活动。") }
                            if (page.rows.isEmpty() && !page.historyUnavailable) item { Text("暂无活动") }
                            items(page.rows, key = { it.id }) { row ->
                                NativeAccessibleActionRow(
                                    title = row.caption, body = row.progress, testTag = "activity_" + row.id,
                                    restoreFocus = restoreId == row.id, onFocusRestored = { restoreId = null },
                                    enabled = connected || row.kind != "command",
                                    onClick = if (row.kind == "command") ({ selected = row.id }) else null,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                } else {
                    val data = detail
                    val blocks = remember(data?.chunks) { data?.readingBlocks().orEmpty() }
                    LazyColumn {
                        if (data == null && error == null && connected) item { Text("正在读取命令…") }
                        if (data != null) {
                            item { Text(data.row.progress) }
                            if (data.directory.isNotEmpty()) item { Text("工作目录：" + data.directory) }
                            if (data.command.isNotEmpty()) {
                                item { Text(data.command) }
                                item { TextButton(onClick = { copy(data.command) }) { Text("复制命令") } }
                            }
                            item { Text("执行结果", Modifier.semantics { heading() }) }
                            if (data.chunks.isEmpty()) item {
                                Text(when {
                                    data.truncated -> "输出过长，未能显示完整的一行。"
                                    data.row.running -> "等待输出"
                                    data.available -> "命令没有输出"
                                    else -> "电脑未提供这条命令的输出"
                                })
                            } else {
                                item { TextButton(onClick = { copy(data.chunks.joinToString("")) }) {
                                    Text(if (data.more || data.row.running || data.truncated) "复制已加载的结果" else "复制结果")
                                } }
                                items(blocks.size) { Text(blocks[it]) }
                            }
                            if (data.more) item {
                                TextButton(enabled = connected && !reading && !loadMore, onClick = { loadMore = true; retry++ }) {
                                    Text(if (loadMore) "正在加载" else "加载更多输出")
                                }
                            }
                            if (data.truncated && !data.more && data.chunks.isNotEmpty()) item { Text("输出过长，仅显示开头部分。") }
                        }
                    }
                }
            }
        }
    }
}
