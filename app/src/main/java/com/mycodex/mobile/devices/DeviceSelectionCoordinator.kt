package com.mycodex.mobile.devices

import com.mycodex.mobile.cloud.CloudError
import java.io.Closeable
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

data class DeviceSelectionState(
    val currentHostId: String? = null,
    val generation: Long = 1L,
    val connected: Boolean = false,
    val switching: Boolean = false,
    val targetHostId: String? = null,
    val statusText: String? = null,
)

internal suspend fun retryConnectionUntilDone(attempt: suspend () -> Boolean) {
    var delayMillis = 1000L
    while (!attempt()) {
        delay(delayMillis)
        delayMillis = (delayMillis * 2).coerceAtMost(30000L)
    }
}

/** Owns the single connection. All replacement and rollback use the same close-before-open path. */
internal class DeviceSelectionCoordinator<C : Closeable>(
    initialDevice: ManagedDevice?,
    private val create: (ManagedDevice) -> C,
    private val verify: suspend (C, onSecureConnection: () -> Unit) -> Boolean,
    private val revokeMonitoring: () -> Unit,
    private val commit: (ManagedDevice) -> Unit,
) {
    private val mutex = Mutex()
    private var device = initialDevice
    private var connection: C? = initialDevice?.let(create)
    private val mutableState = MutableStateFlow(DeviceSelectionState(initialDevice?.hostId, generation = UUID.randomUUID().mostSignificantBits))
    val state = mutableState.asStateFlow()

    fun currentConnection(hostId: String?, generation: Long = state.value.generation): C? =
        connection.takeIf { isCurrent(hostId, generation) }

    fun isCurrent(hostId: String?, generation: Long): Boolean =
        !state.value.switching && hostId != null && state.value.currentHostId == hostId && state.value.generation == generation

    suspend fun select(target: ManagedDevice, stillWanted: () -> Boolean = { true }, saveCurrent: () -> Unit): Boolean {
        if (!mutex.tryLock()) return false
        val original = device
        val attempt = state.value.generation + 1
        try {
            if (!stillWanted()) return false
            try { saveCurrent() } catch (_: Exception) {
                mutableState.value = state.value.copy(targetHostId = target.hostId, statusText = "保存当前设备草稿失败，未切换设备。")
                return false
            }
            mutableState.value = state.value.copy(
                generation = attempt, switching = true, connected = false,
                targetHostId = target.hostId, statusText = "正在连接 ${target.displayName}…",
            )
            closeCurrent()
            var guidance = "请检查电脑是否在线、目标是否可用，以及手机的网络连接。如果电脑上的 MyCodex 已关闭，可重新选择目标来打开它。"
            try {
                connection = create(target)
                val verified = verify(requireNotNull(connection)) {
                    guidance = "无法读取目标的工作区，请在电脑上确认该目标能正常打开。"
                    if (state.value.generation == attempt) mutableState.value = state.value.copy(
                        statusText = "已建立安全连接，正在读取 ${target.displayName} 的工作区…",
                    )
                }
                currentCoroutineContext().ensureActive()
                if (state.value.generation != attempt || !stillWanted()) throw CancellationException("selection_superseded")
                check(verified) { "connection_unavailable" }
                guidance = "无法保存目标选择，请检查手机存储空间后重试。"
                commit(target)
                device = target
                mutableState.value = state.value.copy(
                    currentHostId = target.hostId, connected = true, switching = false, targetHostId = target.hostId,
                    statusText = null,
                )
                return true
            } catch (error: Exception) {
                // Cancellation also waits for target disposal before reconnecting the original host.
                withContext(NonCancellable) {
                    if (state.value.generation != attempt) return@withContext
                    closeCurrent()
                    if (error is CloudError && error.code == "membership_required") {
                        // The same account would be denied on the previous target too.
                        mutableState.value = state.value.copy(currentHostId = original?.hostId, switching = false,
                            targetHostId = target.hostId, connected = false, statusText = null)
                        return@withContext
                    }
                    val reason = (error as? CloudError)?.userMessage() ?: guidance
                    val failure = if (error is CancellationException) "已取消切换。" else "无法连接 ${target.displayName}。$reason"
                    val restored = if (original == null || original.hostId == target.hostId) false else try {
                        mutableState.value = state.value.copy(statusText = failure + "正在恢复 ${original.displayName} 的连接…")
                        connection = create(original)
                        verify(requireNotNull(connection)) {}.also { if (!it) closeCurrent() }
                    } catch (_: Exception) { closeCurrent(); false }
                    if (state.value.generation != attempt) return@withContext
                    val remainingConnection = when {
                        original == null -> "当前尚未选择目标。"
                        restored -> "已恢复与「${original.displayName}」的连接。"
                        else -> "当前目标「${original.displayName}」未连接。"
                    }
                    mutableState.value = state.value.copy(
                        currentHostId = original?.hostId, switching = false, targetHostId = target.hostId, connected = restored,
                        statusText = failure + remainingConnection,
                    )
                }
                return false
            }
        } finally { mutex.unlock() }
    }

    fun disconnect() {
        device = null
        mutableState.value = DeviceSelectionState(generation = state.value.generation + 1)
        closeCurrent()
    }

    fun reportError(hostId: String?, message: String) {
        if (!state.value.switching) mutableState.value = state.value.copy(targetHostId = hostId, statusText = message)
    }

    /** Drops an earlier error or rollback notice once [hostId] is again the verified current connection. */
    fun clearStatus(hostId: String?) {
        val current = state.value
        if (!current.switching && hostId != null && current.currentHostId == hostId && current.statusText != null) {
            mutableState.value = current.copy(targetHostId = hostId, statusText = null)
        }
    }

    private fun closeCurrent() {
        revokeMonitoring()
        connection?.close()
        connection = null
    }
}
