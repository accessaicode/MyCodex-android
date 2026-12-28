package com.mycodex.mobile.cloud

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mycodex.mobile.AppCard
import com.mycodex.mobile.TitledAlertDialog
import com.mycodex.mobile.destructiveTextButtonColors
import com.mycodex.mobile.secondaryButtonColors
import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.devices.DeviceSelectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun CloudDirectoryPage(
    directory: CloudDirectory, initialComputer: String, onInitialComputerConsumed: () -> Unit,
    selection: DeviceSelectionState, currentTargetName: String?,
    onConnect: suspend (DeviceBinding) -> String?,
    contentPadding: PaddingValues,
    // Only a switch the user started blocks the page; a background reconnect yields to a new choice.
    userSwitching: Boolean = selection.switching,
) {
    val scope = rememberCoroutineScope()
    var peers by remember { mutableStateOf(emptyList<CloudPeer>()) }
    var targets by remember { mutableStateOf(emptyList<CloudTarget>()) }
    var selected by rememberSaveable { mutableStateOf(initialComputer) }
    var awaiting by rememberSaveable { mutableStateOf(initialComputer) }
    LaunchedEffect(Unit) { onInitialComputerConsumed() }
    var removal by remember { mutableStateOf<PendingRemoval?>(null) }
    var status by remember { mutableStateOf("") }
    var refreshError by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var directoryRevision by remember { mutableLongStateOf(0L) }
    val latestUserSwitching by rememberUpdatedState(userSwitching)
    val latestConnect by rememberUpdatedState(onConnect)
    val enabled = !busy && !userSwitching

    suspend fun execute(action: suspend () -> Unit) {
        if (busy || latestUserSwitching) return
        busy = true
        directoryRevision++
        status = ""
        try { action() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: CloudError) { if (error.code != "membership_required") status = error.userMessage() }
        catch (_: Exception) { status = "无法访问 MyCodex 云服务，请检查网络后重试。" }
        finally { busy = false; progress = "" }
    }
    fun submit(action: suspend () -> Unit) { scope.launch { execute(action) } }

    suspend fun open(target: CloudTarget) {
        awaiting = ""
        selected = target.computerId
        progress = "正在核对 ${target.label} 的访问权限…"
        val binding = directory.select(target) ?: throw CloudError(403, "forbidden")
        status = latestConnect(binding).takeUnless { it == directory.sessions.membershipNotice.value }.orEmpty()
    }

    suspend fun refresh() {
        val revision = directoryRevision
        val nextPeers = directory.peers()
        val nextTargets = directory.targets()
        if (revision == directoryRevision) {
            peers = nextPeers
            targets = nextTargets
            refreshError = ""
            loaded = true
        }
    }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(directory, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!busy && !latestUserSwitching) {
                    val revision = directoryRevision
                    try { refresh() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        if (revision == directoryRevision)
                            refreshError = (error as? CloudError)?.userMessage() ?: "无法刷新电脑列表，请检查网络。"
                    }
                }
                delay(4000)
            }
        }
    }

    LaunchedEffect(awaiting, peers, targets, enabled) {
        if (enabled && awaiting.isNotEmpty() && peers.any { it.id == awaiting && it.state == "approved" }) {
            val computer = awaiting
            awaiting = ""
            selected = computer
            val target = targets.approvedFor(computer).preferred(directory.lastTarget(computer))
            if (target != null && peers.any { it.id == computer && it.online }) submit { open(target) }
        }
    }

    // The server revokes whatever state carries the request id, so the dialog only ever acts on the state it showed.
    LaunchedEffect(removal, peers) {
        val pending = removal ?: return@LaunchedEffect
        if (peers.currentRemoval(pending) == null) {
            removal = null
            status = pending.changedText()
        }
    }
    removal?.let { pending -> peers.currentRemoval(pending)?.let { peer ->
        TitledAlertDialog(onDismissRequest = { removal = null },
            title = "${peer.revokeAction}？",
            text = { Text(if (peer.limitedAccess) "这台手机将失去 ${peer.label} 先前授权的所有目标。"
                else if (peer.state == "approved") "这台手机将失去 ${peer.label} 的所有目标。"
                else "确认处理与 ${peer.label} 的连接邀请？") },
            confirmButton = { TextButton(onClick = {
                removal = null
                submit {
                    awaiting = ""
                    val latest = directory.peers()
                    val current = latest.currentRemoval(pending)
                    if (current == null) {
                        peers = latest
                        status = pending.changedText()
                    } else {
                        directory.pair(current, "revoke")
                    }
                    refresh()
                }
            }, colors = destructiveTextButtonColors()) { Text(peer.revokeAction) } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("返回") } })
    } }

    Column(Modifier.fillMaxSize().padding(contentPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val current = targets.find { it.id == selection.currentHostId }?.label ?: currentTargetName
        Text(current?.let { "当前目标：$it" + if (selection.switching) "" else if (selection.connected) "，已连接。" else "，未连接。" }
            ?: "当前尚未选择目标。")
        if (selection.switching || progress.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        val message = if (selection.switching) selection.statusText.orEmpty() else progress.ifEmpty { status.ifEmpty { selection.statusText.orEmpty() } }
        if (message.isNotEmpty()) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (refreshError.isNotEmpty() && !selection.switching && progress.isEmpty()) {
            Text(refreshError, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (peers.isEmpty()) {
                if (loaded) Text("请在电脑上打开 MyCodex，并登录同一账号。")
                else if (refreshError.isEmpty()) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("正在读取电脑列表…")
                }
            }
            for (peer in peers) key(peer.id) {
                AppCard {
                    val owned = targets.approvedFor(peer.id)
                    val label = peer.label + if (peer.online) " · 在线" else " · 离线"
                    Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    if (peer.state == "revoked") Text("已解除配对。")
                    if (peer.limitedAccess) Text("这台手机可以使用以前单独授权的目标。整机配对需要双方同意。")
                    if (peer.state == "incoming") Text("同意后，这台手机可访问该电脑共享的所有目标。")
                    if (peer.state == "approved" || owned.isNotEmpty()) {
                        val action = if (peer.state == "approved") "打开电脑" else "打开已授权目标"
                        Button(onClick = {
                            submit {
                                selected = peer.id
                                awaiting = ""
                                val preferred = owned.preferred(directory.lastTarget(peer.id))
                                if (!peer.online) status = "电脑已离线，请在 ${peer.label} 上打开 MyCodex。$PhoneWakeHint"
                                else if (preferred != null) open(preferred)
                            }
                        }, enabled = enabled) { Text(action) }
                        if (owned.size > 1) TextButton(onClick = { awaiting = ""; selected = peer.id }, enabled = enabled) {
                            Text("切换目标")
                        }
                        if (peer.id == selected) {
                            if (owned.isEmpty()) Text("电脑暂未共享目标。请在电脑上编辑目标，勾选“允许远程控制”。")
                            val last = directory.lastTarget(peer.id)
                            for (target in owned.sortedByDescending { it.id == last }) key(target.id) {
                                FilledTonalButton(onClick = { submit { open(target) } }, enabled = enabled && peer.online,
                                    colors = secondaryButtonColors()) {
                                    Text(target.displayName + if (target.id == last && owned.size > 1) "（上次使用）" else "")
                                }
                            }
                        }
                    }
                    when (peer.state) {
                        "approved" -> Unit
                        "outgoing" -> Text("已请求整机配对，等待电脑确认。")
                        else -> {
                            val accepting = peer.state == "incoming"
                            val action = when { accepting -> "接受整机配对邀请"; peer.state == "revoked" -> "重新请求配对"; else -> "请求整机配对" }
                            Button(onClick = { submit {
                                selected = peer.id
                                awaiting = ""
                                progress = if (accepting) "正在接受配对邀请…" else "正在请求配对…"
                                directory.pair(peer, if (accepting) "accept" else "invite")
                                awaiting = peer.id
                                refresh()
                            } }, enabled = enabled) { Text(action) }
                        }
                    }
                    if (peer.canRevoke) {
                        TextButton(onClick = { removal = PendingRemoval(peer) }, enabled = enabled,
                            colors = destructiveTextButtonColors()) { Text(peer.revokeAction) }
                    }
                }
            }
        }
    }
}

/** The pairing state a revoke confirmation was opened for. */
internal data class PendingRemoval(val id: String, val request: String, val state: String, val label: String) {
    constructor(peer: CloudPeer) : this(peer.id, peer.request, peer.state, peer.label)

    fun changedText() = "$label 的配对状态已变化，请确认后重新操作。"
}

/** The peer the confirmation still applies to, or null after the computer accepted, re-invited or removed it. */
internal fun List<CloudPeer>.currentRemoval(pending: PendingRemoval): CloudPeer? =
    find { it.id == pending.id && it.request == pending.request && it.state == pending.state && it.canRevoke }
