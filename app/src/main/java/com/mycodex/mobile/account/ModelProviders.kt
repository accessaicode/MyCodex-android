package com.mycodex.mobile.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mycodex.mobile.NativeAccessibleActionRow
import com.mycodex.mobile.TitledAlertDialog
import com.mycodex.mobile.coding.remoteErrorText
import com.mycodex.mobile.relay.PendingRemoteWrites
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject

data class ModelProvider(
    val id: String,
    val version: String,
    val name: String,
    val kind: String?,
    val model: String?,
    val accountLabel: String?,
    val current: Boolean,
    val changed: Boolean,
    val unavailableReason: String?,
) {
    /** The current provider can be enabled again only to apply changes saved on the computer. */
    val canSwitch: Boolean get() = unavailableReason == null && (!current || changed)
}

data class ModelProvidersSnapshot(
    val reconnectRequired: Boolean,
    val providers: List<ModelProvider>,
) {
    val current: ModelProvider? get() = providers.firstOrNull { it.current }
}

data class ModelProvidersLoadResult(val snapshot: ModelProvidersSnapshot? = null, val errorCode: String? = null)

sealed interface ProviderSwitchReply {
    data class Applied(val reconnected: Boolean) : ProviderSwitchReply
    /** The computer refused, or the command was never sent: nothing changed. */
    data class Refused(val code: String) : ProviderSwitchReply
    /** The reply was lost; only the provider list can tell what happened. */
    data object Unknown : ProviderSwitchReply
}

class ModelProvidersRepository(private val gateway: RemoteCommandGateway?) {
    /** Null when the computer could not be asked. */
    suspend fun supported(): Boolean? {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(commandType = "host.capabilities.get", timeoutMillis = 30_000L, keepConnectionOnTimeout = true),
        ) ?: return null
        if (event.errorCode == "unsupported_command") return false
        val values = event.payload.optJSONArray("capabilities") ?: return null
        return (0 until values.length()).any { values.opt(it) == "authentication.providers.v1" }
    }

    suspend fun load(): ModelProvidersLoadResult {
        var result = loadOnce()
        // The computer answers one list request at a time and may still be busy with one this phone stopped waiting for.
        repeat(45) {
            if (result.errorCode != "account_busy") return result
            delay(1_000L)
            result = loadOnce()
        }
        return result
    }

    private suspend fun loadOnce(): ModelProvidersLoadResult {
        val event = gateway?.sendCommand(
            RemoteCommandPayload(commandType = "host.providers.list", timeoutMillis = 60_000L, keepConnectionOnTimeout = true),
        ) ?: return ModelProvidersLoadResult(errorCode = "connection_unavailable")
        event.errorCode?.let { return ModelProvidersLoadResult(errorCode = it) }
        if (event.eventType != "host.providers.list.result") return ModelProvidersLoadResult(errorCode = "providers_not_loaded")
        return try {
            ModelProvidersLoadResult(event.payload.toModelProviders())
        } catch (_: JSONException) {
            ModelProvidersLoadResult(errorCode = "providers_not_loaded")
        }
    }

    suspend fun switchTo(provider: ModelProvider): ProviderSwitchReply {
        val event = (gateway ?: return ProviderSwitchReply.Refused("connection_unavailable")).sendCommand(
            RemoteCommandPayload(
                // Every tap is a new operation: replaying the answer to an earlier tap could claim a switch that was undone since.
                operationId = PendingRemoteWrites.newOperationId(System.currentTimeMillis()),
                commandType = "host.provider.apply",
                payload = JSONObject().put("providerId", provider.id).put("expectedVersion", provider.version),
                timeoutMillis = 120_000L,
                keepConnectionOnTimeout = true,
            ),
        ) ?: return ProviderSwitchReply.Unknown
        return when {
            event.errorCode in setOf("request_timeout", "operation_outcome_unknown") -> ProviderSwitchReply.Unknown
            event.errorCode != null -> ProviderSwitchReply.Refused(event.errorCode)
            event.eventType != "host.provider.apply.result" -> ProviderSwitchReply.Unknown
            else -> ProviderSwitchReply.Applied(event.payload.optBoolean("reconnected", false))
        }
    }
}

private fun JSONObject.toModelProviders(): ModelProvidersSnapshot {
    val rows = getJSONArray("providers")
    return ModelProvidersSnapshot(
        reconnectRequired = getBoolean("reconnectRequired"),
        providers = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            fun text(key: String): String? = if (row.isNull(key)) null else row.getString(key).takeIf(String::isNotBlank)
            ModelProvider(
                id = row.getString("id"),
                version = row.getString("version"),
                name = text("name") ?: "未命名提供商",
                kind = text("kind"),
                model = text("model"),
                accountLabel = text("accountLabel"),
                current = row.getBoolean("current"),
                changed = row.getBoolean("changed"),
                unavailableReason = text("unavailableReason"),
            )
        },
    )
}

/**
 * Outlives the page: the computer finishes a switch whether or not the page is still there, so leaving it or rotating
 * the phone must not lose the switch or show the provider from before it.
 */
internal class ModelProvidersController(
    private val scope: CoroutineScope,
    val repository: ModelProvidersRepository,
) {
    var loading by mutableStateOf(false)
        private set
    var snapshot by mutableStateOf<ModelProvidersSnapshot?>(null)
        private set
    var errorCode by mutableStateOf<String?>(null)
        private set
    var switchingTo by mutableStateOf<ModelProvider?>(null)
        private set
    var switchStatus by mutableStateOf<String?>(null)
    private var refreshAgain = false

    /** One request at a time, as on the computer; a refresh asked for meanwhile reads the list once more afterwards. */
    fun refresh() {
        // The switch reads the list itself once the computer has answered.
        if (switchingTo != null) return
        refreshAgain = true
        if (loading) return
        loading = true
        scope.launch {
            try {
                while (refreshAgain) {
                    refreshAgain = false
                    show(repository.load())
                }
                // The outcome of an earlier switch must not hide what the computer reports now.
                switchStatus = null
            } finally {
                loading = false
            }
        }
    }

    fun switchTo(provider: ModelProvider) {
        if (loading || switchingTo != null) return
        switchingTo = provider
        switchStatus = null
        scope.launch {
            try {
                val reply = repository.switchTo(provider)
                val after = repository.load()
                show(after)
                switchStatus = switchStatusText(provider, reply, after.snapshot)
            } finally {
                switchingTo = null
            }
        }
    }

    private fun show(result: ModelProvidersLoadResult) {
        // A failed refresh keeps the last list readable, but it is marked as outdated and cannot be switched from.
        result.snapshot?.let { snapshot = it }
        errorCode = result.errorCode
    }
}

internal class ModelProvidersViewModel : ViewModel() {
    private var gateway: RemoteCommandGateway? = null
    private var controller: ModelProvidersController? = null

    /** A replaced connection cancels what the old one was waiting for, so its state starts over. */
    fun controller(gateway: RemoteCommandGateway?): ModelProvidersController =
        controller?.takeIf { this.gateway === gateway }
            ?: ModelProvidersController(viewModelScope, ModelProvidersRepository(gateway)).also {
                this.gateway = gateway
                controller = it
            }
}

@Composable
internal fun ModelProvidersPage(
    controller: ModelProvidersController,
    connected: Boolean,
    contentPadding: PaddingValues,
    foregroundRefreshToken: Int = 0,
) {
    val listState = rememberLazyListState()
    var confirming by remember(controller) { mutableStateOf<ModelProvider?>(null) }
    var focusReturnId by remember(controller) { mutableStateOf<String?>(null) }
    val loading = controller.loading
    val snapshot = controller.snapshot
    val errorCode = controller.errorCode
    val switchingTo = controller.switchingTo

    LaunchedEffect(controller, foregroundRefreshToken) { controller.refresh() }
    // The computer may change while the phone is away, so a question asked before that is not valid any more.
    LaunchedEffect(connected) { if (!connected) confirming = null }

    val busy = loading || switchingTo != null
    val outdated = errorCode != null
    val canSwitch = connected && !busy && !outdated && snapshot?.reconnectRequired == false
    BoxWithConstraints(Modifier.fillMaxSize().padding(contentPadding).testTag("model_providers_page")) {
        // Half of the page at most: a long name with a large font or in a short window must leave room for the list.
        val statusHeight = maxHeight / 2
        Column(Modifier.fillMaxSize()) {
            // Outside the list, so the result is announced and visible however far the list is scrolled.
            Text(
                text = switchingTo?.let { "正在切换到「${it.name}」，电脑会重新连接 Codex，可能需要一两分钟。" }
                    ?: if (!connected) "正在重新连接电脑，连接后会刷新列表。"
                    else if (loading) "正在刷新..." else controller.switchStatus ?: providersStatusText(snapshot, errorCode),
                modifier = Modifier
                    .heightIn(max = statusHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("model_providers_status"),
                color = if (!busy && !canSwitch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("model_providers_list"),
                state = listState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(snapshot?.providers.orEmpty(), key = { it.id }) { provider ->
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                        NativeAccessibleActionRow(
                            title = provider.name,
                            body = provider.detailText(outdated),
                            testTag = "model_provider_${provider.id}",
                            restoreFocus = focusReturnId == provider.id,
                            onFocusRestored = { focusReturnId = null },
                            onClick = if (canSwitch && provider.canSwitch) ({ confirming = provider }) else null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item {
                    Button(
                        onClick = controller::refresh,
                        enabled = !busy,
                        modifier = Modifier.testTag("model_providers_refresh"),
                    ) {
                        Text("刷新")
                    }
                }
            }
        }
    }

    confirming?.let { provider ->
        fun close() {
            confirming = null
            // A row that a refresh moved out of view must not take the focus later, when it is scrolled back in.
            focusReturnId = provider.id.takeIf { id -> listState.layoutInfo.visibleItemsInfo.any { it.key == id } }
        }
        TitledAlertDialog(
            title = "切换提供商",
            onDismissRequest = ::close,
            // The name belongs here rather than in the title: only this part scrolls, so a long one cannot push out the buttons.
            text = {
                Text(
                    "切换到「${provider.name}」。" + SwitchConfirmationText,
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        close()
                        // The list may have been refreshed while this question was open.
                        when {
                            // The status line already says that the list is outdated or the computer must reconnect.
                            !canSwitch -> controller.switchStatus = null
                            provider in snapshot?.providers.orEmpty() -> controller.switchTo(provider)
                            else -> controller.switchStatus = "没有切换：电脑上的配置已变化，请核对列表后重新选择。"
                        }
                    },
                    enabled = connected && !busy,
                    modifier = Modifier.testTag("model_provider_confirm"),
                ) { Text("切换") }
            },
            dismissButton = { TextButton(onClick = ::close) { Text("取消") } },
        )
    }
}

// Aggregation is always mentioned: it can be turned on at the computer while this question is open.
private const val SwitchConfirmationText =
    "这会修改当前目标的全局 Codex 配置，使用同一配置的其他 Codex 程序也会受影响。现有会话可能需要更换模型或新建会话。" +
        "如果电脑已开启聚合，它还会成为默认提供商。"

internal fun ModelProvider.detailText(outdated: Boolean = false): String = listOfNotNull(
    when {
        current && outdated -> "上次读取时为当前"
        unavailableReason != null -> (if (current) "当前，" else "") + unavailableText(unavailableReason)
        current && changed -> "当前，有已保存的更改尚未启用"
        current -> "当前"
        else -> null
    },
    when (kind) {
        "chatgpt" -> "ChatGPT 账号"
        "official_api" -> "OpenAI 官方 API"
        "responses", "chat_completions", "anthropic" -> "第三方 API"
        else -> null
    },
    model,
    accountLabel,
).joinToString("，")

private fun unavailableText(reason: String): String = when (reason) {
    "reauthentication_required" -> "需要在电脑上重新登录"
    "account_missing" -> "尚未关联账号，请在电脑上设置"
    "api_key_missing" -> "缺少 API Key，请在电脑上填写"
    else -> "手机无法启用，请在电脑上处理"
}

internal fun providersStatusText(snapshot: ModelProvidersSnapshot?, errorCode: String?): String = when {
    errorCode != null -> providerErrorText(errorCode)
    snapshot == null || snapshot.providers.isEmpty() -> "电脑上还没有保存提供商，请先在电脑的认证中心添加。"
    snapshot.reconnectRequired -> "电脑上的 Codex 尚未重新连接。请在电脑的认证中心选择“重试连接”，然后再切换。"
    else -> snapshot.current?.let { "当前提供商：${it.name}" } ?: "暂时无法确认电脑正在使用哪个提供商，它可能还没有保存到认证中心。"
}

internal fun switchStatusText(target: ModelProvider, reply: ProviderSwitchReply, after: ModelProvidersSnapshot?): String =
    switchOutcomeText(target, reply, after) +
        if (after == null) "列表没有刷新成功，下面的内容可能已过期，请点“刷新”。" else ""

private fun switchOutcomeText(target: ModelProvider, reply: ProviderSwitchReply, after: ModelProvidersSnapshot?): String {
    if (reply is ProviderSwitchReply.Refused) {
        // The computer itself could not tell whether the switch happened, so this must not say it did not.
        if (reply.code == "operation_unknown") return providerErrorText(reply.code)
        // The list is newer than the refusal, and nothing can be switched before the computer has reconnected.
        return "没有切换：" + when {
            after?.reconnectRequired == true -> providerErrorText("reconnect_required")
            after != null && reply.code == "reconnect_required" -> "电脑刚才还没有重新连接 Codex，现在已恢复，请重新选择。"
            else -> providerErrorText(reply.code)
        }
    }
    val confirmed = after?.current?.let { it.id == target.id && !it.changed }
    val name = after?.current?.takeIf { it.id == target.id }?.name ?: target.name
    // The list is newer than the reply: someone may have reconnected the computer in between.
    val disconnected = after?.reconnectRequired ?: (reply is ProviderSwitchReply.Applied && !reply.reconnected)
    return when {
        reply is ProviderSwitchReply.Applied && confirmed != false || confirmed == true ->
            if (disconnected) "已切换到「$name」，但电脑上的 Codex 没有重新连接。请在电脑的认证中心选择“重试连接”。"
            else "已切换到「$name」。"
        after?.current != null -> "没有确认切换成功，当前提供商仍是「${after.current?.name}」。电脑可能还在处理，请稍后刷新核对。"
        else -> "没有确认切换结果。"
    }
}

private fun providerErrorText(code: String): String = when (code) {
    "runtime_busy", "route_requests_active", "route_busy" -> "电脑正在运行任务、使用语音聊天或更改配置，请等这些结束后再试。没有停止任何任务。"
    "settings_window_open" -> "电脑上正打开着认证中心或选项窗口，请关闭后再试。"
    "reconnect_required" -> "电脑上的 Codex 尚未重新连接，请先在电脑的认证中心选择“重试连接”。"
    "operation_unknown" -> "电脑无法确认切换结果，请在电脑的认证中心核对并选择“重试连接”。"
    "version_conflict", "config_conflict", "provider_not_found" -> "电脑上的配置已变化，请刷新后重试。"
    "reauthentication_required", "reauth_required" -> "这个账号需要先在电脑上重新登录。"
    "account_missing", "account_not_found", "account_unavailable" -> "这个配置的账号不可用，请在电脑上检查。"
    "api_key_missing" -> "这个配置缺少 API Key，请在电脑上填写。"
    "account_busy" -> "电脑仍在处理上一个请求，请稍后再试。"
    "pairing_revoked" -> "这台手机的配对已在电脑上取消。"
    "provider_read_timeout", "backend_unavailable" -> "电脑的认证后台没有及时响应，请稍后重试。"
    "providers_not_loaded" -> "无法识别电脑返回的内容，请更新 MyCodex 后重试。"
    "connection_unavailable", "send_failed", "request_timeout", "duplicate_request", "unsupported_command", "operation_failed",
    "response_too_large" -> remoteErrorText(code)
    else -> "电脑的认证中心报告了问题（$code），请在电脑上查看。"
}
