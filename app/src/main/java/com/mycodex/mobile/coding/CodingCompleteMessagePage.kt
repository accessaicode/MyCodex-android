package com.mycodex.mobile.coding

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter

/**
 * Reads a message whose listed content was truncated, chunk by chunk, and saves it whole.
 *
 * [message] should follow the conversation list: when the host reports message_content_changed, [onContentChanged]
 * refreshes the list, and the new content version that arrives restarts reading.
 */
@Composable
internal fun CodingCompleteMessagePage(
    sessionId: String,
    message: CodingMessage,
    repository: CodingConversationRepository,
    contentPadding: PaddingValues,
    canOperate: Boolean,
    onContentChanged: () -> Unit = {},
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val version = message.id to message.contentVersion
    var chunks by remember(version) { mutableStateOf(emptyList<String>()) }
    var nextCursor by remember(version) { mutableStateOf<String?>(null) }
    var complete by remember(version) { mutableStateOf(false) }
    var loading by remember(version) { mutableStateOf(false) }
    var statusText by remember(version) { mutableStateOf<String?>(null) }
    var saveUri by remember { mutableStateOf<Uri?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            saveUri = uri
            statusText = "正在保存完整消息…"
        }
    }

    BackHandler(onBack = onBack)
    suspend fun readNext() {
        if (loading || complete || !canOperate) return
        loading = true
        try {
            val result = repository.readMessageContent(sessionId, message.id, message.contentVersion, nextCursor)
            if (result.state == CodingLoadState.Loaded) {
                chunks = chunks + result.text
                nextCursor = result.nextCursor
                complete = result.complete
                statusText = null
            } else {
                val code = result.errorCode ?: if (result.state == CodingLoadState.Unavailable) "unavailable" else "content_not_loaded"
                if (code == "message_content_changed") {
                    // The message changed after it was listed; the list refresh brings its new version.
                    statusText = "消息内容已更新，正在获取最新内容。"
                    onContentChanged()
                } else {
                    statusText = "加载失败：${remoteErrorText(code)}"
                }
            }
        } finally {
            loading = false
        }
    }
    LaunchedEffect(sessionId, version, canOperate) {
        if (chunks.isEmpty()) readNext()
    }
    saveUri?.let { uri ->
        LaunchedStreamSave(uri, sessionId, message, repository) { failure ->
            statusText = if (failure == null) "已保存完整消息。" else "保存失败：${saveErrorText(failure)}"
            saveUri = null
        }
    }
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
            items(chunks.size) { index -> Text(chunks[index]) }
        }
        if (!canOperate) Text("目标尚未连接", Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
        statusText?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (!complete) TextButton(onClick = { scope.launch { readNext() } }, enabled = canOperate && !loading) {
            Text(if (loading) "正在加载" else if (chunks.isEmpty()) "重新加载正文" else "加载下一部分")
        }
        TextButton(onClick = { saveLauncher.launch("MyCodex-message.txt") }, enabled = canOperate && !loading && saveUri == null) {
            Text(if (saveUri == null) "保存完整消息" else "正在保存")
        }
    }
}

@Composable
private fun LaunchedStreamSave(
    uri: Uri,
    sessionId: String,
    message: CodingMessage,
    repository: CodingConversationRepository,
    onFinished: (String?) -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(uri) {
        val failure = saveCompleteMessage(context, uri) { cursor ->
            repository.readMessageContent(sessionId, message.id, message.contentVersion, cursor)
        }
        onFinished(failure)
    }
}

/**
 * Streams every chunk into [uri] off the main thread. The message is not copied anywhere else on the phone, so a
 * failed or cancelled save deletes the document it created rather than leave part of the message behind.
 * Returns null on success or an error code.
 */
private suspend fun saveCompleteMessage(
    context: Context,
    uri: Uri,
    readChunk: suspend (cursor: String?) -> CodingMessageContentResult,
): String? = withContext(Dispatchers.IO) {
    try {
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: return@withContext discard(context, uri, "save_not_available")
        val failure: String? = stream.use {
            OutputStreamWriter(stream, Charsets.UTF_8).use writer@{ writer ->
                var cursor: String? = null
                var complete = false
                while (!complete) {
                    val page = readChunk(cursor)
                    if (page.state != CodingLoadState.Loaded) return@writer page.errorCode ?: "content_not_loaded"
                    writer.write(page.text)
                    cursor = page.nextCursor
                    complete = page.complete
                }
                null
            }
        }
        if (failure != null) discard(context, uri, failure) else null
    } catch (cancelled: CancellationException) {
        discard(context, uri, null)
        throw cancelled
    } catch (_: Exception) {
        discard(context, uri, "save_failed")
    }
}

private fun discard(context: Context, uri: Uri, failure: String?): String? {
    try {
        DocumentsContract.deleteDocument(context.contentResolver, uri)
    } catch (_: Exception) {
        // The provider may not allow deleting; the failure text still says the save did not finish.
    }
    return failure
}

private fun saveErrorText(code: String): String = when (code) {
    "save_not_available" -> "无法写入所选位置。"
    "save_failed" -> "写入文件时出错，请换个位置重试。"
    else -> remoteErrorText(code)
}
