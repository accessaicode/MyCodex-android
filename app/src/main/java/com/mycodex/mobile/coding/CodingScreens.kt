package com.mycodex.mobile.coding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mycodex.mobile.TitledAlertDialog
import com.mycodex.mobile.AppFocusTarget
import com.mycodex.mobile.AppSettingsGroup
import com.mycodex.mobile.AppSettingsGroupDivider
import com.mycodex.mobile.AppSettingsGroupItem
import com.mycodex.mobile.AppSettingsHeading
import com.mycodex.mobile.checkboxRow
import com.mycodex.mobile.NativeAccessibleAction
import com.mycodex.mobile.NativeAccessibleActionRow
import com.mycodex.mobile.NativeAccessibleButton
import com.mycodex.mobile.R
import com.mycodex.mobile.adjacentItemId
import com.mycodex.mobile.destructiveTextButtonColors
import com.mycodex.mobile.devices.ManagedDevice
import com.mycodex.mobile.relay.RemoteTaskForegroundService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CodingWorkspaceListPage(
    currentDevice: ManagedDevice?,
    repository: CodingRemoteRepository,
    listState: LazyListState,
    restoreFocusTarget: String?,
    onFocusRestored: () -> Unit,
    onOpenWorkspace: (CodingWorkspace) -> Unit,
    continueTitle: String? = null,
    onContinue: () -> Unit = {},
    canOperate: Boolean = true,
    externalStatusText: String? = null,
    reloadToken: Int = 0,
    contentPadding: PaddingValues,
) {
    val mode = repository.mode
    var result by remember(currentDevice?.id) {
        mutableStateOf(CodingListResult<CodingWorkspace>(CodingLoadState.Unavailable))
    }
    var loading by remember(currentDevice?.id) { mutableStateOf(currentDevice != null) }
    var operationStatusText by remember(currentDevice?.id) { mutableStateOf<String?>(null) }
    var operationInProgress by remember(currentDevice?.id) { mutableStateOf(false) }
    var workspacePendingAction by remember(currentDevice?.id) { mutableStateOf<CodingWorkspace?>(null) }
    var workspacePendingDelete by remember(currentDevice?.id) { mutableStateOf<CodingWorkspace?>(null) }
    var deleteLocalHistory by remember(currentDevice?.id) { mutableStateOf(false) }
    var interruptedFocusTarget by rememberSaveable(currentDevice?.id) { mutableStateOf<String?>(null) }
    var focusRestoreGeneration by rememberSaveable(currentDevice?.id) { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(workspacePendingAction?.id, workspacePendingDelete?.id) {
        (workspacePendingAction ?: workspacePendingDelete)?.let {
            interruptedFocusTarget = AppFocusTarget.codingWorkspace(it.id)
        }
    }

    suspend fun reloadWorkspaces(): CodingListResult<CodingWorkspace> {
        if (currentDevice == null) {
            val unavailable = CodingListResult<CodingWorkspace>(CodingLoadState.Unavailable)
            result = unavailable
            loading = false
            return unavailable
        }

        loading = true
        val loaded = repository.loadWorkspaces()
        result = loaded
        loading = false
        return loaded
    }

    LaunchedEffect(currentDevice?.id, repository, reloadToken, canOperate) {
        if (!canOperate) {
            loading = false
            return@LaunchedEffect
        }
        operationStatusText = null
        operationInProgress = false
        workspacePendingAction = null
        workspacePendingDelete = null
        deleteLocalHistory = false
        reloadWorkspaces()
    }

    fun runWorkspaceOperation(
        workspace: CodingWorkspace,
        archive: Boolean,
        deleteLocalHistoryFlag: Boolean = false,
    ) {
        val oldIds = result.items.map { it.id }
        scope.launch {
            operationInProgress = true
            operationStatusText = if (archive) {
                "正在归档工作区“${workspace.name}”。"
            } else {
                "正在删除工作区“${workspace.name}”。"
            }

            val operationResult = if (archive) {
                repository.archiveWorkspace(workspace.id)
            } else {
                repository.deleteWorkspace(workspace.id, deleteLocalHistoryFlag)
            }

            operationInProgress = false
            if (operationResult.state == CodingWorkspaceOperationState.Completed) {
                operationStatusText = null
                val refreshed = reloadWorkspaces()
                interruptedFocusTarget = adjacentItemId(
                    oldIds = oldIds,
                    sourceId = workspace.id,
                    newIds = refreshed.items.map { it.id },
                )?.let(AppFocusTarget::codingWorkspace) ?: AppFocusTarget.CodingWorkspaceEmpty
                focusRestoreGeneration += 1
            } else {
                val errorCode = operationResult.errorCode ?: "unknown"
                operationStatusText = if (archive) {
                    "工作区归档失败：${remoteErrorText(errorCode)}"
                } else {
                    "工作区删除失败：${remoteErrorText(errorCode)}"
                }
                interruptedFocusTarget = AppFocusTarget.codingWorkspace(workspace.id)
                focusRestoreGeneration += 1
            }
        }
    }

    val effectiveFocusTarget = restoreFocusTarget ?: interruptedFocusTarget
    LaunchedEffect(effectiveFocusTarget, result.items.size, focusRestoreGeneration) {
        if (effectiveFocusTarget?.startsWith(AppFocusTarget.CodingWorkspacePrefix) == true) {
            val workspaceId = effectiveFocusTarget.substringAfter(AppFocusTarget.CodingWorkspacePrefix)
            val workspaceIndex = result.items.indexOfFirst { it.id == workspaceId }
            if (workspaceIndex >= 0) {
                // After the continue card, the status and the heading of this list.
                listState.scrollToItem(workspaceIndex + 3)
            }
        } else if (effectiveFocusTarget == AppFocusTarget.CodingWorkspaceEmpty) {
            listState.scrollToItem(1)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        item {
            if (continueTitle != null) ContinueSessionCard(continueTitle, onContinue)
        }
        item {
            when {
                loading -> CodingLoadingPanel("正在加载${mode.workspaceLabel}。")
                result.state == CodingLoadState.Error -> {
                    CodingErrorPanel("${mode.workspaceLabel}加载失败：${remoteErrorText(result.errorCode)}")
                }
                externalStatusText != null -> {
                    if (externalStatusText.startsWith("正在")) {
                        CodingLoadingPanel(externalStatusText)
                    } else {
                        CodingErrorPanel(externalStatusText)
                    }
                }
                operationStatusText != null -> {
                    if (operationInProgress) {
                        CodingLoadingPanel(operationStatusText!!)
                    } else {
                        CodingErrorPanel(operationStatusText!!)
                    }
                }
                result.state == CodingLoadState.Loaded && result.items.isEmpty() -> {
                    CodingEmptyPanel(
                        text = "尚未从 Windows 端返回${mode.workspaceLabel}。",
                        restoreFocus = effectiveFocusTarget == AppFocusTarget.CodingWorkspaceEmpty,
                        restoreFocusGeneration = focusRestoreGeneration,
                        onFocusRestored = {
                            interruptedFocusTarget = null
                            onFocusRestored()
                        },
                    )
                }
            }
        }

        if (result.items.isNotEmpty()) item(key = "workspace_heading") {
            Box(Modifier.padding(bottom = 8.dp)) { AppSettingsHeading(mode.workspaceLabel) }
        }
        itemsIndexed(result.items, key = { _, workspace -> workspace.id }) { index, workspace ->
            val dialogsOpen = workspacePendingAction != null || workspacePendingDelete != null
            AppSettingsGroupItem(first = index == 0, last = index == result.items.lastIndex) {
                CodingWorkspaceRow(
                    workspace = workspace,
                    restoreFocus = !dialogsOpen && !operationInProgress &&
                        effectiveFocusTarget ==
                        AppFocusTarget.codingWorkspace(workspace.id),
                    restoreFocusGeneration = focusRestoreGeneration,
                    onFocusRestored = {
                        interruptedFocusTarget = null
                        onFocusRestored()
                    },
                    onClick = { onOpenWorkspace(workspace) },
                    onLongClick = {
                        if (mode.supportsWorkspaceOperations) {
                            workspacePendingAction = workspace
                        }
                    },
                    enabled = !operationInProgress,
                    actionsEnabled = canOperate && !operationInProgress && mode.supportsWorkspaceOperations,
                    onArchive = {
                        runWorkspaceOperation(workspace, archive = true)
                    },
                    onDelete = {
                        workspacePendingDelete = workspace
                        deleteLocalHistory = false
                    },
                )
            }
        }
    }

    workspacePendingAction?.let { workspace ->
        TitledAlertDialog(
            title = "工作区操作", showHeading = false,
            onDismissRequest = {
                if (!operationInProgress) {
                    workspacePendingAction = null
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(
                        onClick = {
                            workspacePendingAction = null
                            runWorkspaceOperation(workspace, archive = true)
                        },
                        enabled = canOperate && !operationInProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("归档")
                    }
                    TextButton(
                        onClick = {
                            workspacePendingAction = null
                            workspacePendingDelete = workspace
                            deleteLocalHistory = false
                        },
                        enabled = canOperate && !operationInProgress,
                        modifier = Modifier.fillMaxWidth(),
                        colors = destructiveTextButtonColors(),
                    ) {
                        Text("删除")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { workspacePendingAction = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    workspacePendingDelete?.let { workspace ->
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    workspacePendingDelete = null
                }
            },
            title = "删除工作区",
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("删除“${workspace.name}”？")
                    DeleteLocalHistoryRow(
                        checked = deleteLocalHistory,
                        enabled = !operationInProgress,
                        onCheckedChange = { deleteLocalHistory = it },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetWorkspace = workspace
                        val shouldDeleteLocalHistory = deleteLocalHistory
                        workspacePendingDelete = null
                        runWorkspaceOperation(
                            workspace = targetWorkspace,
                            archive = false,
                            deleteLocalHistoryFlag = shouldDeleteLocalHistory,
                        )
                    },
                    enabled = canOperate && !operationInProgress,
                    colors = destructiveTextButtonColors(),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { workspacePendingDelete = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
fun OfficeSessionRootPage(
    currentDevice: ManagedDevice?,
    repository: CodingRemoteRepository,
    listState: LazyListState,
    restoreFocusTarget: String?,
    externalStatusText: String? = null,
    reloadToken: Int = 0,
    onWorkspaceResolved: (CodingWorkspace?) -> Unit,
    onFocusRestored: () -> Unit,
    onCreateSession: (() -> Unit)? = null,
    onOpenSession: (CodingSession) -> Unit,
    contentPadding: PaddingValues,
    canOperate: Boolean = true,
    foregroundRefreshToken: Int = 0,
    pendingSessionIds: Set<String> = emptySet(),
) {
    var workspaces by remember(currentDevice?.id) {
        mutableStateOf(CodingListResult<CodingWorkspace>(CodingLoadState.Unavailable))
    }
    var loading by remember(currentDevice?.id) { mutableStateOf(currentDevice != null) }

    LaunchedEffect(currentDevice?.id, repository, canOperate) {
        if (!canOperate) {
            loading = false
            return@LaunchedEffect
        }
        onWorkspaceResolved(null)
        if (currentDevice == null) {
            workspaces = CodingListResult(CodingLoadState.Unavailable)
            loading = false
            return@LaunchedEffect
        }

        loading = true
        workspaces = repository.loadWorkspaces()
        if (workspaces.state == CodingLoadState.Loaded) {
            onWorkspaceResolved(workspaces.items.singleOrNull())
        }
        loading = false
    }

    val workspace = workspaces.items.singleOrNull()
        ?.takeIf { workspaces.state == CodingLoadState.Loaded }
    if (workspace != null) {
        CodingSessionListPage(
            workspaceId = workspace.id,
            workspaceTitle = workspace.name,
            repository = repository,
            listState = listState,
            restoreFocusTarget = restoreFocusTarget,
            externalStatusText = externalStatusText,
            reloadToken = reloadToken,
            targetId = currentDevice?.id,
            foregroundRefreshToken = foregroundRefreshToken,
            onFocusRestored = onFocusRestored,
            onCreateSession = onCreateSession,
            onOpenSession = onOpenSession,
            contentPadding = contentPadding,
            canOperate = canOperate,
            pendingSessionIds = pendingSessionIds,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        when {
            loading -> CodingLoadingPanel("正在加载办公会话。")
            workspaces.state == CodingLoadState.Error ->
                CodingErrorPanel("办公工作区加载失败：${remoteErrorText(workspaces.errorCode)}")
            workspaces.state == CodingLoadState.Loaded && workspaces.items.isEmpty() ->
                CodingEmptyPanel("Windows 端未返回办公工作区。")
            workspaces.state == CodingLoadState.Loaded ->
                CodingErrorPanel("Windows 端返回了多个办公工作区，请升级 Windows 版。")
            else -> CodingEmptyPanel("办公会话暂不可用。")
        }
    }
}

@Composable
fun CodingSessionListPage(
    workspaceId: String,
    workspaceTitle: String,
    repository: CodingRemoteRepository,
    listState: LazyListState,
    restoreFocusTarget: String?,
    externalStatusText: String? = null,
    reloadToken: Int = 0,
    onFocusRestored: () -> Unit,
    onCreateSession: (() -> Unit)? = null,
    onOpenSession: (CodingSession) -> Unit,
    contentPadding: PaddingValues,
    canOperate: Boolean = true,
    foregroundRefreshToken: Int = 0,
    targetId: String? = null,
    /** Sessions with a request that waits for an answer. */
    pendingSessionIds: Set<String> = emptySet(),
) {
    val mode = repository.mode
    var query by rememberSaveable(workspaceId) { mutableStateOf("") }
    var result by remember(workspaceId) {
        mutableStateOf(CodingListResult<CodingSession>(CodingLoadState.Unavailable))
    }
    var loading by remember(workspaceId) { mutableStateOf(true) }
    var operationStatusText by remember(workspaceId) { mutableStateOf<String?>(null) }
    var operationInProgress by remember(workspaceId) { mutableStateOf(false) }
    var sessionPendingAction by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var sessionInsights by remember(workspaceId, targetId) { mutableStateOf<Pair<CodingSession, Boolean>?>(null) }
    var sessionPendingDelete by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var sessionPendingRename by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var sessionPendingSubAgents by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var subAgentPendingAction by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var subAgentPendingDelete by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var subAgentsPendingDeleteAll by remember(workspaceId) { mutableStateOf<CodingSession?>(null) }
    var deleteLocalHistory by remember(workspaceId) { mutableStateOf(false) }
    var renameTitleText by remember(workspaceId) { mutableStateOf("") }
    var interruptedFocusTarget by rememberSaveable(workspaceId) { mutableStateOf<String?>(null) }
    var focusRestoreGeneration by rememberSaveable(workspaceId) { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()
    // The clock moves on with each load and each return to the app, never while a row may have the reader's focus.
    val now = remember(result, foregroundRefreshToken) { System.currentTimeMillis() }
    val groups = remember(result, now, query) { groupSessionsByDate(result.items.matchingTitle(query), now) }
    val dialogsOpen = sessionInsights != null || sessionPendingAction != null ||
        sessionPendingDelete != null ||
        sessionPendingRename != null ||
        sessionPendingSubAgents != null ||
        subAgentPendingAction != null ||
        subAgentPendingDelete != null ||
        subAgentsPendingDeleteAll != null

    LaunchedEffect(
        sessionPendingAction?.id,
        sessionPendingDelete?.id,
        sessionPendingRename?.id,
        sessionPendingSubAgents?.id,
        subAgentPendingAction?.id,
        subAgentPendingDelete?.id,
        subAgentsPendingDeleteAll?.id,
    ) {
        val source = sessionPendingAction ?: sessionPendingDelete ?: sessionPendingRename ?:
            sessionPendingSubAgents ?: subAgentPendingAction ?: subAgentPendingDelete ?:
            subAgentsPendingDeleteAll
        if (interruptedFocusTarget == null) {
            source?.let { interruptedFocusTarget = AppFocusTarget.codingSession(it.id) }
        }
    }

    suspend fun reloadSessions(): CodingListResult<CodingSession> {
        loading = true
        val loaded = repository.loadSessions(workspaceId)
        result = loaded
        loading = false
        return loaded
    }

    LaunchedEffect(workspaceId, repository, reloadToken, canOperate) {
        if (!canOperate) {
            loading = false
            return@LaunchedEffect
        }
        if (reloadToken == 0) {
            operationStatusText = null
            operationInProgress = false
            sessionPendingAction = null
            sessionPendingDelete = null
            sessionPendingRename = null
            sessionPendingSubAgents = null
            subAgentPendingAction = null
            subAgentPendingDelete = null
            subAgentsPendingDeleteAll = null
            deleteLocalHistory = false
            renameTitleText = ""
        }
        reloadSessions()
    }

    fun runSessionOperation(
        session: CodingSession,
        archive: Boolean,
        deleteLocalHistoryFlag: Boolean = false,
    ) {
        val oldIds = groups.flatMap { it.second }.map { it.id }
        scope.launch {
            operationInProgress = true
            operationStatusText = if (archive) {
                "正在归档会话“${session.title}”。"
            } else {
                "正在删除会话“${session.title}”。"
            }

            val operationResult = if (archive) {
                repository.archiveSession(session.id)
            } else {
                repository.deleteSession(session.id, deleteLocalHistoryFlag)
            }

            operationInProgress = false
            if (operationResult.state == CodingSessionOperationState.Completed) {
                operationStatusText = null
                val refreshed = reloadSessions().items
                // With no other match left, the search ends and focus moves on into the whole list.
                val matching = refreshed.matchingTitle(query).ifEmpty { refreshed }
                interruptedFocusTarget = adjacentItemId(
                    oldIds = oldIds,
                    sourceId = session.id,
                    newIds = groupSessionsByDate(matching, System.currentTimeMillis()).flatMap { it.second }.map { it.id },
                )?.let(AppFocusTarget::codingSession) ?: AppFocusTarget.CodingSessionCreateButton
                focusRestoreGeneration += 1
            } else {
                val errorCode = operationResult.errorCode ?: "unknown"
                operationStatusText = if (archive) {
                    "会话归档失败：${remoteErrorText(errorCode)}"
                } else {
                    "会话删除失败：${remoteErrorText(errorCode)}"
                }
                interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                focusRestoreGeneration += 1
            }
        }
    }

    fun showRenameDialog(session: CodingSession) {
        sessionPendingRename = session
        renameTitleText = session.title
    }

    fun runSessionRename(session: CodingSession, titleText: String) {
        val submittedTitle = titleText.trim()
        if (submittedTitle.isBlank()) {
            return
        }

        if (submittedTitle == session.title.trim()) {
            sessionPendingRename = null
            return
        }

        sessionPendingRename = null
        scope.launch {
            operationInProgress = true
            operationStatusText = "正在重命名会话“${session.title}”。"
            val operationResult = repository.renameSession(session.id, submittedTitle)
            operationInProgress = false
            if (operationResult.state == CodingSessionOperationState.Completed) {
                operationStatusText = null
                renameTitleText = ""
                reloadSessions()
                interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                focusRestoreGeneration += 1
            } else {
                val errorCode = operationResult.errorCode ?: "unknown"
                operationStatusText = "会话重命名失败：${remoteErrorText(errorCode)}"
                interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                focusRestoreGeneration += 1
            }
        }
    }

    fun runSubAgentDelete(subAgent: CodingSession) {
        scope.launch {
            operationInProgress = true
            operationStatusText = "正在删除子代理“${subAgent.title}”。"
            val operationResult = repository.deleteSession(subAgent.id, deleteLocalHistory = false)
            operationInProgress = false
            if (operationResult.state == CodingSessionOperationState.Completed) {
                operationStatusText = null
                reloadSessions()
                focusRestoreGeneration += 1
            } else {
                operationStatusText = "子代理删除失败：${remoteErrorText(operationResult.errorCode)}"
                focusRestoreGeneration += 1
            }
        }
    }

    fun runDeleteAllSubAgents(session: CodingSession) {
        val targets = session.subAgents.filter { it.id.isNotBlank() }
        if (targets.isEmpty()) {
            operationStatusText = "没有可删除的子代理。"
            return
        }

        scope.launch {
            operationInProgress = true
            operationStatusText = "正在删除 ${targets.size} 个子代理。"
            var deletedCount = 0
            var firstError: String? = null
            for (subAgent in targets) {
                val operationResult = repository.deleteSession(subAgent.id, deleteLocalHistory = false)
                if (operationResult.state == CodingSessionOperationState.Completed) {
                    deletedCount += 1
                } else if (firstError == null) {
                    firstError = operationResult.errorCode ?: "unknown"
                }
            }
            operationInProgress = false
            operationStatusText = firstError?.let { errorCode ->
                "已删除 $deletedCount 个子代理，失败：${remoteErrorText(errorCode)}"
            }
            reloadSessions()
            interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
            focusRestoreGeneration += 1
        }
    }

    val effectiveFocusTarget = restoreFocusTarget ?: interruptedFocusTarget
    LaunchedEffect(effectiveFocusTarget, groups, focusRestoreGeneration, dialogsOpen, operationInProgress) {
        if (effectiveFocusTarget?.startsWith(AppFocusTarget.CodingSessionPrefix) == true) {
            val sessionId = effectiveFocusTarget.substringAfter(AppFocusTarget.CodingSessionPrefix)
            val sessionIndex = sessionListIndex(groups, sessionId)
            if (sessionIndex != null) {
                listState.scrollToItem(sessionIndex)
            } else if (!dialogsOpen && !operationInProgress && result.items.any { it.id == sessionId }) {
                // A search that hides the row focus must return to would keep the restore waiting forever.
                query = ""
            }
        } else if (effectiveFocusTarget == AppFocusTarget.CodingSessionCreateButton) {
            listState.scrollToItem(if (onCreateSession != null) 2 else 1)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        item {
            if (mode == CodingRemoteMode.Coding) CodingInfoPanel(
                title = workspaceTitle,
                body = "${mode.workspaceLabel}中的${mode.sessionLabel}",
            )
        }
        item {
            when {
                loading -> CodingLoadingPanel("正在加载会话。")
                result.state == CodingLoadState.Error -> {
                    CodingErrorPanel("会话加载失败：${remoteErrorText(result.errorCode)}")
                }
                externalStatusText != null -> {
                    if (externalStatusText.startsWith("正在")) {
                        CodingLoadingPanel(externalStatusText)
                    } else {
                        CodingErrorPanel(externalStatusText)
                    }
                }
                operationStatusText != null -> {
                    if (operationInProgress) {
                        CodingLoadingPanel(operationStatusText!!)
                    } else {
                        CodingErrorPanel(operationStatusText!!)
                    }
                }
                result.state == CodingLoadState.Loaded && result.items.isEmpty() -> {
                    CodingEmptyPanel(
                        text = "还没有${mode.sessionLabel}。" + if (onCreateSession == null) "可从右上角新建会话。" else "",
                        restoreFocus = onCreateSession == null && effectiveFocusTarget == AppFocusTarget.CodingSessionCreateButton,
                        restoreFocusGeneration = focusRestoreGeneration,
                        onFocusRestored = {
                            interruptedFocusTarget = null
                            onFocusRestored()
                        },
                    )
                }
            }
        }

        if (result.items.isNotEmpty() && result.state != CodingLoadState.Error) {
            item(key = "session_search") { SessionSearchField(query, onQueryChange = { query = it }) }
            if (groups.isEmpty()) item(key = "session_search_empty") {
                Text(
                    text = "没有匹配的会话",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 24.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        groups.forEach { (group, sessions) ->
            item(key = "session_group_${group.name}") {
                Box(Modifier.padding(top = 8.dp, bottom = 8.dp)) { AppSettingsHeading(group.title) }
            }
            itemsIndexed(sessions, key = { _, session -> session.id }) { index, session ->
                AppSettingsGroupItem(first = index == 0, last = index == sessions.lastIndex) {
                    CodingSessionRow(
                        session = session,
                        metadata = session.metadataText(now),
                        pending = session.id in pendingSessionIds,
                        restoreFocus = !dialogsOpen && !operationInProgress &&
                            effectiveFocusTarget ==
                            AppFocusTarget.codingSession(session.id),
                        restoreFocusGeneration = focusRestoreGeneration,
                        onFocusRestored = {
                            interruptedFocusTarget = null
                            onFocusRestored()
                        },
                        onClick = { onOpenSession(session) },
                        onLongClick = { sessionPendingAction = session },
                        onStatistics = {
                            interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                            sessionInsights = session to false
                        },
                        onGoal = {
                            interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                            sessionInsights = session to true
                        },
                        enabled = !operationInProgress,
                        actionsEnabled = canOperate && !operationInProgress,
                        onRename = {
                            showRenameDialog(session)
                        },
                        onArchive = {
                            runSessionOperation(session, archive = true)
                        },
                        onDelete = {
                            sessionPendingDelete = session
                            deleteLocalHistory = false
                        },
                        onOpenSubAgents = {
                            if (mode.supportsSubAgents) {
                                sessionPendingSubAgents = session
                            }
                        },
                        supportsSubAgents = mode.supportsSubAgents,
                    )
                }
            }
        }
        if (onCreateSession != null && result.items.isEmpty() && !loading && result.state != CodingLoadState.Error) {
            item {
                NativeAccessibleButton(
                    text = "新建会话",
                    testTag = "coding_session_empty_create",
                    restoreFocus = effectiveFocusTarget == AppFocusTarget.CodingSessionCreateButton,
                    restoreFocusGeneration = focusRestoreGeneration,
                    onFocusRestored = {
                        interruptedFocusTarget = null
                        onFocusRestored()
                    },
                    onClick = onCreateSession,
                    enabled = canOperate,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    sessionInsights?.let { (session, goals) ->
        SessionInsightsDialog(session, goals, repository.insights, foregroundRefreshToken,
            onClose = {
                sessionInsights = null
                interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                focusRestoreGeneration += 1
            },
            onStarted = {
                sessionInsights = null
                onOpenSession(session)
            })
    }

    sessionPendingAction?.let { session ->
        TitledAlertDialog(
            title = "会话操作", showHeading = false,
            onDismissRequest = {
                if (!operationInProgress) {
                    sessionPendingAction = null
                }
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = {
                        sessionPendingAction = null
                        interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                        sessionInsights = session to false
                    }, enabled = !operationInProgress, modifier = Modifier.fillMaxWidth()) { Text("统计") }
                    TextButton(onClick = {
                        sessionPendingAction = null
                        interruptedFocusTarget = AppFocusTarget.codingSession(session.id)
                        sessionInsights = session to true
                    }, enabled = !operationInProgress, modifier = Modifier.fillMaxWidth()) { Text("目标") }
                    TextButton(
                        onClick = {
                            sessionPendingAction = null
                            showRenameDialog(session)
                        },
                        enabled = canOperate && !operationInProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("重命名")
                    }
                    if (mode.supportsSubAgents && session.subAgentCount > 0) {
                        TextButton(
                            onClick = {
                                sessionPendingAction = null
                                sessionPendingSubAgents = session
                            },
                            enabled = canOperate && !operationInProgress,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("子代理")
                        }
                    }
                    TextButton(
                        onClick = {
                            sessionPendingAction = null
                            runSessionOperation(session, archive = true)
                        },
                        enabled = canOperate && !operationInProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("归档")
                    }
                    TextButton(
                        onClick = {
                            sessionPendingAction = null
                            sessionPendingDelete = session
                            deleteLocalHistory = false
                        },
                        enabled = canOperate && !operationInProgress,
                        modifier = Modifier.fillMaxWidth(),
                        colors = destructiveTextButtonColors(),
                    ) {
                        Text("删除")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { sessionPendingAction = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    sessionPendingRename?.let { session ->
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    sessionPendingRename = null
                }
            },
            title = "编辑标题",
            text = {
                OutlinedTextField(
                    value = renameTitleText,
                    onValueChange = { renameTitleText = it },
                    enabled = canOperate && !operationInProgress,
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetSession = session
                        val submittedTitle = renameTitleText.trim()
                        if (submittedTitle.isNotBlank()) {
                            runSessionRename(targetSession, submittedTitle)
                        }
                    },
                    enabled = canOperate && !operationInProgress && renameTitleText.isNotBlank(),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { sessionPendingRename = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    sessionPendingSubAgents?.let { session ->
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    sessionPendingSubAgents = null
                }
            },
            title = "子代理",
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (session.subAgents.isEmpty()) {
                        item { Text("子代理列表未返回。") }
                    } else {
                        items(session.subAgents, key = { it.id }) { subAgent ->
                            NativeAccessibleActionRow(
                                title = subAgent.subAgentDisplayText(),
                                body = "",
                                testTag = "coding_subagent_${subAgent.id}",
                                restoreFocus = false,
                                onFocusRestored = {},
                                onClick = {
                                    sessionPendingSubAgents = null
                                    onOpenSession(subAgent)
                                },
                                onLongClick = if (canOperate && !operationInProgress) ({
                                    sessionPendingSubAgents = null
                                    subAgentPendingAction = subAgent
                                }) else null,
                                accessibilityActions = if (!canOperate || operationInProgress) {
                                    emptyList()
                                } else {
                                    listOf(
                                        NativeAccessibleAction(
                                            id = R.id.accessibility_action_delete_session,
                                            label = "删除",
                                            onAction = {
                                                sessionPendingSubAgents = null
                                                subAgentPendingDelete = subAgent
                                                true
                                            },
                                        ),
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                                contentDescription = subAgent.subAgentDisplayText(),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { sessionPendingSubAgents = null },
                    enabled = !operationInProgress,
                ) {
                    Text("关闭")
                }
            },
            dismissButton = {
                if (session.subAgents.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            sessionPendingSubAgents = null
                            subAgentsPendingDeleteAll = session
                        },
                        enabled = canOperate && !operationInProgress,
                        colors = destructiveTextButtonColors(),
                    ) {
                        Text("全部删除")
                    }
                }
            },
        )
    }

    subAgentPendingAction?.let { subAgent ->
        TitledAlertDialog(
            title = "子代理操作", showHeading = false,
            onDismissRequest = {
                if (!operationInProgress) {
                    subAgentPendingAction = null
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(
                        onClick = {
                            subAgentPendingAction = null
                            subAgentPendingDelete = subAgent
                        },
                        enabled = canOperate && !operationInProgress,
                        modifier = Modifier.fillMaxWidth(),
                        colors = destructiveTextButtonColors(),
                    ) {
                        Text("删除")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { subAgentPendingAction = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    subAgentPendingDelete?.let { subAgent ->
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    subAgentPendingDelete = null
                }
            },
            title = "删除子代理",
            text = { Text("删除“${subAgent.title}”？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetSubAgent = subAgent
                        subAgentPendingDelete = null
                        runSubAgentDelete(targetSubAgent)
                    },
                    enabled = canOperate && !operationInProgress,
                    colors = destructiveTextButtonColors(),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { subAgentPendingDelete = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    subAgentsPendingDeleteAll?.let { session ->
        val count = session.subAgents.count { it.id.isNotBlank() }
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    subAgentsPendingDeleteAll = null
                }
            },
            title = "全部删除子代理",
            text = { Text("删除“${session.title}”的 $count 个子代理？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetSession = session
                        subAgentsPendingDeleteAll = null
                        runDeleteAllSubAgents(targetSession)
                    },
                    enabled = canOperate && !operationInProgress && count > 0,
                    colors = destructiveTextButtonColors(),
                ) {
                    Text("全部删除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { subAgentsPendingDeleteAll = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    sessionPendingDelete?.let { session ->
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    sessionPendingDelete = null
                }
            },
            title = "删除会话",
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("删除“${session.title}”？")
                    DeleteLocalHistoryRow(
                        checked = deleteLocalHistory,
                        enabled = canOperate && !operationInProgress,
                        onCheckedChange = { deleteLocalHistory = it },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetSession = session
                        val shouldDeleteLocalHistory = deleteLocalHistory
                        sessionPendingDelete = null
                        runSessionOperation(
                            session = targetSession,
                            archive = false,
                            deleteLocalHistoryFlag = shouldDeleteLocalHistory,
                        )
                    },
                    enabled = canOperate && !operationInProgress,
                    colors = destructiveTextButtonColors(),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { sessionPendingDelete = null },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
fun CodingMessageListPage(
    sessionId: String,
    deviceId: String?,
    sessionTitle: String,
    workspaceId: String? = null,
    repository: CodingRemoteRepository,
    contentPadding: PaddingValues,
    onMessagesChanged: (List<CodingMessage>) -> Unit = {},
    onSessionsChanged: () -> Unit = {},
    onOpenCreatedSession: (CodingSession) -> Unit = {},
    onMessageSent: () -> Unit = {},
    foregroundRefreshToken: Int = 0,
    retainedDraft: CodingDraftViewModel? = null,
    pendingAction: @Composable () -> Unit = {},
    onFullMessage: (Boolean) -> Unit = {},
    canOperate: Boolean = true,
    /**
     * A send just stored its draft submission (and operation ID); the owner saves the workspace now rather than after
     * the debounced autosave, so a process kill right after tapping Send cannot lose the ID a resend must reuse.
     */
    onSubmissionStarted: () -> Unit = {},
) {
    val mode = repository.mode
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val draft = retainedDraft ?: viewModel(key = "coding_draft:${repository.mode.name}") {
        CodingDraftViewModel()
    }
    // Unresolved sends are parked by session: a chat opened from a notice may not know its workspace.
    draft.bindConversation(
        "${deviceId.orEmpty()}:${repository.mode.name}:$workspaceId:$sessionId",
        sessionKey = "${deviceId.orEmpty()}:${repository.mode.name}:$sessionId",
    )
    var attachmentSheetVisible by remember(sessionId) { mutableStateOf(false) }
    var didInitialScroll by remember(sessionId, repository) { mutableStateOf(false) }
    var consumedScrollToLatestGeneration by remember(sessionId) { mutableStateOf(0L) }
    var operationInProgress by remember(sessionId) { mutableStateOf(false) }
    var messagePendingAction by remember(sessionId) { mutableStateOf<CodingMessage?>(null) }
    var forkMessage by remember(sessionId) { mutableStateOf<CodingMessage?>(null) }
    var forkTitleText by remember(sessionId) { mutableStateOf("") }
    var operationErrorText by remember(sessionId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val selectionGeneration = remember(repository) {
        (context.applicationContext as com.mycodex.mobile.MyCodexApplication).deviceSelection.state.value.generation
    }
    val currentDraft by rememberUpdatedState(draft)
    val controller = remember(sessionId, repository) {
        CodingConversationController(sessionId, repository, scope) { confirmed ->
            // That send reached the computer: its submission ends and the composer must not offer it again.
            currentDraft.confirmSubmission(confirmed.operationId, confirmed.text, confirmed.attachments)
        }.also { created ->
            // A send left unresolved by an earlier screen, rotation or restart can still be confirmed from the history.
            created.resumeDraftSubmission(draft)
        }
    }
    // When the draft leaves an uncertain send behind (edited, cleared or sent anew), its local message goes too.
    LaunchedEffect(controller, draft.submission?.operationId) {
        controller.forgetUncertainSendsExcept(setOfNotNull(draft.submission?.operationId))
    }
    var controllerStarted by remember(controller) { mutableStateOf(false) }
    val preferences = (context.applicationContext as com.mycodex.mobile.MyCodexApplication).composerPreferences
    val enterSends by preferences.enterSends.collectAsState()
    val simplifyMarkdown by preferences.simplifyMarkdown.collectAsState()
    val state by controller.state.collectAsState()
    var completeMessage by remember(sessionId) { mutableStateOf<CodingMessage?>(null) }
    var returnFocusMessageId by remember(sessionId) { mutableStateOf<String?>(null) }
    // The newest reply opens unfolded. Noting that keeps it unfolded when a newer reply arrives.
    LaunchedEffect(state.latestAssistantMessageId) {
        state.latestAssistantMessageId?.takeIf { it !in draft.messageExpansion }?.let { draft.setMessageExpanded(it, true) }
    }
    LaunchedEffect(completeMessage != null) { onFullMessage(completeMessage != null) }
    val composerState = CodingComposerState(
        text = draft.text,
        attachmentCount = draft.attachments.size,
        sending = state.sending,
        connected = canOperate,
        generating = state.generating,
        stopping = state.stopping,
    )

    DisposableEffect(controller) {
        draft.readingMessageId?.let { controller.updateReadingAnchor(it); controller.updateReaderAtBottom(false) }
        onDispose {
            controller.stop()
        }
    }

    var trackingRequested by remember(controller) { mutableStateOf(false) }
    fun trackTask(queued: Boolean = false) {
        RemoteTaskForegroundService.start(context, sessionId, mode, controller.state.value.latestAssistantMessageId,
            deviceId, selectionGeneration, controller.lastEndedTurnId, queued)
        trackingRequested = true
    }

    LaunchedEffect(controller, state.generating) {
        if (state.generating) {
            if (!trackingRequested) trackTask()
        } else if (trackingRequested) {
            // A queued turn may briefly return the prior idle history. The service owns the terminal decision.
            RemoteTaskForegroundService.updateTracking(context, sessionId, mode, deviceId, selectionGeneration, stopped = false)
            trackingRequested = false
        }
    }

    LaunchedEffect(controller, canOperate, foregroundRefreshToken) {
        if (!canOperate) return@LaunchedEffect
        if (controllerStarted) controller.reload() else {
            controller.start()
            controllerStarted = true
        }
    }

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(controller, owner, canOperate, completeMessage != null, state.generating) {
        if (!canOperate || completeMessage != null) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(if (state.generating) 3_000L else 10_000L)
                controller.checkForUpdates()
            }
        }
    }

    LaunchedEffect(state.messages) {
        onMessagesChanged(state.messages)
    }

    fun openFullMessage(message: CodingMessage) {
        controller.updateReadingAnchor(message.id)
        controller.updateReaderAtBottom(false)
        completeMessage = message
    }

    completeMessage?.let { opened ->
        // Follow the listed message, so a reload after message_content_changed reads its new content version.
        val message = state.messages.firstOrNull { it.id == opened.id } ?: opened
        CodingCompleteMessagePage(
            sessionId = sessionId,
            message = message,
            repository = repository,
            contentPadding = contentPadding,
            canOperate = canOperate,
            onContentChanged = controller::reload,
            onBack = {
                consumedScrollToLatestGeneration = state.scrollToLatestGeneration
                returnFocusMessageId = opened.id
                completeMessage = null
            },
        )
        return
    }

    LaunchedEffect(returnFocusMessageId) {
        val id = returnFocusMessageId ?: return@LaunchedEffect
        val index = CodingMessagePagingViewportRestore.resolveLazyListIndex(
            state.messages, state.pagingSupported, state.hasOlder, id,
        )
        if (index == null) returnFocusMessageId = null
        else if (listState.layoutInfo.visibleItemsInfo.none { it.key == id }) listState.scrollToItem(index)
    }

    LaunchedEffect(state.scrollToLatestGeneration) {
        if (state.scrollToLatestGeneration > consumedScrollToLatestGeneration && state.messages.isNotEmpty()) {
            val latestIndex = CodingMessagePagingViewportRestore.resolveLazyListIndex(
                messages = state.messages,
                pagingSupported = state.pagingSupported,
                hasOlder = state.hasOlder,
                messageId = state.messages.last().id,
            ) ?: return@LaunchedEffect
            val generation = state.scrollToLatestGeneration
            try {
                listState.scrollToEndOf(latestIndex, animate = true)
                controller.updateReaderAtBottom(true)
            } finally {
                // Also when the reader's own scroll took over: from then on their position counts.
                consumedScrollToLatestGeneration = generation
            }
        }
    }

    LaunchedEffect(state.pendingPagingViewportRestore) {
        val restore = state.pendingPagingViewportRestore ?: return@LaunchedEffect
        val targetIndex = CodingMessagePagingViewportRestore.resolveLazyListIndex(
            messages = state.messages,
            pagingSupported = state.pagingSupported,
            hasOlder = state.hasOlder,
            messageId = restore.messageId,
        )
        if (targetIndex != null) {
            listState.scrollToItem(targetIndex, restore.scrollOffset)
            withFrameNanos { }
        }
        controller.onPagingViewportRestored(restore, targetIndex != null)
    }

    fun copyMessage(message: CodingMessage) {
        clipboardManager.setPrimaryClip(ClipData.newPlainText("MyCodex message", message.copyText()))
    }

    fun insertComposerAttachment(attachment: CodingInputAttachment) {
        if (draft.attachments.any { it.path.equals(attachment.path, ignoreCase = true) }) {
            attachmentSheetVisible = false
            return
        }

        draft.attachments = draft.attachments + attachment
        attachmentSheetVisible = false
    }

    fun removeComposerAttachment(attachment: CodingInputAttachment) {
        draft.attachments = draft.attachments.filterNot { it.path.equals(attachment.path, ignoreCase = true) }
    }

    fun startForkFromTurn(message: CodingMessage) {
        forkMessage = message
        forkTitleText = "${sessionTitle} 分叉"
    }

    fun runForkFromTurn(message: CodingMessage, title: String) {
        val turnId = message.turnId
        val submittedTitle = title.trim()
        if (turnId.isNullOrBlank() || submittedTitle.isBlank()) {
            return
        }

        if (!canOperate || operationInProgress) return
        operationInProgress = true
        operationErrorText = null
        scope.launch {
            val result = repository.forkSession(
                sessionId = sessionId,
                title = submittedTitle,
                turnId = turnId,
                switchToCreatedSession = true,
            )
            operationInProgress = false
            if (result.state != CodingSessionOperationState.Completed) {
                operationErrorText = threadOperationFailureText("分叉", result.errorCode ?: result.state.name.lowercase())
                return@launch
            }

            forkMessage = null
            onSessionsChanged()
            if (result.switchToCreatedSession && result.createdSession != null) {
                onOpenCreatedSession(result.createdSession)
            }
        }
    }

    fun scrollToMessageListBottom() {
        if (state.messages.isEmpty()) {
            return
        }

        if (!state.tailConnected) {
            // Only a loaded tail can be scrolled to; otherwise load the latest page, which scrolls once it arrives.
            controller.goToLatest()
            return
        }
        scope.launch {
            val latestIndex = CodingMessagePagingViewportRestore.resolveLazyListIndex(
                messages = state.messages,
                pagingSupported = state.pagingSupported,
                hasOlder = state.hasOlder,
                messageId = state.messages.last().id,
            ) ?: return@launch
            listState.scrollToEndOf(latestIndex, animate = true)
            controller.updateReaderAtBottom(true)
        }
    }

    val showScrollToBottomButton by remember(listState) {
        derivedStateOf {
            val layout = listState.layoutInfo
            shouldShowMessageListBottomButton(
                lastVisibleItemIndex = layout.visibleItemsInfo.lastOrNull()?.index,
                totalItems = layout.totalItemsCount,
                hiddenHeight = layout.visibleItemsInfo.lastOrNull()?.let(layout::heightBelowViewport) ?: 0,
                viewportHeight = layout.viewportSize.height,
            )
        }
    }

    LaunchedEffect(sessionId, state.loadState, state.messages.size) {
        if (!didInitialScroll && state.loadState == CodingLoadState.Loaded && state.messages.isNotEmpty()) {
            val savedId = draft.readingMessageId?.takeIf { id -> state.messages.any { it.id == id } }
            val latestIndex = CodingMessagePagingViewportRestore.resolveLazyListIndex(
                messages = state.messages,
                pagingSupported = state.pagingSupported,
                hasOlder = state.hasOlder,
                messageId = savedId ?: state.messages.last().id,
            ) ?: return@LaunchedEffect
            if (savedId != null) listState.scrollToItem(latestIndex, draft.readingOffset)
            else listState.scrollToEndOf(latestIndex, animate = false)
            didInitialScroll = true
        }
    }

    LaunchedEffect(sessionId, didInitialScroll, state.messages, state.tailConnected) {
        if (!didInitialScroll || state.messages.isEmpty()) return@LaunchedEffect
        val messageIds = state.messages.mapTo(mutableSetOf()) { it.id }
        var viewportHeight = listState.layoutInfo.viewportSize.height
        // Following new content ends without a new layout when the reader taps to stop it, so its end counts as well.
        snapshotFlow { listState.layoutInfo to consumedScrollToLatestGeneration }.collect { (layout) ->
            val lostHeight = viewportHeight - layout.viewportSize.height
            viewportHeight = layout.viewportSize.height
            val first = layout.visibleItemsInfo.firstOrNull { it.key in messageIds } ?: return@collect
            val messageId = first.key as String
            val atBottom = state.tailConnected && !listState.canScrollForward
            // Content that just grew the list is about to be scrolled to; the reader has not left the bottom.
            if (!atBottom && state.scrollToLatestGeneration > consumedScrollToLatestGeneration) return@collect
            // The keyboard and a longer draft take their room from below; a reader at the end stays at the end.
            if (!atBottom && lostHeight > 0 && draft.readingMessageId == null && !listState.isScrollInProgress) {
                listState.dispatchRawDelta(lostHeight.toFloat())
                return@collect
            }
            draft.readingMessageId = messageId.takeUnless { atBottom }
            draft.readingOffset = if (atBottom) 0 else (-first.offset).coerceAtLeast(0)
            controller.updateReadingAnchor(messageId)
            controller.updateReaderAtBottom(atBottom)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
    ) {
        CodingMessageList(
            state = state,
            simplifyMarkdown = simplifyMarkdown,
            listState = listState,
            actionsEnabled = !operationInProgress,
            supportsThreadOperations = mode.supportsThreadOperations && canOperate,
            canOperate = canOperate,
            onCopyMessage = { copyMessage(it) },
            onMessageMenu = { messagePendingAction = it },
            onForkFromTurn = { startForkFromTurn(it) },
            onReadFullMessage = ::openFullMessage,
            messageExpansion = draft.messageExpansion,
            onExpandedChange = draft::setMessageExpanded,
            returnFocusMessageId = returnFocusMessageId,
            onPagingFocusRestored = { id ->
                if (id == returnFocusMessageId) returnFocusMessageId = null
                controller.onPagingFocusRestored(id)
            },
            onLoadOlder = controller::loadOlder,
            onLoadNewer = controller::loadNewer,
            modifier = Modifier.weight(1f),
        )
        if (showScrollToBottomButton || state.hasNewMessagesAwayFromBottom) {
            val newMessages = state.hasNewMessagesAwayFromBottom
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = { scrollToMessageListBottom() },
                    // A loaded tail is scrolled to locally, so that works without a connection.
                    enabled = canOperate || state.tailConnected,
                    modifier = Modifier
                        .testTag("coding_message_list_bottom")
                        .semantics {
                            contentDescription = if (newMessages) "有新消息，转到底部" else "转到底部"
                            // Announce new messages that arrive while the reader is up in the history.
                            if (newMessages) liveRegion = LiveRegionMode.Polite
                        },
                ) {
                    Text(
                        text = if (newMessages) "↓ 有新消息" else "↓",
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
            }
        }
        if (state.needsRetryLatest) {
            TextButton(onClick = controller::retryGoToLatest, enabled = canOperate, modifier = Modifier.fillMaxWidth()) { Text("重试转到底部") }
        }
        state.turnNotice?.let { notice ->
            Text(
                text = notice.text,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        state.historyErrorText?.let { errorText ->
            Text(
                text = errorText,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        (state.composerStatusText ?: if (draft.uncertainSend && !state.sending) UncertainSendStatusText else null)?.let { statusText ->
            Text(
                text = statusText,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        pendingAction()
        CodingComposer(
            state = composerState,
            enterSends = enterSends,
            attachments = draft.attachments,
            onTextChange = {
                draft.text = it
            },
            onSend = { submittedText, attachments ->
                // The draft's submission carries the message's operation ID across rotation and restarts.
                val prepare = !controller.state.value.generating
                var queued = false
                controller.sendDraft(
                    draft, submittedText, attachments,
                    onPreparing = { if (prepare || !trackingRequested) trackTask() },
                    onQueued = {
                        queued = true
                        RemoteTaskForegroundService.updateTracking(context, sessionId, mode, deviceId, selectionGeneration,
                            stopped = false, queued = true)
                    },
                    onUnconfirmed = { dispatched ->
                        if (prepare) {
                            trackingRequested = false
                            RemoteTaskForegroundService.updateTracking(context, sessionId, mode, deviceId, selectionGeneration, stopped = !dispatched)
                        }
                    },
                    onRejected = {
                        if (prepare && !controller.state.value.generating) {
                            trackingRequested = false
                            RemoteTaskForegroundService.updateTracking(context, sessionId, mode, deviceId, selectionGeneration, stopped = true)
                        }
                    },
                    onAccepted = {
                        // The service may have taken the previous reply for this turn's and stopped before it began.
                        if (controller.state.value.generating) trackTask(queued)
                        draft.clearAccepted(submittedText, attachments)
                        onMessageSent()
                    },
                )
                onSubmissionStarted()
            },
            onStop = {
                controller.stopGeneration {
                    trackingRequested = false
                    RemoteTaskForegroundService.updateTracking(context, sessionId, mode, deviceId, selectionGeneration, stopped = true)
                }
            },
            onAttachmentClick = {
                attachmentSheetVisible = true
            },
            onRemoveAttachment = { removeComposerAttachment(it) },
        )
    }

    LaunchedEffect(canOperate) { if (!canOperate) attachmentSheetVisible = false }
    if (attachmentSheetVisible && canOperate) {
        CodingAttachmentSheet(
            sessionId = sessionId,
            repository = repository,
            insertedAttachments = draft.attachments,
            onDismiss = { attachmentSheetVisible = false },
            onInsertAttachment = { insertComposerAttachment(it) },
        )
    }

    messagePendingAction?.let { message ->
        TitledAlertDialog(
            title = "消息操作", showHeading = false,
            onDismissRequest = {
                if (!operationInProgress) {
                    returnFocusMessageId = message.id
                    messagePendingAction = null
                }
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (message.contentTruncated && message.contentVersion != null) {
                        TextButton(onClick = { messagePendingAction = null; openFullMessage(message) }, enabled = canOperate) { Text("查看完整消息") }
                    }
                    if (message.actions.copy) {
                        TextButton(
                            onClick = {
                                messagePendingAction = null
                                returnFocusMessageId = message.id
                                copyMessage(message)
                            },
                            enabled = !operationInProgress,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("复制")
                        }
                    }
                    if (mode.supportsThreadOperations && message.actions.forkFromTurn && !message.turnId.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                messagePendingAction = null
                                startForkFromTurn(message)
                            },
                            enabled = canOperate && !operationInProgress,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("从本轮分叉")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { messagePendingAction = null; returnFocusMessageId = message.id },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    forkMessage?.let { message ->
        val titleValid = forkTitleText.trim().isNotEmpty()
        TitledAlertDialog(
            onDismissRequest = {
                if (!operationInProgress) {
                    forkMessage = null
                    operationErrorText = null
                    returnFocusMessageId = message.id
                }
            },
            title = "从本轮分叉",
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(turnTrimSummaryText(message.turnIndex, message.operationPreview.trimTurnsAfterTurn, "分叉"))
                    OutlinedTextField(
                        value = forkTitleText,
                        onValueChange = { forkTitleText = it },
                        label = { Text("标题") },
                        enabled = !operationInProgress,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    operationErrorText?.let { CodingErrorPanel(it) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { runForkFromTurn(message, forkTitleText) },
                    enabled = canOperate && !operationInProgress && titleValid,
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { forkMessage = null; operationErrorText = null; returnFocusMessageId = message.id },
                    enabled = !operationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

}

@Composable
internal fun ThreadOperationErrorDialog(text: String, onDismiss: () -> Unit) {
    TitledAlertDialog(
        onDismissRequest = onDismiss,
        title = "操作失败",
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("确定")
            }
        },
    )
}

@Composable
fun CodingSessionSettingsPage(
    sessionId: String,
    sessionTitle: String,
    repository: CodingRemoteRepository,
    onSaved: () -> Unit,
    contentPadding: PaddingValues,
    onToolbarSave: (((() -> Unit)?) -> Unit)? = null,
    canOperate: Boolean = true,
) {
    var result by remember(sessionId) {
        mutableStateOf(CodingSessionSettingsResult(CodingSessionSettingsState.Unavailable))
    }
    var loading by remember(sessionId) { mutableStateOf(false) }
    var saving by remember(sessionId) { mutableStateOf(false) }
    var statusText by remember(sessionId) { mutableStateOf<String?>(null) }
    var selectedModelId by remember(sessionId) { mutableStateOf<String?>(null) }
    var selectedReasoningEffort by remember(sessionId) { mutableStateOf<String?>(null) }
    var selectedApprovalMode by remember(sessionId) { mutableStateOf<CodingApprovalMode?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reloadSettings() {
        loading = true
        result = repository.loadSessionSettings(sessionId)
        result.settings?.let { settings ->
            selectedModelId = settings.modelId
            selectedReasoningEffort = settings.reasoningEffort
            selectedApprovalMode = settings.approvalMode
        }
        loading = false
    }

    fun saveSettings() {
        if (!canOperate || saving || loading) return
        saving = true
        statusText = null
        scope.launch {
            val updateResult = repository.updateSessionSettings(
                CodingSessionSettingsUpdate(
                    sessionId = sessionId,
                    modelId = selectedModelId,
                    reasoningEffort = selectedReasoningEffort,
                    approvalMode = selectedApprovalMode,
                ),
            )
            saving = false
            if (updateResult.state == CodingSessionSettingsUpdateState.Completed) {
                statusText = null
                onSaved()
            } else {
                statusText = "会话设置保存失败：${remoteErrorText(updateResult.errorCode)}"
            }
        }
    }

    LaunchedEffect(sessionId, repository, canOperate) {
        if (canOperate && result.settings == null) reloadSettings()
        else loading = false
    }

    val settings = result.settings
    val selectedModel = settings?.availableModels?.firstOrNull { it.modelId == selectedModelId }
    val reasoningOptions = selectedModel?.reasoningEfforts.orEmpty()

    val dirty = settings != null && (selectedModelId != settings.modelId ||
        selectedReasoningEffort != settings.reasoningEffort || selectedApprovalMode != settings.approvalMode)
    val latestSave by androidx.compose.runtime.rememberUpdatedState { saveSettings() }
    DisposableEffect(dirty, loading, saving, canOperate, sessionId) {
        onToolbarSave?.invoke(if (dirty && canOperate && !loading && !saving) ({ latestSave() }) else null)
        onDispose { onToolbarSave?.invoke(null) }
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            CodingInfoPanel(
                title = sessionTitle,
                body = "仅对当前会话生效",
            )
        }
        when {
            !canOperate -> item { CodingInfoPanel("目标尚未连接", "连接后可保存会话设置。") }
            loading -> item { CodingLoadingPanel("正在加载会话设置。") }
            result.state == CodingSessionSettingsState.Error -> item {
                CodingErrorPanel("会话设置加载失败：${remoteErrorText(result.errorCode)}")
            }
            statusText != null -> item {
                if (saving) CodingLoadingPanel(statusText!!) else CodingErrorPanel(statusText!!)
            }
            settings == null -> item { CodingEmptyPanel("会话设置尚未返回。") }
        }

        if (settings != null) {
            item {
                AppSettingsHeading("模型")
            }
            item {
                AppSettingsGroup {
                    SettingsChoiceRow(
                        title = "跟随默认",
                        body = settings.defaultModelId ?: "未返回",
                        selected = selectedModelId == null,
                        enabled = !saving,
                        onClick = {
                            selectedModelId = null
                            selectedReasoningEffort = null
                        },
                    )
                    settings.availableModels.forEach { model ->
                        AppSettingsGroupDivider()
                        SettingsChoiceRow(
                            title = model.displayName,
                            body = "",
                            selected = selectedModelId == model.modelId,
                            enabled = !saving,
                            onClick = {
                                selectedModelId = model.modelId
                                selectedReasoningEffort = selectedReasoningEffort
                                    ?.takeIf { model.reasoningEfforts.contains(it) }
                                    ?: model.defaultReasoningEffort
                                        ?.takeIf { model.reasoningEfforts.contains(it) }
                                    ?: model.reasoningEfforts.firstOrNull()
                            },
                        )
                    }
                }
            }

            item {
                AppSettingsHeading("推理强度")
            }
            if (selectedModelId == null) {
                item {
                    AppSettingsGroup {
                        SettingsChoiceRow(
                            title = "跟随默认",
                            body = reasoningEffortDisplayName(settings.defaultReasoningEffort),
                            selected = true,
                            enabled = !saving,
                            onClick = { selectedReasoningEffort = null },
                        )
                    }
                }
            } else if (reasoningOptions.isEmpty()) {
                item {
                    CodingInfoPanel(
                        title = "推理强度",
                        body = "当前模型不支持单独设置推理强度。",
                    )
                }
            } else {
                item {
                    AppSettingsGroup {
                        SettingsChoiceRow(
                            title = "跟随模型默认",
                            body = reasoningEffortDisplayName(selectedModel?.defaultReasoningEffort),
                            selected = selectedReasoningEffort == null,
                            enabled = !saving,
                            onClick = { selectedReasoningEffort = null },
                        )
                        reasoningOptions.forEach { effort ->
                            AppSettingsGroupDivider()
                            SettingsChoiceRow(
                                title = reasoningEffortDisplayName(effort),
                                body = "",
                                selected = selectedReasoningEffort == effort,
                                enabled = !saving,
                                onClick = { selectedReasoningEffort = effort },
                            )
                        }
                    }
                }
            }

            item {
                AppSettingsHeading("权限")
            }
            item {
                AppSettingsGroup {
                    SettingsChoiceRow(
                        title = "跟随默认",
                        body = settings.defaultApprovalMode?.displayName() ?: "未返回",
                        selected = selectedApprovalMode == null,
                        enabled = !saving,
                        onClick = { selectedApprovalMode = null },
                    )
                    CodingApprovalMode.entries.forEach { mode ->
                        AppSettingsGroupDivider()
                        SettingsChoiceRow(
                            title = mode.displayName(),
                            body = "",
                            selected = selectedApprovalMode == mode,
                            enabled = !saving,
                            onClick = { selectedApprovalMode = mode },
                        )
                    }
                }
            }

            if (onToolbarSave == null && dirty) item {
                NativeAccessibleButton(
                    text = "保存",
                    testTag = "coding_session_settings_save",
                    restoreFocus = false,
                    onFocusRestored = {},
                    onClick = { saveSettings() },
                    enabled = canOperate && !saving && !loading,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun DeleteLocalHistoryRow(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "同时删除本地历史记录" }
            .checkboxRow(checked, enabled, onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Text(
            text = "同时删除本地历史记录",
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun SettingsChoiceRow(
    title: String,
    body: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    NativeAccessibleActionRow(
        title = title,
        body = body,
        testTag = "coding_session_setting_${title.hashCode()}_${body.hashCode()}",
        restoreFocus = false,
        onFocusRestored = {},
        onClick = {
            if (enabled) {
                onClick()
            }
        },
        accessibilityActions = emptyList(),
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        contentDescription = listOf(title, body)
            .filter(String::isNotBlank)
            .joinToString("，"),
        selected = selected,
    )
}

@Composable
private fun CodingMessageList(
    state: CodingConversationState,
    simplifyMarkdown: Boolean,
    listState: LazyListState,
    actionsEnabled: Boolean,
    supportsThreadOperations: Boolean,
    canOperate: Boolean,
    onCopyMessage: (CodingMessage) -> Unit,
    onMessageMenu: (CodingMessage) -> Unit,
    onForkFromTurn: (CodingMessage) -> Unit,
    onReadFullMessage: (CodingMessage) -> Unit,
    messageExpansion: Map<String, Boolean>,
    onExpandedChange: (String, Boolean) -> Unit,
    returnFocusMessageId: String?,
    onPagingFocusRestored: (String) -> Unit,
    onLoadOlder: (CodingPagingViewportAnchor?) -> Unit,
    onLoadNewer: (CodingPagingViewportAnchor?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            state.loading && state.messages.isEmpty() -> item(key = "message_loading") {
                CodingLoadingPanel("正在加载消息")
            }

            state.errorCode != null && state.messages.isEmpty() -> item(key = "message_error") {
                CodingErrorPanel(
                    if (state.loadState == CodingLoadState.Error) {
                        "消息加载失败：${remoteErrorText(state.errorCode)}"
                    } else {
                        "消息操作失败：${remoteErrorText(state.errorCode)}"
                    },
                )
            }

            state.loadState == CodingLoadState.Loaded && state.messages.isEmpty() -> item(key = "message_empty") {
                CodingEmptyPanel("还没有消息")
            }

            state.loadState == CodingLoadState.Unavailable -> item(key = "message_unavailable") {
                CodingInfoPanel(
                    title = "消息暂不可用",
                    body = "连接设备后可查看此会话的消息。",
                )
            }
        }

        if (state.pagingSupported && state.hasOlder) {
            item(key = "message_load_older") {
                TextButton(
                    onClick = {
                        onLoadOlder(
                            state.messages.firstOrNull()?.let { message ->
                                CodingPagingViewportAnchor(
                                    messageId = message.id,
                                    scrollOffset = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == message.id }
                                        ?.offset
                                        ?: 0,
                                )
                            },
                        )
                    },
                    enabled = canOperate && !state.loading && !state.sending,
                ) { Text("加载更早消息") }
            }
        }

        items(state.messages, key = { it.id }) { message ->
            CodingMessageActionRow(
                message = message,
                simplifyMarkdown = simplifyMarkdown,
                actionsEnabled = actionsEnabled,
                supportsThreadOperations = supportsThreadOperations,
                canOperate = canOperate,
                onCopyMessage = onCopyMessage,
                onMessageMenu = onMessageMenu,
                onForkFromTurn = onForkFromTurn,
                onReadFullMessage = onReadFullMessage,
                expanded = messageExpansion[message.id] ?: (message.id == state.latestAssistantMessageId),
                onExpandedChange = { onExpandedChange(message.id, it) },
                restoreFocus = (returnFocusMessageId ?: state.restoreFocusMessageId) == message.id,
                restoreFocusGeneration = state.restoreFocusGeneration,
                onFocusRestored = { onPagingFocusRestored(message.id) },
            )
        }

        if (state.pagingSupported && state.hasNewer) {
            item(key = "message_load_newer") {
                TextButton(
                    onClick = {
                        onLoadNewer(
                            state.messages.lastOrNull()?.let { message ->
                                CodingPagingViewportAnchor(
                                    messageId = message.id,
                                    scrollOffset = listState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == message.id }
                                        ?.offset
                                        ?: 0,
                                )
                            },
                        )
                    },
                    enabled = canOperate && !state.loading && !state.sending,
                ) { Text("加载更新消息") }
            }
        }
    }
}

@Composable
private fun CodingMessageActionRow(
    message: CodingMessage,
    simplifyMarkdown: Boolean,
    actionsEnabled: Boolean,
    canOperate: Boolean,
    supportsThreadOperations: Boolean,
    onCopyMessage: (CodingMessage) -> Unit,
    onMessageMenu: (CodingMessage) -> Unit,
    onForkFromTurn: (CodingMessage) -> Unit,
    onReadFullMessage: (CodingMessage) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    restoreFocus: Boolean,
    restoreFocusGeneration: Long,
    onFocusRestored: () -> Unit,
) {
    val visible = remember(message, simplifyMarkdown) {
        val body = ReadableMarkdown.display(message.content, message.role == CodingMessageRole.Assistant, simplifyMarkdown)
        if (body == message.content) message else message.copy(content = body)
    }
    val collapsible = visible.isCollapsible()
    val accessibleText = visible.accessibilityText()
    // A truncated message says so on the bubble; its accessible text already says it.
    val expansionLabel = listOfNotNull(
        TruncatedMessageNoticeText.takeIf { message.contentTruncated },
        if (collapsible) messageExpansionLabel(expanded) else null,
    ).joinToString("，").ifEmpty { null }
    val messageActions = if (actionsEnabled) buildMessageAccessibilityActions(
        message, supportsThreadOperations, canOperate, onCopyMessage, onForkFromTurn, onReadFullMessage,
    ) else emptyList()
    val colorScheme = MaterialTheme.colorScheme
    // What was asked and answered stands out; tool and system messages stay in the background.
    val conversation = message.role == CodingMessageRole.User || message.role == CodingMessageRole.Assistant
    val containerColor = when (message.role) {
        CodingMessageRole.User -> colorScheme.primaryContainer
        CodingMessageRole.Assistant -> colorScheme.surface
        CodingMessageRole.System,
        CodingMessageRole.Tool,
        CodingMessageRole.Unknown,
        -> colorScheme.surfaceContainer
    }
    val titleColor = if (message.role == CodingMessageRole.User) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariant
    val bodyColor = when (message.role) {
        CodingMessageRole.User -> colorScheme.onPrimaryContainer
        CodingMessageRole.Assistant -> colorScheme.onSurface
        CodingMessageRole.System,
        CodingMessageRole.Tool,
        CodingMessageRole.Unknown,
        -> colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.padding(start = if (message.role == CodingMessageRole.User) 28.dp else 0.dp),
        color = containerColor,
        contentColor = bodyColor,
        shape = MaterialTheme.shapes.medium,
    ) {
        NativeAccessibleActionRow(
            title = message.role.displayName(),
            body = visible.content,
            testTag = "coding_message_${message.id}",
            restoreFocus = restoreFocus,
            restoreFocusGeneration = restoreFocusGeneration,
            onFocusRestored = onFocusRestored,
            onClick = if (collapsible) {
                { onExpandedChange(!expanded) }
            } else {
                null
            },
            onLongClick = if (messageActions.isNotEmpty()) {
                { onMessageMenu(message) }
            } else {
                null
            },
            accessibilityActions = messageActions,
            modifier = Modifier.fillMaxWidth(),
            contentDescription = accessibleText,
            bodyMaxLines = if (collapsible && !expanded) message.collapsedMaxLines() else null,
            footerText = expansionLabel,
            titleTextColor = titleColor,
            bodyTextColor = bodyColor,
            footerTextColor = titleColor,
            titleTextSize = if (conversation) 14 else 12,
            bodyTextSize = if (conversation) 16 else 14,
        )
    }
}

private fun buildMessageAccessibilityActions(
    message: CodingMessage,
    supportsThreadOperations: Boolean,
    canOperate: Boolean,
    onCopyMessage: (CodingMessage) -> Unit,
    onForkFromTurn: (CodingMessage) -> Unit,
    onReadFullMessage: (CodingMessage) -> Unit,
): List<NativeAccessibleAction> {
    return buildList {
        if (message.actions.copy) {
            add(
                NativeAccessibleAction(
                    id = R.id.accessibility_action_copy_message,
                    label = "复制",
                    onAction = {
                        onCopyMessage(message)
                        true
                    },
                ),
            )
        }
        if (canOperate && message.contentTruncated && message.contentVersion != null) {
            add(
                NativeAccessibleAction(
                    id = R.id.accessibility_action_read_full_message,
                    label = "查看完整消息",
                    onAction = { onReadFullMessage(message); true },
                ),
            )
        }
        if (supportsThreadOperations && message.actions.forkFromTurn && !message.turnId.isNullOrBlank()) {
            add(
                NativeAccessibleAction(
                    id = R.id.accessibility_action_fork_from_turn,
                    label = "从本轮分叉",
                    onAction = {
                        onForkFromTurn(message)
                        true
                    },
                ),
            )
        }
    }
}

@Composable
private fun CodingWorkspaceRow(
    workspace: CodingWorkspace,
    restoreFocus: Boolean,
    restoreFocusGeneration: Long,
    onFocusRestored: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    enabled: Boolean,
    actionsEnabled: Boolean,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    NativeAccessibleActionRow(
        title = workspace.name,
        body = workspace.path.ifBlank { "路径未返回" },
        testTag = "coding_workspace_${workspace.id}",
        restoreFocus = restoreFocus,
        restoreFocusGeneration = restoreFocusGeneration,
        onFocusRestored = onFocusRestored,
        onClick = onClick,
        onLongClick = onLongClick.takeIf { actionsEnabled },
        enabled = enabled,
        accessibilityActions = if (actionsEnabled) {
            listOf(
                NativeAccessibleAction(
                    id = R.id.accessibility_action_archive_workspace,
                    label = "归档",
                    onAction = {
                        onArchive()
                        true
                    },
                ),
                NativeAccessibleAction(
                    id = R.id.accessibility_action_delete_workspace,
                    label = "删除",
                    onAction = {
                        onDelete()
                        true
                    },
                ),
            )
        } else {
            emptyList()
        },
        modifier = Modifier.fillMaxWidth(),
        contentDescription = "${workspace.name}，${workspace.path.ifBlank { "路径未返回" }}",
    )
}

@Composable
private fun CodingSessionRow(
    session: CodingSession,
    metadata: String,
    pending: Boolean,
    restoreFocus: Boolean,
    restoreFocusGeneration: Long,
    onFocusRestored: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onStatistics: () -> Unit,
    onGoal: () -> Unit,
    enabled: Boolean,
    actionsEnabled: Boolean,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onOpenSubAgents: () -> Unit,
    supportsSubAgents: Boolean = true,
) {
    NativeAccessibleActionRow(
        title = session.title,
        body = metadata,
        testTag = "coding_session_${session.id}",
        restoreFocus = restoreFocus,
        restoreFocusGeneration = restoreFocusGeneration,
        onFocusRestored = onFocusRestored,
        onClick = onClick,
        onLongClick = onLongClick.takeIf { actionsEnabled },
        enabled = enabled,
        accessibilityActions = if (actionsEnabled) {
            buildList {
                add(NativeAccessibleAction(R.id.accessibility_action_session_statistics, "统计") { onStatistics(); true })
                add(NativeAccessibleAction(R.id.accessibility_action_session_goal, "目标") { onGoal(); true })
                add(
                    NativeAccessibleAction(
                        id = R.id.accessibility_action_rename_session,
                        label = "重命名",
                        onAction = {
                            onRename()
                            true
                        },
                    ),
                )
                if (supportsSubAgents && session.subAgentCount > 0) {
                    add(
                        NativeAccessibleAction(
                            id = R.id.accessibility_action_open_subagents,
                            label = "子代理",
                            onAction = {
                                onOpenSubAgents()
                                true
                            },
                        ),
                    )
                }
                add(
                    NativeAccessibleAction(
                        id = R.id.accessibility_action_archive_session,
                        label = "归档",
                        onAction = {
                            onArchive()
                            true
                        },
                    ),
                )
                add(
                    NativeAccessibleAction(
                        id = R.id.accessibility_action_delete_session,
                        label = "删除",
                        onAction = {
                            onDelete()
                            true
                        },
                    ),
                )
            }
        } else {
            emptyList()
        },
        modifier = Modifier.fillMaxWidth(),
        contentDescription = session.rowAccessibilityText(metadata, pending),
        footerText = PendingSessionText.takeIf { pending },
    )
}

/** Position of a session's row in the list: every group that starts at or before it adds a heading. */
private fun sessionListIndex(groups: List<Pair<SessionDateGroup, List<CodingSession>>>, sessionId: String): Int? {
    // The project panel, the status and the search field come first.
    var index = 3
    groups.forEach { (_, sessions) ->
        val row = sessions.indexOfFirst { it.id == sessionId }
        if (row >= 0) return index + 1 + row
        index += 1 + sessions.size
    }
    return null
}

@Composable
private fun SessionSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text("搜索会话") },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (query.isEmpty()) null else ({
            IconButton(onClick = { onQueryChange("") }) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "清空搜索")
            }
        }),
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // Matches are already shown while typing, so the key only puts the keyboard away.
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .testTag("coding_session_search"),
    )
}

/** The quickest way back into work, so it stands apart from the project list below it. */
@Composable
private fun ContinueSessionCard(title: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .semantics { role = Role.Button },
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_history), contentDescription = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("继续上次会话", style = MaterialTheme.typography.titleMedium)
                Text(title, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** How far an item reaches below the visible part of the list, in pixels. */
private fun LazyListLayoutInfo.heightBelowViewport(item: LazyListItemInfo): Int =
    (item.offset + item.size + afterContentPadding - viewportEndOffset).coerceAtLeast(0)

/** Stops at the end of the last item rather than at its top: an unfolded reply can be taller than the screen. */
private suspend fun LazyListState.scrollToEndOf(index: Int, animate: Boolean) {
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) {
        if (animate) animateScrollToItem(index) else scrollToItem(index)
    }
    // Let content that just arrived be laid out before measuring how much of it is below the screen.
    withFrameNanos { }
    val hidden = layoutInfo.visibleItemsInfo.lastOrNull { it.index == index }?.let(layoutInfo::heightBelowViewport) ?: 0
    if (animate && hidden > 0) animateScrollBy(hidden.toFloat())
    while (canScrollForward && scrollBy(layoutInfo.viewportSize.height.toFloat()) > 0f) Unit
}

@Composable
private fun CodingInfoPanel(
    title: String,
    body: String?,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        tonalElevation = 2.dp,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!body.isNullOrBlank()) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CodingLoadingPanel(text: String) {
    CodingStatePanel(
        text = text,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        loading = true,
    )
}

@Composable
private fun CodingErrorPanel(text: String) {
    CodingStatePanel(
        text = text,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
}

@Composable
private fun CodingEmptyPanel(
    text: String,
    restoreFocus: Boolean = false,
    restoreFocusGeneration: Long? = null,
    onFocusRestored: () -> Unit = {},
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        NativeAccessibleActionRow(
            title = text,
            body = "",
            testTag = "coding_empty_state",
            restoreFocus = restoreFocus,
            restoreFocusGeneration = restoreFocusGeneration,
            onFocusRestored = onFocusRestored,
            onClick = null,
            modifier = Modifier.fillMaxWidth(),
            contentDescription = text,
        )
    }
}

@Composable
private fun CodingStatePanel(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    loading: Boolean = false,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = color,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
