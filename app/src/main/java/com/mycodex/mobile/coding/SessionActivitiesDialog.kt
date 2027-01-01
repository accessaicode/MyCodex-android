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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mycodex.mobile.NativeAccessibleActionRow
import com.mycodex.mobile.requestComposeAccessibilityFocus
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
    // The computer no longer knows the cursor: the next read starts at the beginning again.
    var startsOver by remember(id) { mutableStateOf(false) }
    // The first row that "load more" brought, where TalkBack goes on reading.
    var focusBlock by remember(id) { mutableStateOf<Int?>(null) }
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
                        val old = detail.takeUnless { startsOver }
                        // "Load more" can be tapped while this read is on its way.
                        val more = loadMore
                        val result = repository.activityResponse(sessionId, id, old?.cursor, statusOnly = old?.more == true && !more)
                        currentCoroutineContext().ensureActive()
                        val next = CommandActivity(result.getJSONObject("activity"), id, old, more)
                        if (more) {
                            val before = old?.readingBlocks().orEmpty()
                            val blocks = next.readingBlocks()
                            focusBlock = (blocks.indices.firstOrNull { it >= before.size || blocks[it] != before[it] }
                                ?: blocks.lastIndex).takeIf { it >= 0 }
                        }
                        detail = next
                        if (more || !next.more) loadMore = false
                        startsOver = false
                    }
                    error = null
                    if (loadMore) continue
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
                    if (code == null || code == "invalid_response" || code == "invalid_cursor") startsOver = true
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
                    // A read that is on its way already is the refresh.
                    TextButton(onClick = { if (!reading) { error = null; retry++ } }, enabled = connected) { Text("刷新") }
                }
                val status = when {
                    !connected -> "目标尚未连接，重新连接后自动刷新。"
                    error != null -> error
                    id == null && list == null -> "正在读取活动…"
                    id != null && detail == null -> "正在读取命令…"
                    else -> null
                }
                if (status != null) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (id == null) {
                    LazyColumn(state = listState) {
                        val page = list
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
                    val view = LocalView.current
                    LaunchedEffect(focusBlock) {
                        val block = focusBlock ?: return@LaunchedEffect
                        withFrameNanos { }
                        view.requestComposeAccessibilityFocus("activity_output_$block")
                        focusBlock = null
                    }
                    // The keys keep a button that has the focus the same one when rows are added above it.
                    LazyColumn {
                        if (data != null) {
                            item("progress") { Text(data.row.progress) }
                            if (data.directory.isNotEmpty()) item("directory") { Text("工作目录：" + data.directory) }
                            if (data.command.isNotEmpty()) {
                                item("command") { Text(data.command) }
                                item("copyCommand") { TextButton(onClick = { copy(data.command) }) { Text("复制命令") } }
                            }
                            item("output") { Text("执行结果", Modifier.semantics { heading() }) }
                            if (data.chunks.isEmpty()) item("empty") {
                                Text(when {
                                    data.truncated -> "输出过长，未能显示完整的一行。"
                                    data.row.running -> "等待输出"
                                    data.available -> "命令没有输出"
                                    else -> "电脑未提供这条命令的输出"
                                })
                            } else {
                                item("copyOutput") { TextButton(onClick = { copy(data.chunks.joinToString("")) }) {
                                    Text(if (data.more || data.row.running || data.truncated) "复制已加载的结果" else "复制结果")
                                } }
                                items(blocks.size, key = { "output.$it" }) { Text(blocks[it], Modifier.testTag("activity_output_$it")) }
                            }
                            if (data.more) item("more") {
                                TextButton(enabled = connected && !loadMore, onClick = { loadMore = true; if (!reading) retry++ }) {
                                    Text(if (loadMore) "正在加载" else "加载更多输出")
                                }
                            }
                            if (data.truncated && !data.more && data.chunks.isNotEmpty()) item("truncated") { Text("输出过长，仅显示开头部分。") }
                        }
                    }
                }
            }
        }
    }
}
