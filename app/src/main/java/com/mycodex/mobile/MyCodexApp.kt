package com.mycodex.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.ui.semantics.contentDescription
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import com.mycodex.mobile.cloud.CloudError
import com.mycodex.mobile.cloud.CloudTarget
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import com.mycodex.mobile.devices.retryConnectionUntilDone
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mycodex.mobile.cloud.CloudPeer
import com.mycodex.mobile.cloud.reviewInvitations
import com.mycodex.mobile.cloud.CloudNotice
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mycodex.mobile.account.ModelProvidersPage
import com.mycodex.mobile.account.ModelProvidersViewModel
import com.mycodex.mobile.account.UserCenterPage
import com.mycodex.mobile.account.UserCenterRepository
import com.mycodex.mobile.coding.CodingDraftViewModel
import com.mycodex.mobile.coding.CodingMessageListPage
import com.mycodex.mobile.coding.CodingMessage
import com.mycodex.mobile.coding.CodingRemoteMode
import com.mycodex.mobile.coding.CodingRemoteRepository
import com.mycodex.mobile.coding.CodingSession
import com.mycodex.mobile.coding.CodingSessionCreateState
import com.mycodex.mobile.coding.CodingSessionOperationState
import com.mycodex.mobile.coding.CodingSessionSettingsPage
import com.mycodex.mobile.coding.CodingSessionSettingsState
import com.mycodex.mobile.coding.CodingSessionSettingsUpdate
import com.mycodex.mobile.coding.CodingSessionSettingsUpdateState
import com.mycodex.mobile.coding.CodingSessionListPage
import com.mycodex.mobile.coding.CodingWorkspace
import com.mycodex.mobile.coding.CodingWorkspaceListPage
import com.mycodex.mobile.coding.OfficeSessionRootPage
import com.mycodex.mobile.coding.RemoteApprovalController
import com.mycodex.mobile.coding.RemoteApprovalDialog
import com.mycodex.mobile.coding.RemoteApprovalUiState
import com.mycodex.mobile.coding.RemotePlanExecutionController
import com.mycodex.mobile.coding.RemotePlanExecutionDialog
import com.mycodex.mobile.coding.RemotePlanExecutionUiState
import com.mycodex.mobile.coding.RemoteToolInputController
import com.mycodex.mobile.coding.RemoteToolInputDialog
import com.mycodex.mobile.coding.RemoteToolInputUiState
import com.mycodex.mobile.coding.ThreadOperationErrorDialog
import com.mycodex.mobile.coding.SessionActivitiesDialog
import com.mycodex.mobile.coding.copyAllMessagesText
import com.mycodex.mobile.coding.remoteWriteErrorText
import com.mycodex.mobile.coding.threadOperationFailureText
import com.mycodex.mobile.cloud.CloudDirectoryPage
import com.mycodex.mobile.cloud.accountFormTitle
import com.mycodex.mobile.devices.DevicePreferencesStore
import com.mycodex.mobile.devices.DeviceStoreSnapshot
import com.mycodex.mobile.devices.ManagedDevice
import com.mycodex.mobile.diagnostics.MobileDiagnostics
import com.mycodex.mobile.settings.WindowsCustomApprovalSettingsPage
import com.mycodex.mobile.settings.defaultsUpdate
import com.mycodex.mobile.settings.customApprovalUpdate
import com.mycodex.mobile.settings.officialUpdate
import com.mycodex.mobile.settings.WindowsDefaultsSettingsPage
import com.mycodex.mobile.settings.WindowsOfficialSettingsPage
import com.mycodex.mobile.settings.WindowsSettingsFocusTarget
import com.mycodex.mobile.settings.WindowsSettingsRepository
import com.mycodex.mobile.settings.WindowsSettingsRootPage
import com.mycodex.mobile.settings.WindowsSettingsViewModel
import com.mycodex.mobile.ui.theme.MyCodexTheme
import com.mycodex.mobile.ui.theme.ThemeMode
import com.mycodex.mobile.updates.UpdatePromptDialog
import com.mycodex.mobile.updates.UpdateToastHost
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MyCodexApp(
    themeMode: ThemeMode,
    onThemeModeSelected: (ThemeMode) -> Boolean,
    themeFocusRequest: ThemeFocusRequest? = null,
    onThemeFocusRestored: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val application = context.applicationContext as MyCodexApplication
    val directory = application.cloudDirectory
    val identity by directory.sessions.identity.collectAsState()
    val account = identity?.accountId
    val membershipNotice by directory.sessions.membershipNotice.collectAsState()
    val signedIn = account != null
    val storageUnavailable by directory.sessions.storageUnavailable.collectAsState()
    if (storageUnavailable) {
        var signInAgain by rememberSaveable { mutableStateOf(false) }
        var purpose by rememberSaveable { mutableStateOf("login") }
        val scope = rememberCoroutineScope()
        Column(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MyCodexTopBar(if (signInAgain) accountFormTitle(purpose, false) else "读取 MyCodex 账号",
                onBack = if (signInAgain) ({ back?.onBackPressed(); Unit }) else null)
            if (signInAgain) {
                com.mycodex.mobile.cloud.CloudAccountPage(directory, false, PaddingValues(0.dp),
                    purpose, { purpose = it }, onContinue = {}, onLogout = {}, onBack = { signInAgain = false })
            } else {
                Text("暂时无法读取本机登录信息。解锁手机后可以重试，已保存的目标和草稿会保留。", Modifier.padding(16.dp))
                TextButton(onClick = { scope.launch(Dispatchers.IO) { directory.sessions.reloadIdentity() } }) { Text("重新读取") }
                TextButton(onClick = { signInAgain = true }) { Text("重新登录") }
            }
        }
        return
    }
    val pendingNotice by application.cloudNotices.open.collectAsState()
    val notificationSounds = remember(application) { application.notificationSounds }
    val updateController = remember(application) { application.androidUpdates }
    val updateState by updateController.state.collectAsState()
    var notificationSoundSettings by remember {
        mutableStateOf(notificationSounds.currentSettings())
    }
    val codingTransient: CodingDraftViewModel = viewModel(key = "coding_transient:coding") {
        CodingDraftViewModel()
    }
    val officeTransient: CodingDraftViewModel = viewModel(key = "coding_transient:office") {
        CodingDraftViewModel()
    }
    val navigation: AppNavigationViewModel = viewModel(key = "app_navigation")
    val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val deviceStore = remember(context) { DevicePreferencesStore(context) }
    var deviceSnapshot by remember { mutableStateOf(deviceStore.load()) }
    var selectedRoute by navigation::selectedRoute
    var activeScreen by navigation::activeScreen
    var diagnosticsShareStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var codingWorkspaceId by navigation::codingWorkspaceId
    var codingWorkspaceTitle by navigation::codingWorkspaceTitle
    var codingSessionId by navigation::codingSessionId
    var codingSessionTitle by navigation::codingSessionTitle
    var codingChatMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var codingSessionCreateInProgress by remember { mutableStateOf(false) }
    var codingSessionCreateStatusText by rememberSaveable { mutableStateOf<String?>(null) }
    var codingSessionCreateDialogVisible by rememberSaveable { mutableStateOf(false) }
    var codingSessionListReloadToken by rememberSaveable { mutableStateOf(0) }
    var codingChatMessages by remember { mutableStateOf<List<CodingMessage>>(emptyList()) }
    var codingThreadOperationInProgress by remember { mutableStateOf(false) }
    var codingPlanModeEnabled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var codingPlanModeToggleInProgress by remember { mutableStateOf(false) }
    var codingThreadOperationErrorText by remember { mutableStateOf<String?>(null) }
    var codingFullForkDialogVisible by rememberSaveable { mutableStateOf(false) }
    var codingCompactDialogVisible by rememberSaveable { mutableStateOf(false) }
    var officeWorkspaceId by navigation::officeWorkspaceId
    var officeWorkspaceTitle by navigation::officeWorkspaceTitle
    var officeSessionId by navigation::officeSessionId
    var officeSessionTitle by navigation::officeSessionTitle
    var officeChatMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var officeSessionCreateInProgress by remember { mutableStateOf(false) }
    var officeSessionCreateStatusText by rememberSaveable { mutableStateOf<String?>(null) }
    var officeSessionCreateDialogVisible by rememberSaveable { mutableStateOf(false) }
    var officeSessionListReloadToken by rememberSaveable { mutableStateOf(0) }
    var officeChatMessages by remember { mutableStateOf<List<CodingMessage>>(emptyList()) }
    var officeOperationInProgress by remember { mutableStateOf(false) }
    var officePlanModeEnabled by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var officePlanModeToggleInProgress by remember { mutableStateOf(false) }
    var mainRestoreFocusTarget by navigation::mainRestoreFocusTarget
    var codingRestoreFocusTarget by navigation::codingRestoreFocusTarget
    var officeRestoreFocusTarget by navigation::officeRestoreFocusTarget
    var windowsSettingsRestoreFocusTarget by navigation::windowsSettingsRestoreFocusTarget
    val profileListState = key(account) { rememberLazyListState() }
    val codingWorkspaceListState = rememberLazyListState()
    val codingSessionListState = rememberLazyListState()
    val officeSessionListState = rememberLazyListState()
    var foregroundResumeCount by remember { mutableStateOf(0) }
    var foregroundRefreshToken by remember { mutableStateOf(0) }
    val selectedDestination = MainTabDestination.entries.firstOrNull { it.route == selectedRoute }
        ?: MainTabDestination.Coding
    val selectionState by application.deviceSelection.state.collectAsState()
    val workspaceStateStore = remember { DeviceWorkspaceStateStore(context) }
    val currentDevice = remember(deviceSnapshot, account, identity?.deviceId) {
        deviceSnapshot.currentDevice()?.takeIf { it.tenantId == account && directory.owns(it.binding) }
    }
    val codingConnectionManager = remember(currentDevice, selectionState.generation, selectionState.switching) {
        application.relayConnection(currentDevice)
    }
    val secureConnected by codingConnectionManager?.connectionEstablished?.collectAsState()
        ?: remember { mutableStateOf(false) }
    val wakingComputer by directory.waking.collectAsState()
    val deviceUiState = selectionState.copy(
        connected = selectionState.connected && secureConnected,
        statusText = if (wakingComputer != null) "正在打开电脑上的 MyCodex，通常十几秒，刚在电脑上退出时会久一些…" else if (selectionState.switching) selectionState.statusText else membershipNotice ?: selectionState.statusText,
    )
    val codingRepository = remember(codingConnectionManager) {
        CodingRemoteRepository(codingConnectionManager)
    }
    val officeRepository = remember(codingConnectionManager) {
        CodingRemoteRepository(codingConnectionManager, mode = CodingRemoteMode.Office)
    }
    val userCenterRepository = remember(codingConnectionManager) {
        UserCenterRepository(codingConnectionManager)
    }
    val modelProvidersViewModel: ModelProvidersViewModel = viewModel(key = "model_providers") { ModelProvidersViewModel() }
    val modelProvidersController = remember(codingConnectionManager) { modelProvidersViewModel.controller(codingConnectionManager) }
    var providersSupported by remember(codingConnectionManager) { mutableStateOf(false) }
    // Asked again after each reconnect: the computer may have been updated. No answer keeps the last one and asks again.
    LaunchedEffect(modelProvidersController, secureConnected) {
        if (!secureConnected) return@LaunchedEffect
        var answer = modelProvidersController.repository.supported()
        while (answer == null) {
            delay(30_000L)
            answer = modelProvidersController.repository.supported()
        }
        providersSupported = answer
    }
    val appScope = key(account) { rememberCoroutineScope() }
    val remoteScope = key(account, currentDevice?.hostId, selectionState.generation, activeScreen, selectedRoute, codingWorkspaceId, codingSessionId, officeWorkspaceId, officeSessionId) { rememberCoroutineScope() }
    val canOperate = deviceUiState.connected && !selectionState.switching && currentDevice != null &&
        selectionState.currentHostId == currentDevice.hostId &&
        navigation.boundHostId == currentDevice.hostId && navigation.boundAccountId == account
    val activitySession = when (activeScreen) {
        AppScreen.CodingChat.name -> codingSessionId
        AppScreen.OfficeChat.name -> officeSessionId
        else -> null
    }
    var showActivities by remember(account, currentDevice?.hostId, currentDevice?.id, activeScreen, activitySession) { mutableStateOf(false) }
    if (showActivities && activitySession != null) {
        SessionActivitiesDialog(
            if (activeScreen == AppScreen.CodingChat.name) codingRepository else officeRepository,
            activitySession, canOperate,
        ) { showActivities = false }
    }
    LaunchedEffect(remoteScope) {
        codingThreadOperationInProgress = false
        officeOperationInProgress = false
        codingPlanModeToggleInProgress = false
        officePlanModeToggleInProgress = false
        codingSessionCreateInProgress = false
        officeSessionCreateInProgress = false
        // A create cancelled with the previous scope has no result; keep only a failure that already finished.
        if (codingSessionCreateStatusText == CreatingSessionStatus) codingSessionCreateStatusText = null
        if (officeSessionCreateStatusText == CreatingSessionStatus) officeSessionCreateStatusText = null
    }
    val identifier = identity?.email
    val recentStore = remember(account) { account?.let { RecentSessions(context.getSharedPreferences("recent_sessions", Context.MODE_PRIVATE), it) } }
    var recent by remember(recentStore) { mutableStateOf(recentStore?.list().orEmpty()) }
    val drawer = key(account) { rememberDrawerState(DrawerValue.Closed) }
    val menuFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    val targetFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var restoreTargetFocus by remember { mutableStateOf(false) }
    var showTargets by rememberSaveable(account) { mutableStateOf(false) }
    var workError by rememberSaveable(account) { mutableStateOf("") }
    var returnTargetUnavailable by rememberSaveable(account) { mutableStateOf(false) }
    var noticeOrigin by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var noticeHost by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var returningFromNotice by remember(account) { mutableStateOf(false) }
    var directoryOrigin by rememberSaveable(account) { mutableStateOf(AppScreen.Main.name) }
    var directoryEntry by rememberSaveable(account) { mutableStateOf(DirectoryEntry.Other) }
    // Switches started by the user (not the background reconnect); Back cancels only these.
    var userSelections by remember { mutableStateOf(0) }
    var recentOpening by remember(account) { mutableStateOf(false) }
    // Title and text of one-time shell messages (local data not cleared, a draft not kept), shown one after another;
    // messages with the same title are combined. Not account-scoped: they must outlive the account they are about.
    var shellNotices by rememberSaveable { mutableStateOf(ArrayList<Pair<String, String>>()) }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val appView = androidx.compose.ui.platform.LocalView.current
    var sessionSave by remember(activeScreen, currentDevice?.hostId) { mutableStateOf<(() -> Unit)?>(null) }
    var selectedRequest by rememberSaveable(currentDevice?.hostId, selectionState.generation) { mutableStateOf<String?>(null) }
    val chatSession = when (activeScreen) {
        AppScreen.OfficeChat.name -> officeSessionId
        AppScreen.CodingChat.name -> codingSessionId
        else -> null
    }
    SideEffect {
        application.cloudNotices.viewing = if (canOperate && currentDevice != null && chatSession != null) {
            Triple(currentDevice.hostId, if (activeScreen == AppScreen.OfficeChat.name) "office" else "coding", chatSession)
        } else null
    }
    var viewingFullMessage by remember(activeScreen, currentDevice?.hostId, chatSession) { mutableStateOf(false) }
    var workspaceInitialized by remember(account) { mutableStateOf(false) }
    var workspaceReadFailed by remember(account) { mutableStateOf(false) }
    LaunchedEffect(currentDevice?.hostId, chatSession, activeScreen, codingSessionTitle, officeSessionTitle, account, workspaceInitialized) {
        val device = currentDevice ?: return@LaunchedEffect
        val session = chatSession ?: return@LaunchedEffect
        if (!workspaceInitialized || device.tenantId != account || navigation.boundAccountId != account || navigation.boundHostId != device.hostId) return@LaunchedEffect
        val office = activeScreen == AppScreen.OfficeChat.name
        val entry = RecentSession(device.hostId, device.displayName, if (office) "office" else "coding",
            if (office) officeWorkspaceId else codingWorkspaceId, if (office) officeWorkspaceTitle else codingWorkspaceTitle,
            session, (if (office) officeSessionTitle else codingSessionTitle) ?: "会话")
        recentStore?.let { recent = it.record(entry, rememberForTarget = noticeOrigin == null) }
    }

    fun saveCurrentWorkspace(durable: Boolean = true) {
        // A failed cold read has no writable live workspace. The untouched disk snapshot remains recoverable.
        if (workspaceReadFailed) return
        check(codingTransient.workspaceRestored && officeTransient.workspaceRestored) { "workspace_state_unavailable" }
        val hostId = navigation.boundHostId ?: run {
            check(currentDevice == null) { "workspace_state_unavailable" }
            return
        }
        val owner = checkNotNull(navigation.boundAccountId) { "workspace_state_unavailable" }
        val save: (String, String, JSONObject) -> Unit = if (durable) workspaceStateStore::save else workspaceStateStore::saveInBackground
        navigation.rememberWorkPage()
        save(owner, hostId, JSONObject()
            .put("coding", codingTransient.snapshot()).put("office", officeTransient.snapshot())
            .put("navigation", navigation.workspaceSnapshot())
            .put("codingWorkspaceIndex", codingWorkspaceListState.firstVisibleItemIndex)
            .put("codingWorkspaceOffset", codingWorkspaceListState.firstVisibleItemScrollOffset)
            .put("codingSessionIndex", codingSessionListState.firstVisibleItemIndex)
            .put("codingSessionOffset", codingSessionListState.firstVisibleItemScrollOffset)
            .put("officeSessionIndex", officeSessionListState.firstVisibleItemIndex)
            .put("officeSessionOffset", officeSessionListState.firstVisibleItemScrollOffset))
    }

    fun restoreWorkspace(hostId: String?, saved: JSONObject?, keepPage: Boolean = false) {
        workspaceReadFailed = false
        codingTransient.restore(saved?.optJSONObject("coding"))
        officeTransient.restore(saved?.optJSONObject("office"))
        codingTransient.workspaceRestored = true
        officeTransient.workspaceRestored = true
        if (!keepPage) {
            navigation.restoreWorkspace(saved?.optJSONObject("navigation"))
            navigation.resumeWorkPage()
        }
        navigation.boundHostId = hostId
        navigation.boundAccountId = account
        codingWorkspaceListState.requestScrollToItem(saved?.optInt("codingWorkspaceIndex") ?: 0, saved?.optInt("codingWorkspaceOffset") ?: 0)
        codingSessionListState.requestScrollToItem(saved?.optInt("codingSessionIndex") ?: 0, saved?.optInt("codingSessionOffset") ?: 0)
        officeSessionListState.requestScrollToItem(saved?.optInt("officeSessionIndex") ?: 0, saved?.optInt("officeSessionOffset") ?: 0)
        if (!keepPage) {
            codingRestoreFocusTarget = null
            officeRestoreFocusTarget = null
            mainRestoreFocusTarget = null
            windowsSettingsRestoreFocusTarget = null
        }
        codingChatMessages = emptyList()
        officeChatMessages = emptyList()
        codingThreadOperationErrorText = null
        codingPlanModeEnabled = null
        officePlanModeEnabled = null
        codingPlanModeToggleInProgress = false
        officePlanModeToggleInProgress = false
        codingFullForkDialogVisible = false
        codingCompactDialogVisible = false
        codingSessionCreateDialogVisible = false
        officeSessionCreateDialogVisible = false
        codingSessionCreateInProgress = false
        officeSessionCreateInProgress = false
        codingThreadOperationInProgress = false
        officeOperationInProgress = false
        codingSessionCreateStatusText = null
        officeSessionCreateStatusText = null
        codingChatMenuExpanded = false
        officeChatMenuExpanded = false
    }

    var initialDirectoryChecked by rememberSaveable(account, identity?.deviceId) { mutableStateOf(false) }
    LaunchedEffect(account, identity?.deviceId) {
        val owner = account
        val host = currentDevice?.hostId
        val changedAccount = navigation.boundAccountId != null && navigation.boundAccountId != owner
        if (changedAccount) {
            noticeOrigin = null
            noticeHost = null
            application.cancelDeviceSelection()
        }
        val sameBinding = navigation.boundHostId == host && navigation.boundAccountId == owner
        try {
            if (!sameBinding && codingTransient.workspaceRestored && navigation.boundAccountId != null) {
                try { saveCurrentWorkspace() } catch (_: Exception) { workError = "上次使用的账号草稿未能保存。" }
            }
            if (owner != null && deviceSnapshot.devices.any { it.tenantId != owner || !directory.owns(it.binding) }) {
                if (currentDevice == null) application.deviceSelection.disconnect()
                deviceSnapshot = DeviceStoreSnapshot(deviceSnapshot.devices.filter { directory.owns(it.binding) }, currentDevice?.id)
                deviceStore.save(deviceSnapshot)
            }
            if (owner != null) {
                DeviceWorkspaceStateStore.migrateOwnedLegacy(context, owner,
                    deviceSnapshot.devices.filter { directory.owns(it.binding) }.map { it.hostId })
            }
            if (!sameBinding || !codingTransient.workspaceRestored || !officeTransient.workspaceRestored) {
                val saved = if (host != null && owner != null) workspaceStateStore.load(owner, host) else null
                restoreWorkspace(host, saved, keepPage = sameBinding && (host != null || initialDirectoryChecked))
            }
            if (!signedIn || (!initialDirectoryChecked && host == null)) activeScreen = AppScreen.AddDevice.name
            initialDirectoryChecked = true
        } catch (_: Exception) {
            workError = "无法读取此设备的草稿，原数据已保留。"
            restoreWorkspace(null, null)
            workspaceReadFailed = true
            activeScreen = AppScreen.AddDevice.name
        }
        workspaceInitialized = true
    }
    if (!workspaceInitialized) return
    SideEffect { navigation.rememberWorkPage() }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        try { saveCurrentWorkspace() } catch (_: Exception) { codingThreadOperationErrorText = "草稿保存失败，切换前请重试。" }
    }

    /** Writes the draft submission a send just started, under the same guards as the autosave below. */
    fun saveSubmissionNow() {
        if (application.deviceSelection.state.value.switching || userSelections != 0 ||
            navigation.boundAccountId != account || navigation.boundHostId != currentDevice?.hostId) return
        try { saveCurrentWorkspace(durable = false) } catch (_: Exception) { codingThreadOperationErrorText = "草稿保存失败，切换前请重试。" }
    }

    LaunchedEffect(account, currentDevice?.hostId) {
        snapshotFlow { codingTransient.snapshot().toString() + officeTransient.snapshot().toString() + navigation.workspaceSnapshot().toString() }
            .collectLatest {
                delay(300)
                // userSelections also covers the gap after a user switch lands and before the workspace is rebound,
                // where an autosave would write the old target's live state over a record the switch just preserved.
                if (!application.deviceSelection.state.value.switching && userSelections == 0 &&
                    navigation.boundAccountId == account && navigation.boundHostId == currentDevice?.hostId) {
                    try { saveCurrentWorkspace(durable = false) } catch (_: Exception) { codingThreadOperationErrorText = "草稿保存失败，切换前请重试。" }
                }
            }
    }

    fun leaveNoticeContext(owner: String) {
        noticeOrigin = null
        noticeHost = null
        workspaceStateStore.clearNoticeDrafts(owner)
    }

    /**
     * Puts the pre-notice drafts (and page) back into the origin's record, per mode, wherever that discards nothing
     * typed during the notice (see [mergeNoticeOrigin]), and writes the result.
     */
    fun preserveNoticeOrigin(owner: String, originHost: String): NoticeOriginMerge {
        val route = noticeOrigin?.let(::JSONObject) ?: return NoticeOriginMerge(null, emptyList())
        val drafts = workspaceStateStore.noticeDrafts(owner) ?: return NoticeOriginMerge(null, emptyList())
        val merge = mergeNoticeOrigin(workspaceStateStore.load(owner, originHost), drafts, route)
        merge.record?.let { workspaceStateStore.save(owner, originHost, it) }
        return merge
    }

    suspend fun selectDevice(
        device: ManagedDevice,
        notice: CloudNotice? = null,
        returningFromNotice: Boolean = false,
        stillWanted: () -> Boolean = { true },
    ): String? {
        val origin = navigation.workspaceSnapshot().toString()
        val wanted = { stillWanted() && origin == navigation.workspaceSnapshot().toString() &&
            directory.sessions.accountId.value == device.tenantId && application.cloudNotices.open.value == notice }
        if (!wanted()) return SelectionCancelledSilently
        val selection = application.deviceSelection
        // A background reconnect yields to the target the user chose; another user switch finishes first.
        if (selection.state.value.switching && userSelections == 0) application.cancelDeviceSelection()
        selection.state.first { !it.switching }
        if (!wanted()) return SelectionCancelledSilently
        val sameHost = navigation.boundHostId == device.hostId && navigation.boundAccountId == device.tenantId
        var saved = try { workspaceStateStore.load(device.tenantId, device.hostId) } catch (_: Exception) {
            val error = "无法读取此设备的草稿，原数据已保留。"
            application.deviceSelection.reportError(device.hostId, error)
            return error
        }
        val connected = sameHost && selection.isCurrent(device.hostId, selection.state.value.generation) &&
            selection.state.value.connected && application.relayConnection(device)?.connectionEstablished?.value == true
        val originHost = noticeHost
        val noticeChange = noticeContextAfterTargetChange(
            noticeOpen = noticeOrigin != null, partOfNoticeFlow = notice != null || returningFromNotice,
            previousHost = navigation.boundHostId, nextHost = device.hostId, originHost = originHost,
        ) { originHost != null && try { workspaceStateStore.hasSavedNoticeDrafts(device.tenantId, originHost) } catch (_: Exception) { false } }
        var droppedModes = emptyList<String>()
        if (!connected) {
            userSelections += 1
            directory.allowWake(device.hostId)
            val switched = try {
                application.selectDevice(device, wanted) {
                    saveCurrentWorkspace()
                    // After the save above, which may just have written the notice-era workspace into the origin's record.
                    if (noticeChange == NoticeContextChange.PreserveOriginThenClear && originHost != null) {
                        val merge = preserveNoticeOrigin(device.tenantId, originHost)
                        droppedModes = merge.droppedModes
                        if (merge.record != null && originHost == device.hostId) saved = merge.record
                    }
                }
            } finally { userSelections -= 1 }
            if (!switched) {
                if (wanted()) directory.sessions.membershipNotice.value?.let { return it }
                return selectionFailureText(wanted(), selection.state.value, device.hostId)
            }
        }
        if (noticeChange != NoticeContextChange.Keep) leaveNoticeContext(device.tenantId)
        if (droppedModes.isNotEmpty()) shellNotices = shellNotices.withNotice(DraftNotKeptTitle, draftNotKeptText(droppedModes))
        deviceSnapshot = deviceStore.load()
        directory.rememberConnected(device.tenantId, device.hostId)
        if (!sameHost) restoreWorkspace(device.hostId, saved)
        if (notice == null && (!sameHost || activeScreen == AppScreen.AddDevice.name)) {
            val fallback = if (!sameHost && saved?.optJSONObject("navigation") == null)
                recentStore?.lastForTarget(device.hostId) else null
            if (fallback != null) navigation.openSession(fallback) else navigation.resumeWorkPage()
        }
        if (!connected) foregroundRefreshToken += 1
        return null
    }

    suspend fun connectTarget(
        target: CloudTarget,
        notice: CloudNotice? = null,
        returningFromNotice: Boolean = false,
        stillWanted: () -> Boolean = { true },
    ): String? {
        val origin = navigation.workspaceSnapshot().toString()
        val binding = directory.select(target) ?: return "当前目标已停止共享。"
        return selectDevice(ManagedDevice(binding, System.currentTimeMillis(), null), notice, returningFromNotice) {
            stillWanted() && origin == navigation.workspaceSnapshot().toString()
        }
    }

    fun openRecent(entry: RecentSession) {
        // A second tap while the first is still connecting would only fail against the first switch.
        if (recentOpening) return
        recentOpening = true
        val from = navigation.workspaceSnapshot().toString()
        val owner = account
        appScope.launch {
            try {
                if (entry.target != currentDevice?.hostId || !canOperate) {
                    val target = directory.targets().find { it.id == entry.target && it.grant == "approved" }
                    if (from != navigation.workspaceSnapshot().toString() || directory.sessions.accountId.value != owner) return@launch
                    if (target == null) { workError = "这个会话的目标已停止共享。"; return@launch }
                    connectTarget(target)?.let { failure -> workError = failure; return@launch }
                }
                navigation.openSession(entry)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { workError = describeCloudError(e) }
            finally { recentOpening = false }
        }
    }

    LaunchedEffect(Unit) {
        updateController.startAutomaticCheck()
    }

    val settingsBindingKey = "${currentDevice?.id.orEmpty()}:${selectionState.generation}:${selectionState.switching}"
    val windowsSettingsViewModel: WindowsSettingsViewModel = viewModel(
        key = "windows_settings",
    ) {
        WindowsSettingsViewModel(
            settingsBindingKey,
            WindowsSettingsRepository(codingConnectionManager),
        )
    }
    windowsSettingsViewModel.bindDevice(
        settingsBindingKey,
        WindowsSettingsRepository(codingConnectionManager),
    )
    val windowsSettingsController = windowsSettingsViewModel.controller
    val windowsSettingsState by windowsSettingsController.state.collectAsState()
    SideEffect {
        windowsSettingsController.updateCompletionListener {
            when (activeScreen) {
                AppScreen.WindowsDefaultsSettings.name -> {
                    windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.Defaults
                    activeScreen = AppScreen.WindowsSettings.name
                }
                AppScreen.WindowsCustomApprovalSettings.name -> {
                    windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.CustomApproval
                    activeScreen = AppScreen.WindowsSettings.name
                }
                AppScreen.WindowsOfficialSettings.name -> {
                    windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.Official
                    activeScreen = AppScreen.WindowsSettings.name
                }
            }
        }
    }
    val remoteApprovalController = remember(codingConnectionManager) {
        codingConnectionManager?.let { manager ->
            RemoteApprovalController(
                scope = appScope,
                remoteEvents = manager.remoteEvents,
                responder = { requestId, decision ->
                    codingRepository.respondApproval(requestId, decision)
                },
            )
        }
    }
    val remoteApprovalState by remoteApprovalController?.state?.collectAsState()
        ?: remember { mutableStateOf(RemoteApprovalUiState()) }
    val remotePlanExecutionController = remember(codingConnectionManager) {
        codingConnectionManager?.let { manager ->
            RemotePlanExecutionController(
                scope = appScope,
                remoteEvents = manager.remoteEvents,
                responder = { request, action -> codingRepository.respondPlanExecution(request, action) },
            )
        }
    }
    val remotePlanExecutionState by remotePlanExecutionController?.state?.collectAsState()
        ?: remember { mutableStateOf(RemotePlanExecutionUiState()) }
    val remoteToolInputController = remember(codingConnectionManager) {
        codingConnectionManager?.let { manager ->
            RemoteToolInputController(
                scope = appScope,
                remoteEvents = manager.remoteEvents,
                responder = { requestId, answers -> codingRepository.respondToolInput(requestId, answers) },
                canceler = { requestId -> codingRepository.cancelToolInput(requestId) },
            )
        }
    }
    val remoteToolInputState by remoteToolInputController?.state?.collectAsState()
        ?: remember { mutableStateOf(RemoteToolInputUiState()) }

    val approvals by remoteApprovalController?.requests?.collectAsState() ?: remember { mutableStateOf(emptyList()) }
    val plans by remotePlanExecutionController?.requests?.collectAsState() ?: remember { mutableStateOf(emptyList()) }
    val questions by remoteToolInputController?.requests?.collectAsState() ?: remember { mutableStateOf(emptyList()) }
    var pendingConfirmed by remember(codingConnectionManager, canOperate) { mutableStateOf(false) }
    var terminalEventRevision by remember(codingConnectionManager) { mutableStateOf(0) }
    LaunchedEffect(codingConnectionManager, canOperate) {
        if (canOperate) codingConnectionManager?.remoteEvents?.collect { event ->
            if (event.eventType in setOf("coding.message.completed", "coding.message.failed", "office.message.completed", "office.message.failed")
                && (remoteApprovalController?.knownRequestIds()?.isNotEmpty() == true ||
                    remotePlanExecutionController?.knownRequestIds()?.isNotEmpty() == true ||
                    remoteToolInputController?.knownRequestIds()?.isNotEmpty() == true)) {
                pendingConfirmed = false
                terminalEventRevision++
            }
        }
    }
    val pendingWork = if (!canOperate || !pendingConfirmed) emptyList() else approvals.map { PendingWork("approval/" + it.requestId, it.sessionId, it.title) } +
        plans.map { PendingWork("plan/" + it.requestId, it.sessionId, it.title) } +
        questions.map { PendingWork("input/" + it.requestId, it.sessionId, it.title) }
    val pendingSessionIds = pendingWork.mapNotNullTo(mutableSetOf()) { it.session }
    fun showRequest(item: PendingWork) {
        val id = item.key.substringAfter('/')
        val selected = when (item.key.substringBefore('/')) {
            "approval" -> remoteApprovalController?.select(id)
            "plan" -> remotePlanExecutionController?.select(id)
            "input" -> remoteToolInputController?.select(id)
            else -> false
        }
        if (selected == true) selectedRequest = item.key
    }
    val requestInChat = pendingWork.firstOrNull { chatSession != null && it.session == chatSession }
    val currentRequest = pendingWork.firstOrNull { it.key == selectedRequest }
    val activeRequestId = when (currentRequest?.key?.substringBefore('/')) {
        "approval" -> remoteApprovalState.activeRequest?.requestId
        "plan" -> remotePlanExecutionState.activeRequest?.requestId
        "input" -> remoteToolInputState.activeRequest?.requestId
        else -> null
    }
    // The selection survives recreation but the controllers come back with their first request active: select it
    // again, or forget it, so a selected request is always the one on screen (and the only one holding the update prompt).
    LaunchedEffect(currentRequest?.key, activeRequestId) {
        val item = currentRequest ?: return@LaunchedEffect
        if (activeRequestId == item.key.substringAfter('/')) return@LaunchedEffect
        selectedRequest = null
        showRequest(item)
    }
    var invitation by remember { mutableStateOf<CloudPeer?>(null) }
    var dismissedRequests by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var invitedComputer by rememberSaveable { mutableStateOf("") }
    var invitationError by remember(account, invitation?.request) { mutableStateOf("") }
    var invitationDenied by remember(account, invitation?.request) { mutableStateOf(false) }
    var acceptingRequest by remember { mutableStateOf<String?>(null) }
    var accessNotice by rememberSaveable { mutableStateOf("") }
    val visibleInvitation = invitation?.takeIf { invitationsSurfaceOn(activeScreen) }
    val updatePromptAllowed = currentRequest == null && !showTargets && workError.isEmpty() &&
        visibleInvitation == null &&
        accessNotice.isEmpty() &&
        shellNotices.isEmpty() &&
        codingThreadOperationErrorText == null &&
        !codingSessionCreateDialogVisible &&
        !officeSessionCreateDialogVisible &&
        !codingFullForkDialogVisible &&
        !codingCompactDialogVisible
    SideEffect {
        updateController.setPromptAllowed(updatePromptAllowed)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    if (canOperate && updatePromptAllowed && pendingNotice == null) NotificationPermissionPrompt()
    LaunchedEffect(account, identity?.deviceId, lifecycleOwner) {
        if (!signedIn) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    directory.accountInfo()
                    directory.sessions.membershipNotice.first { it != null }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A failed read says nothing about access. Retry it without blocking the directory.
                }
                delay(30_000)
            }
        }
    }
    // Let an in-flight switch finish its rollback before pausing automatic selection.
    val pauseReconnect = membershipNotice != null && !selectionState.switching
    LaunchedEffect(account, currentDevice?.id, pendingNotice, workspaceReadFailed, lifecycleOwner, pauseReconnect) {
        if (pauseReconnect) return@LaunchedEffect
        val target = currentDevice ?: return@LaunchedEffect
        if (!signedIn || pendingNotice != null || workspaceReadFailed) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            retryConnectionUntilDone {
                // Let a switch the user started settle; if it leaves this target unconnected, retrying resumes.
                application.deviceSelection.state.first { !it.switching }
                if (directory.sessions.membershipNotice.value != null) return@retryConnectionUntilDone true
                if (!shouldReconnectInBackground(application.deviceSelection.state.value, target.hostId,
                        noticeOpen = application.cloudNotices.open.value != null,
                        owned = application.cloudDirectory.owns(target.binding))) return@retryConnectionUntilDone true
                survivingPreemption {
                    application.selectDevice(target, stillWanted = { application.cloudNotices.open.value == null }) { saveCurrentWorkspace() }
                }
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        foregroundResumeCount += 1
        // The composed copies can lag behind a notice that brought the user back.
        val switching = application.deviceSelection.state.value.switching
        val noticeOpen = application.cloudNotices.open.value != null
        val reconnects = foregroundResumeCount > 1 && !noticeOpen && !switching
        val keepsConnection = !reconnects && codingConnectionManager?.connectionEstablished?.value == true
        if (resumeMayWake(application.leftScreen, switching, noticeOpen, keepsConnection)) currentDevice?.let { directory.allowWake(it.hostId) }
        application.leftScreen = false
        if (reconnects) {
            codingConnectionManager?.let { manager ->
                appScope.launch {
                    if (manager.reconnectForForegroundEvents()) foregroundRefreshToken += 1
                }
            }
        }
    }

    DisposableEffect(remoteApprovalController) {
        remoteApprovalController?.start()
        onDispose {
            remoteApprovalController?.stop()
        }
    }

    DisposableEffect(remoteToolInputController) {
        remoteToolInputController?.start()
        onDispose {
            remoteToolInputController?.stop()
        }
    }

    DisposableEffect(remotePlanExecutionController) {
        remotePlanExecutionController?.start()
        onDispose {
            remotePlanExecutionController?.stop()
        }
    }

    LaunchedEffect(codingConnectionManager, canOperate, foregroundRefreshToken, terminalEventRevision) {
        val manager = codingConnectionManager ?: return@LaunchedEffect
        val hostId = currentDevice?.hostId ?: return@LaunchedEffect
        val generation = selectionState.generation
        if (!secureConnected || !selectionState.connected || selectionState.switching) return@LaunchedEffect
        // A reconnect reconciles cached interaction queues with the target's current pending requests,
        // keeping a still-pending request and any answers already typed into it.
        remoteApprovalController?.start()
        remoteToolInputController?.start()
        remotePlanExecutionController?.start()
        val knownApprovals = remoteApprovalController?.knownRequestIds().orEmpty()
        val knownToolInputs = remoteToolInputController?.knownRequestIds().orEmpty()
        val knownPlanExecutions = remotePlanExecutionController?.knownRequestIds().orEmpty()
        val pending = manager.refreshPendingInteractions()
        if (!application.deviceSelection.isCurrent(hostId, generation)) return@LaunchedEffect
        pendingConfirmed = pending != null
        if (pending == null) {
            application.deviceSelection.reportError(hostId, "已连接，但待处理审批未能刷新，请重试连接。")
        } else {
            // The connection is verified again, so an earlier refresh failure or rollback notice no longer applies.
            application.deviceSelection.clearStatus(hostId)
            remoteApprovalController?.retainPending(knownApprovals, pending["approval.requested"].orEmpty())
            remoteToolInputController?.retainPending(knownToolInputs, pending["tool.input.requested"].orEmpty())
            remotePlanExecutionController?.retainPending(knownPlanExecutions, pending["plan.execution.requested"].orEmpty())
        }
    }
    LaunchedEffect(codingConnectionManager, canOperate, foregroundRefreshToken) {
        val hostId = currentDevice?.hostId ?: return@LaunchedEffect
        val generation = selectionState.generation
        if (!canOperate) return@LaunchedEffect
        for ((repository, sessionId) in listOf(codingRepository to codingSessionId, officeRepository to officeSessionId)) {
            if (sessionId.isNullOrBlank()) continue
            val refreshed = repository.loadMessages(sessionId)
            if (!application.deviceSelection.isCurrent(hostId, generation)) return@LaunchedEffect
            if (refreshed.state == com.mycodex.mobile.coding.CodingLoadState.Loaded) {
                if (repository.mode == CodingRemoteMode.Coding && codingSessionId == sessionId) codingChatMessages = refreshed.items
                if (repository.mode == CodingRemoteMode.Office && officeSessionId == sessionId) officeChatMessages = refreshed.items
                if (refreshed.generating == true) {
                    com.mycodex.mobile.relay.RemoteTaskForegroundService.start(
                        context, sessionId, repository.mode,
                        refreshed.items.lastOrNull { it.role == com.mycodex.mobile.coding.CodingMessageRole.Assistant }?.id,
                        hostId, generation,
                    )
                }
            }
        }
    }

    LaunchedEffect(activeScreen, currentDevice?.id, windowsSettingsController, canOperate) {
        when (activeScreen) {
            AppScreen.WindowsSettings.name, AppScreen.WindowsDefaultsSettings.name,
            AppScreen.WindowsCustomApprovalSettings.name, AppScreen.WindowsOfficialSettings.name ->
                if (canOperate) windowsSettingsController.loadIfNeeded()
            else -> windowsSettingsViewModel.clearTransientState()
        }
    }

    LaunchedEffect(codingConnectionManager, secureConnected, selectionState.connected, selectionState.switching, lifecycleOwner) {
        val manager = codingConnectionManager ?: return@LaunchedEffect
        if (!selectionState.connected || selectionState.switching) return@LaunchedEffect
        if (secureConnected) {
            foregroundRefreshToken += 1
            application.cloudNotices.updateConnection(restart = true)
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            retryConnectionUntilDone {
                directory.sessions.membershipNotice.first { it == null }
                manager.connectForForegroundEvents()
            }
        }
    }
    fun deferInvitation(peer: CloudPeer) {
        if (peer.request !in dismissedRequests) dismissedRequests = ArrayList(dismissedRequests + peer.request)
        if (acceptingRequest == peer.request) acceptingRequest = null
        invitation = null
    }
    // Not keyed on the page: navigating must neither re-poll at once nor briefly drop an open invitation.
    LaunchedEffect(account, identity?.deviceId, currentDevice, lifecycleOwner) {
        invitation=null
        if (!signedIn) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    val directory = application.cloudDirectory
                    val inDirectory = activeScreen == AppScreen.AddDevice.name
                    if (!inDirectory || currentDevice != null) {
                        val generation = application.deviceSelection.state.value.generation
                        val peers = directory.peers()
                        val review = peers.reviewInvitations(dismissedRequests, invitation?.request)
                        dismissedRequests = review.dismissed
                        // My Computers answers invitations inline; leaving it surfaces any still pending on the next poll.
                        invitation = if (activeScreen == AppScreen.AddDevice.name) null else review.active
                        if (currentDevice != null && currentDevice.tenantId == directory.accountId() &&
                            directory.targets().none { it.id == currentDevice.hostId && it.grant == "approved" } &&
                            application.deviceSelection.isCurrent(currentDevice.hostId, generation) && deviceSnapshot.currentDeviceId == currentDevice.id) {
                            val computer = directory.computerFor(currentDevice.tenantId, currentDevice.hostId)
                            val reason = when {
                                computer == null -> "当前目标已停止共享或电脑配对已解除。"
                                peers.any { it.id == computer && (it.state == "approved" || it.limitedAccess) } -> "电脑已停止共享当前目标。"
                                else -> "这部手机与电脑的配对已解除。"
                            }
                            val owner = currentDevice.tenantId
                            val originHost = noticeHost
                            val noticeChange = noticeContextAfterTargetChange(
                                noticeOpen = noticeOrigin != null, partOfNoticeFlow = false,
                                previousHost = currentDevice.hostId, nextHost = null, originHost = originHost,
                            ) { originHost != null && try { workspaceStateStore.hasSavedNoticeDrafts(owner, originHost) } catch (_: Exception) { false } }
                            val saved = try { saveCurrentWorkspace(); true } catch (_: Exception) { false }
                            // If the origin's drafts cannot be written, the notice context stays so the next switch retries.
                            val originMerge = if (noticeChange != NoticeContextChange.PreserveOriginThenClear || originHost == null) {
                                NoticeOriginMerge(null, emptyList())
                            } else try { preserveNoticeOrigin(owner, originHost) } catch (_: Exception) { null }
                            val draftWarning = when {
                                !saved || originMerge == null -> " 当前草稿保存失败，请检查设备存储。"
                                originMerge.droppedModes.isNotEmpty() -> " " + draftNotKeptText(originMerge.droppedModes)
                                else -> ""
                            }
                            if (noticeChange != NoticeContextChange.Keep && originMerge != null) leaveNoticeContext(owner)
                            application.deviceSelection.disconnect()
                            val next = deviceSnapshot.copy(currentDeviceId = null)
                            deviceSnapshot = next
                            val storageWarning = try { deviceStore.save(next); "" } catch (_: Exception) { " 无法保存本机的目标选择。" }
                            restoreWorkspace(null, null)
                            directoryOrigin = AppScreen.Main.name
                            directoryEntry = DirectoryEntry.Other
                            activeScreen = AppScreen.AddDevice.name
                            accessNotice = reason + draftWarning + storageWarning
                        }
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                  catch (_: Exception) { /* Keep the last invitation until the directory refreshes. */ }
                delay(4000)
            }
        }
    }
    if (accessNotice.isNotEmpty()) TitledAlertDialog(onDismissRequest={accessNotice=""},title = "目标访问已结束",
        text={Text(accessNotice+" 请在我的电脑中选择可用目标。")},
        confirmButton={TextButton(onClick={accessNotice=""}){Text("查看电脑")}})
    shellNotices.firstOrNull()?.let { (noticeTitle, noticeText) ->
        fun dismiss() { shellNotices = ArrayList(shellNotices.drop(1)) }
        TitledAlertDialog(onDismissRequest = ::dismiss, title = noticeTitle, text = { Text(noticeText) },
            confirmButton = { TextButton(onClick = ::dismiss) { Text("确定") } })
    }
    visibleInvitation?.let { peer ->
        fun respond(allow: Boolean) {
            if (acceptingRequest != null) return
            acceptingRequest = peer.request
            invitationDenied = false
            invitationError = ""
            val origin = activeScreen
            appScope.launch {
                try {
                    application.cloudDirectory.pair(peer, if (allow) "accept" else "revoke")
                    if (allow && origin == activeScreen && acceptingRequest == peer.request &&
                        peer.request !in dismissedRequests && application.cloudDirectory.signedIn.value &&
                        application.cloudNotices.open.value == null) {
                        invitedComputer = peer.id
                        directoryOrigin = origin
                        directoryEntry = DirectoryEntry.Other
                        activeScreen = AppScreen.AddDevice.name
                    }
                    if (invitation?.request == peer.request) invitation = null
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                  catch (error: Exception) {
                      if (acceptingRequest == peer.request) {
                          invitationDenied = error is CloudError && error.code == "membership_required"
                          if (!invitationDenied) invitationError = describeCloudError(error)
                      }
                  }
                finally { if (acceptingRequest == peer.request) acceptingRequest = null }
            }
        }
        TitledAlertDialog(onDismissRequest={ if (acceptingRequest == null) deferInvitation(peer) },title = "电脑请求连接",
            text={Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(peer.label + " 请求与这台手机整机配对。配对后可访问该电脑共享的所有目标。" +
                    (if (peer.hasLegacyAccess) "拒绝会同时撤销之前的目标权限。" else ""))
                val message = if (invitationDenied) membershipNotice.orEmpty() else invitationError
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }},
            confirmButton={TextButton(enabled=acceptingRequest == null,onClick={respond(true)}){Text("同意连接")}},
            dismissButton={TextButton(enabled=acceptingRequest == null,onClick={respond(false)}){Text("拒绝连接")}})
    }

    LaunchedEffect(activeScreen, codingSessionId, currentDevice?.id, codingRepository, canOperate) {
        if (!canOperate || activeScreen != AppScreen.CodingChat.name || codingSessionId.isNullOrBlank()) {
            codingPlanModeEnabled = null
            codingPlanModeToggleInProgress = false
            return@LaunchedEffect
        }

        val result = codingRepository.loadSessionSettings(codingSessionId!!)
        if (result.state == CodingSessionSettingsState.Loaded && result.settings != null) {
            codingPlanModeEnabled = result.settings.isPlanModeEnabled
        }
    }

    LaunchedEffect(activeScreen, officeSessionId, currentDevice?.id, officeRepository, canOperate) {
        if (!canOperate || activeScreen != AppScreen.OfficeChat.name || officeSessionId.isNullOrBlank()) {
            officePlanModeEnabled = null
            officePlanModeToggleInProgress = false
            return@LaunchedEffect
        }

        val result = officeRepository.loadSessionSettings(officeSessionId!!)
        if (result.state == CodingSessionSettingsState.Loaded && result.settings != null) {
            officePlanModeEnabled = result.settings.isPlanModeEnabled
        }
    }

    fun saveDeviceSnapshot(snapshot: DeviceStoreSnapshot) {
        deviceStore.save(snapshot)
        deviceSnapshot = snapshot
    }

    fun goBack() {
        if (returningFromNotice) return
        val onDirectory = activeScreen == AppScreen.AddDevice.name
        if (onDirectory) application.cloudNotices.open.value = null
        when (backDuringSwitch(application.deviceSelection.state.value.switching, userSelections > 0, onDirectory)) {
            BackDuringSwitch.CancelAndStay -> { application.cancelDeviceSelection(); return }
            BackDuringSwitch.CancelAndNavigate -> application.cancelDeviceSelection()
            BackDuringSwitch.Navigate -> Unit
        }
        val origin = noticeOrigin
        val owner = account
        var noticeDrafts: JSONObject? = null
        val noticeDecision = noticeBack(origin, owner, activeScreen in setOf(AppScreen.CodingChat.name, AppScreen.OfficeChat.name)) {
            workspaceStateStore.noticeDrafts(checkNotNull(owner)).also { noticeDrafts = it }
        }
        if (noticeDecision == NoticeBack.ForgetThenNormal) {
            noticeOrigin = null
            noticeHost = null
            owner?.let(workspaceStateStore::clearNoticeDrafts)
        }
        if (noticeDecision == NoticeBack.ReturnToOrigin && origin != null && owner != null) {
            val drafts = checkNotNull(noticeDrafts)
            returningFromNotice = true
            returnTargetUnavailable = false
            val targetId = noticeHost
            fun originDraftsAreSaved(): Boolean {
                if (targetId == null || targetId == currentDevice?.hostId) return false
                return try { workspaceStateStore.hasSavedNoticeDrafts(owner, targetId) } catch (_: Exception) { false }
            }
            val from = navigation.workspaceSnapshot().toString()
            appScope.launch {
                try {
                    val route = JSONObject(origin)
                    if (targetId != null && targetId != currentDevice?.hostId) {
                        val target = directory.targets().find { it.id == targetId && it.grant == "approved" }
                        if (from != navigation.workspaceSnapshot().toString() || application.cloudNotices.open.value != null) return@launch
                        if (target == null) { returnTargetUnavailable = originDraftsAreSaved(); workError = "原目标已停止共享。"; return@launch }
                        connectTarget(target, returningFromNotice = true)?.let { failure ->
                            if (failure != SelectionCancelledSilently) { returnTargetUnavailable = originDraftsAreSaved(); workError = failure }
                            return@launch
                        }
                    } else if (targetId == null && currentDevice != null) {
                        // A background reconnect of the notice's target is moot once Back leaves it.
                        if (application.deviceSelection.state.value.switching) application.cancelDeviceSelection()
                        application.deviceSelection.state.first { !it.switching }
                        if (from != navigation.workspaceSnapshot().toString() || application.cloudNotices.open.value != null) return@launch
                        saveCurrentWorkspace()
                        saveDeviceSnapshot(deviceSnapshot.copy(currentDeviceId = null))
                        application.deviceSelection.disconnect()
                        restoreWorkspace(null, null)
                    }
                    restoreNoticeDraft(codingTransient, drafts.optJSONObject("coding"), currentDevice?.hostId == targetId)
                    restoreNoticeDraft(officeTransient, drafts.optJSONObject("office"), currentDevice?.hostId == targetId)
                    navigation.restoreWorkspace(route)
                    noticeOrigin = null
                    noticeHost = null
                    workspaceStateStore.clearNoticeDrafts(owner)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    returnTargetUnavailable = originDraftsAreSaved()
                    workError = describeCloudError(e)
                }
                finally { returningFromNotice = false }
            }
            return
        }
        when (focusAfterBack(activeScreen, directoryEntry)) {
            BackFocus.WorkMenu -> mainRestoreFocusTarget = AppFocusTarget.WorkMenu
            BackFocus.TargetButton -> restoreTargetFocus = true
            BackFocus.ProfileAbout -> {
                mainRestoreFocusTarget = AppFocusTarget.ProfileAbout
                selectedRoute = MainTabDestination.Profile.route
            }
            BackFocus.None -> Unit
        }
        when (activeScreen) {
            AppScreen.Inbox.name, AppScreen.About.name, AppScreen.UserCenter.name, AppScreen.ModelProviders.name -> activeScreen = AppScreen.Main.name
            AppScreen.AddDevice.name -> {
                val returnTo = directoryOrigin
                directoryOrigin = AppScreen.Main.name
                directoryEntry = DirectoryEntry.Other
                activeScreen = returnTo
            }
            AppScreen.CloudAccount.name -> {
                mainRestoreFocusTarget = AppFocusTarget.ProfileCloudAccount
                selectedRoute = MainTabDestination.Profile.route
                activeScreen = AppScreen.Main.name
            }
            AppScreen.WindowsSettings.name -> activeScreen = AppScreen.Main.name
            AppScreen.LocalSettings.name -> {
                mainRestoreFocusTarget = AppFocusTarget.ProfileLocalSettings
                selectedRoute = MainTabDestination.Profile.route
                activeScreen = AppScreen.Main.name
            }
            AppScreen.WindowsDefaultsSettings.name -> {
                windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.Defaults
                activeScreen = AppScreen.WindowsSettings.name
            }
            AppScreen.WindowsCustomApprovalSettings.name -> {
                windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.CustomApproval
                activeScreen = AppScreen.WindowsSettings.name
            }
            AppScreen.WindowsOfficialSettings.name -> {
                windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.Official
                activeScreen = AppScreen.WindowsSettings.name
            }
            AppScreen.CodingChat.name -> {
                codingChatMenuExpanded = false
                codingRestoreFocusTarget = null
                activeScreen = AppScreen.CodingSessions.name
            }
            AppScreen.CodingSessionSettings.name -> {
                activeScreen = AppScreen.CodingChat.name
            }
            AppScreen.CodingSessions.name -> {
                codingRestoreFocusTarget = null
                codingSessionCreateStatusText = null
                codingSessionCreateInProgress = false
                codingSessionCreateDialogVisible = false
                selectedRoute = MainTabDestination.Coding.route
                activeScreen = AppScreen.Main.name
            }
            AppScreen.OfficeChat.name -> {
                officeChatMenuExpanded = false
                officeRestoreFocusTarget = null
                selectedRoute = MainTabDestination.Office.route
                activeScreen = AppScreen.Main.name
            }
            AppScreen.OfficeSessionSettings.name -> {
                activeScreen = AppScreen.OfficeChat.name
            }
            else -> activeScreen = AppScreen.Main.name
        }
    }

    BackHandler(enabled = activeScreen != AppScreen.Main.name) {
        goBack()
    }

    val accountForm = activeScreen == AppScreen.CloudAccount.name || activeScreen == AppScreen.AddDevice.name && !signedIn
    var accountPurpose by rememberSaveable(account, accountForm) { mutableStateOf("login") }
    val canGoBack = if (signedIn) activeScreen != AppScreen.Main.name else accountPurpose != "login"
    val title = when (activeScreen) {
        AppScreen.CloudAccount.name -> accountFormTitle(accountPurpose, signedIn)
        AppScreen.AddDevice.name -> if (signedIn) "我的电脑" else accountFormTitle(accountPurpose, false)
        AppScreen.Inbox.name -> "任务提醒"
        AppScreen.About.name -> "关于与帮助"
        AppScreen.UserCenter.name -> "模型账号与用量"
        AppScreen.ModelProviders.name -> windowTitle("模型提供商", currentDevice?.displayName)
        AppScreen.CodingSessions.name -> windowTitle("会话", codingWorkspaceTitle)
        AppScreen.CodingChat.name -> codingSessionTitle?.takeIf { it.isNotBlank() } ?: "聊天"
        AppScreen.CodingSessionSettings.name -> windowTitle("模型与权限", codingSessionTitle)
        AppScreen.OfficeChat.name -> officeSessionTitle?.takeIf { it.isNotBlank() } ?: "办公"
        AppScreen.OfficeSessionSettings.name -> windowTitle("模型与权限", officeSessionTitle)
        AppScreen.WindowsSettings.name -> windowTitle("当前目标设置", currentDevice?.displayName)
        AppScreen.WindowsDefaultsSettings.name -> windowTitle("默认模型与权限", currentDevice?.displayName)
        AppScreen.WindowsCustomApprovalSettings.name -> windowTitle("自定义权限", currentDevice?.displayName)
        AppScreen.WindowsOfficialSettings.name -> windowTitle("Codex 高级设置", currentDevice?.displayName)
        AppScreen.LocalSettings.name -> "设置"
        else -> selectedDestination.label
    }

    fun defaultCodingSessionTitle(): String {
        return codingWorkspaceTitle
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: codingWorkspaceId
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: "新会话"
    }

    fun showCreateCodingSessionDialog() {
        if (!canOperate || codingWorkspaceId.isNullOrBlank() || codingSessionCreateInProgress) {
            return
        }

        codingTransient.sessionCreateTitle = defaultCodingSessionTitle()
        codingSessionCreateStatusText = null
        codingSessionCreateDialogVisible = true
    }

    fun createCodingSession(titleText: String) {
        val workspaceId = codingWorkspaceId
        val submittedTitle = titleText.trim()
        if (!canOperate || workspaceId.isNullOrBlank() || submittedTitle.isBlank() || codingSessionCreateInProgress) {
            return
        }

        codingTransient.clearSessionCreateTitle()
        remoteScope.launch {
            codingSessionCreateInProgress = true
            codingSessionCreateStatusText = CreatingSessionStatus
            val result = codingRepository.createSession(workspaceId, submittedTitle)
            codingSessionCreateInProgress = false
            if (result.state == CodingSessionCreateState.Created && result.session != null) {
                codingRestoreFocusTarget = AppFocusTarget.codingSession(result.session.id)
                codingSessionCreateStatusText = null
                codingSessionListReloadToken += 1
                codingTransient.clearSessionCreateTitle()
                activeScreen = AppScreen.CodingSessions.name
            } else {
                codingSessionCreateStatusText = "新建会话失败：${remoteWriteErrorText(result.errorCode ?: "unknown")}"
            }
        }
    }

    fun defaultOfficeSessionTitle(): String {
        return officeWorkspaceTitle
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: officeWorkspaceId
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: "新会话"
    }

    fun showCreateOfficeSessionDialog() {
        if (!canOperate || officeWorkspaceId.isNullOrBlank() || officeSessionCreateInProgress) {
            return
        }

        officeTransient.sessionCreateTitle = defaultOfficeSessionTitle()
        officeSessionCreateStatusText = null
        officeSessionCreateDialogVisible = true
    }

    fun createOfficeSession(titleText: String) {
        val workspaceId = officeWorkspaceId
        val submittedTitle = titleText.trim()
        if (!canOperate || workspaceId.isNullOrBlank() || submittedTitle.isBlank() || officeSessionCreateInProgress) {
            return
        }

        officeTransient.clearSessionCreateTitle()
        remoteScope.launch {
            officeSessionCreateInProgress = true
            officeSessionCreateStatusText = CreatingSessionStatus
            val result = officeRepository.createSession(workspaceId, submittedTitle)
            officeSessionCreateInProgress = false
            if (result.state == CodingSessionCreateState.Created && result.session != null) {
                officeRestoreFocusTarget = AppFocusTarget.codingSession(result.session.id)
                officeSessionCreateStatusText = null
                officeSessionListReloadToken += 1
                officeTransient.clearSessionCreateTitle()
                selectedRoute = MainTabDestination.Office.route
                activeScreen = AppScreen.Main.name
            } else {
                officeSessionCreateStatusText = "新建会话失败：${remoteWriteErrorText(result.errorCode ?: "unknown")}"
            }
        }
    }

    fun openCreatedCodingSession(session: CodingSession) {
        codingWorkspaceId = session.workspaceId
        codingSessionId = session.id
        codingSessionTitle = session.title
        codingSessionListReloadToken += 1
        activeScreen = AppScreen.CodingChat.name
    }

    LaunchedEffect(pendingNotice, account) {
        val notice = pendingNotice ?: return@LaunchedEffect
        val owner = account ?: return@LaunchedEffect
        val from = navigation.workspaceSnapshot().toString()
        val host = currentDevice?.hostId
        // Cleared afterwards even when Back cancels its switch; otherwise every later switch would wait for it.
        application.cloudNotices.open.handleOpened(notice) { try {
            // Foreground reconnect may be unwinding. Let its coordinator release the old connection first.
            application.deviceSelection.state.first { !it.switching }
            if (notice.kind == "invite") {
                val peer = directory.peers().find { it.state == "incoming" && it.request == notice.eventId }
                if (owner != directory.accountId() || from != navigation.workspaceSnapshot().toString()) return@handleOpened
                if (peer == null) workError = "这条配对邀请已失效或已处理。"
                else if (invitationsSurfaceOn(activeScreen)) {
                    dismissedRequests = ArrayList(dismissedRequests - peer.request)
                    invitation = peer
                }
                return@handleOpened
            }
            val target = directory.targets().find { it.id == notice.targetId && it.grant == "approved" &&
                (notice.bindingVersion == 0 || it.bindingVersion == notice.bindingVersion) }
            if (from != navigation.workspaceSnapshot().toString() || owner != directory.sessions.accountId.value) {
                return@handleOpened
            }
            if (target == null) {
                workError = "提醒对应的目标已停止共享。"
            } else {
                if (noticeOrigin == null) workspaceStateStore.saveNoticeDrafts(owner, JSONObject()
                    .put("coding", codingTransient.snapshot()).put("office", officeTransient.snapshot()))
                val failure = connectTarget(target, notice)
                if (failure == null) {
                    showTargets = false
                    selectedRequest = null
                    codingChatMenuExpanded = false
                    officeChatMenuExpanded = false
                    codingFullForkDialogVisible = false
                    codingCompactDialogVisible = false
                    codingSessionCreateDialogVisible = false
                    officeSessionCreateDialogVisible = false
                    appScope.launch { drawer.close() }
                    if (noticeOrigin == null) {
                        noticeOrigin = JSONObject(from).put("noticeAccount", owner).toString()
                        noticeHost = host
                    }
                    val office = notice.mode == "office"
                    val known = recentStore?.lastForTarget(target.id, notice.mode)?.takeIf { it.session == notice.sessionId }
                        ?: recent.find { it.target == target.id && it.mode == notice.mode && it.session == notice.sessionId }
                    val sameSession = (if (office) officeSessionId else codingSessionId) == notice.sessionId
                    navigation.openSession(known ?: RecentSession(target.id, target.label, notice.mode,
                        if (office) officeWorkspaceId else codingWorkspaceId.takeIf { sameSession },
                        if (office) officeWorkspaceTitle else codingWorkspaceTitle.takeIf { sameSession },
                        notice.sessionId, (if (office) officeSessionTitle else codingSessionTitle).takeIf { sameSession } ?: notice.label))
                    pendingConfirmed = false
                    foregroundRefreshToken += 1
                } else {
                    workError = failure
                    if (noticeOrigin == null) workspaceStateStore.clearNoticeDrafts(owner)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { workError = describeCloudError(e) } }
    }
    LaunchedEffect(signedIn) {
        if (!signedIn) {
            invitedComputer = ""
            dismissedRequests = arrayListOf()
            acceptingRequest = null
            invitationError = ""
            application.cloudNotices.logout()
            application.cancelDeviceSelection()
            if (deviceSnapshot.devices.isNotEmpty() || application.deviceSelection.state.value.switching) {
                try { saveCurrentWorkspace() } catch (_: Exception) { /* Keep the last durable draft. */ }
                application.deviceSelection.disconnect()
                deviceSnapshot = DeviceStoreSnapshot()
                try { deviceStore.save(deviceSnapshot) } catch (_: Exception) {
                    shellNotices = shellNotices.withNotice(LocalDataNotice, "无法清理本机保存的目标选择，请检查设备存储。")
                }
                restoreWorkspace(null, null)
                activeScreen = AppScreen.AddDevice.name
            }
        }
    }

    fun openCreatedOfficeSession(session: CodingSession) {
        officeWorkspaceId = session.workspaceId
        officeSessionId = session.id
        officeSessionTitle = session.title
        officeSessionListReloadToken += 1
        activeScreen = AppScreen.OfficeChat.name
    }

    fun copyAllCodingMessages() {
        clipboardManager.setPrimaryClip(
            ClipData.newPlainText(
                "MyCodex messages",
                copyAllMessagesText(codingChatMessages),
            ),
        )
    }

    fun copyAllOfficeMessages() {
        clipboardManager.setPrimaryClip(
            ClipData.newPlainText(
                "MyCodex office messages",
                copyAllMessagesText(officeChatMessages),
            ),
        )
    }

    fun showFullForkDialog() {
        codingTransient.forkTitle = "${codingSessionTitle ?: codingSessionId ?: "会话"} 分叉"
        codingFullForkDialogVisible = true
    }

    fun runFullFork(titleText: String) {
        val sessionId = codingSessionId
        val submittedTitle = titleText.trim()
        if (!canOperate || sessionId.isNullOrBlank() || submittedTitle.isBlank() || codingThreadOperationInProgress) {
            return
        }

        codingFullForkDialogVisible = false
        codingTransient.forkTitle = ""
        codingThreadOperationErrorText = null
        remoteScope.launch {
            codingThreadOperationInProgress = true
            val result = codingRepository.forkSession(
                sessionId = sessionId,
                title = submittedTitle,
                turnId = null,
                switchToCreatedSession = true,
            )
            codingThreadOperationInProgress = false
            if (result.state != CodingSessionOperationState.Completed) {
                codingThreadOperationErrorText =
                    threadOperationFailureText("完整分叉", result.errorCode ?: result.state.name.lowercase())
                return@launch
            }

            codingSessionListReloadToken += 1
            if (result.switchToCreatedSession && result.createdSession != null) {
                openCreatedCodingSession(result.createdSession)
            }
        }
    }

    fun runCompactContext() {
        val sessionId = codingSessionId
        if (!canOperate || sessionId.isNullOrBlank() || codingThreadOperationInProgress) {
            return
        }

        codingCompactDialogVisible = false
        codingThreadOperationErrorText = null
        remoteScope.launch {
            codingThreadOperationInProgress = true
            val result = codingRepository.compactSession(sessionId)
            codingThreadOperationInProgress = false
            if (result.state != CodingSessionOperationState.Completed) {
                codingThreadOperationErrorText =
                    threadOperationFailureText("压缩上下文", result.errorCode ?: result.state.name.lowercase())
            }
        }
    }

    fun resetCodingSessionDefaults() {
        val sessionId = codingSessionId
        if (!canOperate || sessionId.isNullOrBlank() || codingThreadOperationInProgress) {
            return
        }

        codingThreadOperationErrorText = null
        remoteScope.launch {
            codingThreadOperationInProgress = true
            val result = codingRepository.updateSessionSettings(
                CodingSessionSettingsUpdate(
                    sessionId = sessionId,
                    modelId = null,
                    reasoningEffort = null,
                    approvalMode = null,
                ),
            )
            codingThreadOperationInProgress = false
            if (result.state != CodingSessionSettingsUpdateState.Completed) {
                codingThreadOperationErrorText =
                    threadOperationFailureText("恢复默认", result.errorCode ?: result.state.name.lowercase())
            }
        }
    }

    fun toggleCodingPlanMode() {
        val sessionId = codingSessionId
        val current = codingPlanModeEnabled
        if (!canOperate || sessionId.isNullOrBlank() || current == null || codingPlanModeToggleInProgress || codingThreadOperationInProgress) {
            return
        }

        val next = !current
        remoteScope.launch {
            codingPlanModeToggleInProgress = true
            val result = codingRepository.updateSessionSettings(
                CodingSessionSettingsUpdate(
                    sessionId = sessionId,
                    updateModelSettings = false,
                    isPlanModeEnabled = next,
                ),
            )
            codingPlanModeToggleInProgress = false
            if (result.state == CodingSessionSettingsUpdateState.Completed) {
                codingPlanModeEnabled = next
                codingSessionListReloadToken += 1
            }
        }
    }

    fun resetOfficeSessionDefaults() {
        val sessionId = officeSessionId
        if (!canOperate || sessionId.isNullOrBlank() || officeOperationInProgress) {
            return
        }

        remoteScope.launch {
            officeOperationInProgress = true
            val result = officeRepository.updateSessionSettings(
                CodingSessionSettingsUpdate(
                    sessionId = sessionId,
                    modelId = null,
                    reasoningEffort = null,
                    approvalMode = null,
                ),
            )
            officeOperationInProgress = false
            if (result.state != CodingSessionSettingsUpdateState.Completed) workError = "恢复会话默认设置失败，请检查目标连接。"
        }
    }

    fun toggleOfficePlanMode() {
        val sessionId = officeSessionId
        val current = officePlanModeEnabled
        if (!canOperate || sessionId.isNullOrBlank() || current == null || officePlanModeToggleInProgress || officeOperationInProgress) {
            return
        }

        val next = !current
        remoteScope.launch {
            officePlanModeToggleInProgress = true
            val result = officeRepository.updateSessionSettings(
                CodingSessionSettingsUpdate(
                    sessionId = sessionId,
                    updateModelSettings = false,
                    isPlanModeEnabled = next,
                ),
            )
            officePlanModeToggleInProgress = false
            if (result.state == CodingSessionSettingsUpdateState.Completed) {
                officePlanModeEnabled = next
                officeSessionListReloadToken += 1
            }
        }
    }

    if (workError.isNotEmpty()) {
        fun dismissWorkError() { workError = ""; returnTargetUnavailable = false }
        TitledAlertDialog(onDismissRequest = ::dismissWorkError,
            title = "操作未完成", text = { Text(workError) },
            confirmButton = { TextButton(onClick = ::dismissWorkError) { Text("确定") } },
            dismissButton = if (returnTargetUnavailable && noticeOrigin != null) ({
                TextButton(onClick = {
                    // The original target's workspace was saved before switching to this notice.
                    noticeOrigin = null
                    noticeHost = null
                    dismissWorkError()
                    activeScreen = AppScreen.Main.name
                }) { Text("留在当前目标") }
            }) else null)
    }
    // Leaving a notice's target here ends its return context inside selectDevice.
    if (showTargets && signedIn) TargetChooser({ directory.peers() to directory.targets() }, currentDevice?.hostId, deviceUiState,
        onChoose = { target -> if (target.id == currentDevice?.hostId && canOperate) null else connectTarget(target) },
        userSwitching = userSelections > 0, membershipNotice = membershipNotice,
        onManage = {
            showTargets = false
            directoryOrigin = activeScreen
            directoryEntry = DirectoryEntry.TargetChooser
            activeScreen = AppScreen.AddDevice.name
        }, onClose = { showTargets = false; restoreTargetFocus = true })
    // The origin only describes the visit in progress; once My Computers is left any other way it is stale.
    LaunchedEffect(activeScreen) {
        if (activeScreen == AppScreen.AddDevice.name) {
            invitation = null
        } else {
            directoryOrigin = AppScreen.Main.name
            directoryEntry = DirectoryEntry.Other
        }
    }
    val rootPage = activeScreen == AppScreen.Main.name
    val workPage = rootPage && selectedDestination != MainTabDestination.Profile ||
        activeScreen in setOf(AppScreen.CodingChat.name, AppScreen.OfficeChat.name, AppScreen.CodingSessions.name)
    LaunchedEffect(restoreTargetFocus, showTargets, workPage) {
        if (restoreTargetFocus && !showTargets) {
            if (workPage && signedIn && !viewingFullMessage) {
                androidx.compose.runtime.withFrameNanos { }
                targetFocus.requestFocus()
                appView.requestComposeAccessibilityFocus(TargetButtonTag)
            }
            restoreTargetFocus = false
        }
    }
    WorkDrawer(drawer, signedIn && rootPage, menuFocus, pendingWork.size, currentDevice?.hostId, recent,
        onPage = { page ->
            appScope.launch {
                drawer.close()
                directoryOrigin = AppScreen.Main.name
                directoryEntry = if (page == AppScreen.AddDevice) DirectoryEntry.Drawer else DirectoryEntry.Other
                activeScreen = page.name
            }
        }, onRecent = { entry -> appScope.launch { drawer.close(); openRecent(entry) } },
        providersSupported = providersSupported,
        restoreMenuFocus = mainRestoreFocusTarget == AppFocusTarget.WorkMenu,
        onMenuFocusRestored = { if (mainRestoreFocusTarget == AppFocusTarget.WorkMenu) mainRestoreFocusTarget = null }) {
        Scaffold(
            modifier = modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                MyCodexTopBar(
                    title = if (viewingFullMessage) "完整消息" else title,
                    // A session title is often a whole sentence. The chat keeps the room it would take; TalkBack reads all of it.
                    dynamicTitle = !rootPage && activeScreen != AppScreen.CodingChat.name && activeScreen != AppScreen.OfficeChat.name,
                    ownsPageTitle = !rootPage || viewingFullMessage,
                    target = currentDevice?.displayName,
                    onTarget = if (workPage && signedIn && !viewingFullMessage) ({ showTargets = true }) else null,
                    announceTitleWithTarget = !rootPage,
                    targetFocus = targetFocus,
                    menuFocus = menuFocus,
                    onMenu = if (rootPage && signedIn) ({ appScope.launch { drawer.open() }; Unit }) else null,
                    onBack = if (canGoBack) {
                        { backDispatcher?.onBackPressed() ?: goBack() }
                    } else {
                        null
                    },
                    actions = {
                        sessionSave?.let { save -> TopBarTextAction("保存", "coding_session_settings_save", enabled = canOperate, onClick = save) }
                        val draft = windowsSettingsState.draft
                        val snapshot = windowsSettingsState.snapshot
                        if (draft != null && snapshot != null && !windowsSettingsState.loading && !windowsSettingsState.saving) {
                            val save: (() -> Unit)? = when (activeScreen) {
                                AppScreen.WindowsDefaultsSettings.name -> if (draft.defaultsUpdate(snapshot) != null) ({ windowsSettingsController.saveDefaults {} }) else null
                                AppScreen.WindowsCustomApprovalSettings.name -> if (draft.customApprovalUpdate(snapshot) != null) ({ windowsSettingsController.saveCustomApproval {} }) else null
                                AppScreen.WindowsOfficialSettings.name -> if (draft.officialUpdate(snapshot) != null) ({ windowsSettingsController.saveOfficial {} }) else null
                                else -> null
                            }
                            if (save != null) TopBarTextAction("保存", "target_settings_save", enabled = canOperate, onClick = save)
                        }
                        if (activeScreen == AppScreen.Main.name && selectedDestination == MainTabDestination.Office) {
                            TopBarTextAction(
                                text = "新建会话",
                                testTag = "app_top_bar_create",
                                onClick = { showCreateOfficeSessionDialog() },
                                enabled = canOperate && officeWorkspaceId != null && !officeSessionCreateInProgress,
                            )
                        }
                        if (activeScreen == AppScreen.CodingSessions.name && codingWorkspaceId != null) {
                            TopBarTextAction(
                                text = "新建会话",
                                testTag = "app_top_bar_create",
                                onClick = { showCreateCodingSessionDialog() },
                                enabled = canOperate && !codingSessionCreateInProgress,
                            )
                        }
                        if (!viewingFullMessage && activeScreen == AppScreen.CodingChat.name && codingSessionId != null) {
                            Box {
                                TopBarIconAction(R.drawable.ic_more_vert, "会话操作",
                                    onClick = { codingChatMenuExpanded = true }, modifier = Modifier.testTag("app_top_bar_more"))
                                DropdownMenu(
                                    expanded = codingChatMenuExpanded,
                                    onDismissRequest = { codingChatMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("活动列表") },
                                        enabled = canOperate,
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            showActivities = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("模型与权限") },
                                        enabled = canOperate,
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            activeScreen = AppScreen.CodingSessionSettings.name
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("恢复默认") },
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            resetCodingSessionDefaults()
                                        },
                                        enabled = canOperate && !codingThreadOperationInProgress,
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                when {
                                                    codingPlanModeEnabled == true -> "关闭计划模式"
                                                    codingPlanModeEnabled == false -> "开启计划模式"
                                                    else -> "计划模式"
                                                },
                                            )
                                        },
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            toggleCodingPlanMode()
                                        },
                                        enabled = canOperate && !codingThreadOperationInProgress &&
                                            !codingPlanModeToggleInProgress &&
                                            codingPlanModeEnabled != null,
                                    )
                                    DropdownMenuItem(
                                        text = { Text("复制已加载的消息") },
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            copyAllCodingMessages()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("完整分叉") },
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            showFullForkDialog()
                                        },
                                        enabled = canOperate && !codingThreadOperationInProgress,
                                    )
                                    DropdownMenuItem(
                                        text = { Text("压缩上下文") },
                                        onClick = {
                                            codingChatMenuExpanded = false
                                            codingCompactDialogVisible = true
                                        },
                                        enabled = canOperate && !codingThreadOperationInProgress,
                                    )
                                }
                            }
                        }
                        if (!viewingFullMessage && activeScreen == AppScreen.OfficeChat.name && officeSessionId != null) {
                            Box {
                                TopBarIconAction(R.drawable.ic_more_vert, "会话操作",
                                    onClick = { officeChatMenuExpanded = true }, modifier = Modifier.testTag("app_top_bar_more"))
                                DropdownMenu(
                                    expanded = officeChatMenuExpanded,
                                    onDismissRequest = { officeChatMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("活动列表") },
                                        enabled = canOperate,
                                        onClick = {
                                            officeChatMenuExpanded = false
                                            showActivities = true
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("模型与权限") },
                                        enabled = canOperate,
                                        onClick = {
                                            officeChatMenuExpanded = false
                                            activeScreen = AppScreen.OfficeSessionSettings.name
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("恢复默认") },
                                        onClick = {
                                            officeChatMenuExpanded = false
                                            resetOfficeSessionDefaults()
                                        },
                                        enabled = canOperate && !officeOperationInProgress,
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                when {
                                                    officePlanModeEnabled == true -> "关闭计划模式"
                                                    officePlanModeEnabled == false -> "开启计划模式"
                                                    else -> "计划模式"
                                                },
                                            )
                                        },
                                        onClick = {
                                            officeChatMenuExpanded = false
                                            toggleOfficePlanMode()
                                        },
                                        enabled = canOperate && !officeOperationInProgress &&
                                            !officePlanModeToggleInProgress &&
                                            officePlanModeEnabled != null,
                                    )
                                    DropdownMenuItem(
                                        text = { Text("复制已加载的消息") },
                                        onClick = {
                                            officeChatMenuExpanded = false
                                            copyAllOfficeMessages()
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (activeScreen == AppScreen.Main.name) {
                    MyCodexBottomNavigation(
                        selectedDestination = selectedDestination,
                        onDestinationSelected = { selectedRoute = it.route },
                    )
                }
            },
        ) { innerPadding ->
            when (activeScreen) {
                AppScreen.About.name -> AboutPage(updateState, diagnosticsShareStatus, updateController::checkManually, {
                    appScope.launch {
                            diagnosticsShareStatus = "正在整理诊断日志…"
                            try {
                                val shareIntent = withContext(Dispatchers.IO) {
                                    MobileDiagnostics.prepareShareIntent(context)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "分享 MyCodex 诊断日志"))
                                diagnosticsShareStatus = "已打开系统分享，请选择 QQ、微信或其他应用发送日志。"
                            } catch (error: Exception) {
                                MobileDiagnostics.warn("Diagnostics", "share_report_failed", error)
                                diagnosticsShareStatus = "无法分享诊断日志，请稍后重试。"
                            }
                        }
                }, innerPadding)
                AppScreen.Inbox.name -> InboxPage(directory, pendingWork,
                    inboxPendingEmptyText(currentDevice != null, canOperate, pendingConfirmed), currentDevice?.displayName, recent,
                    ::showRequest, { application.cloudNotices.open.value = it }, innerPadding,
                    application.cloudNotices.revision.collectAsState().value, foregroundResumeCount)
                AppScreen.CloudAccount.name, AppScreen.AddDevice.name -> if (!signedIn || activeScreen == AppScreen.CloudAccount.name) com.mycodex.mobile.cloud.CloudAccountPage(
                    application.cloudDirectory,signedIn,innerPadding,
                    purpose = accountPurpose, onPurposeChange = { accountPurpose = it },
                    onContinue = { activeScreen = AppScreen.AddDevice.name },
                    onLogout = { activeScreen = AppScreen.CloudAccount.name },
                    onBack = { if (signedIn) goBack() else (context as? android.app.Activity)?.finish() },
                    onAccountDeleted = { deleted ->
                        // Unbind first so the sign-out cleanup, ON_STOP and autosave cannot write the drafts back.
                        if (navigation.boundAccountId == deleted) {
                            restoreWorkspace(null, null, keepPage = true)
                            navigation.boundAccountId = null
                        }
                        noticeOrigin = null
                        noticeHost = null
                        recent = emptyList()
                        try {
                            DeviceWorkspaceStateStore.purgeAccount(context, deleted)
                            RecentSessions(context.getSharedPreferences("recent_sessions", Context.MODE_PRIVATE), deleted).purge()
                        } catch (_: Exception) {
                            shellNotices = shellNotices.withNotice(LocalDataNotice, "账号已注销，但无法清除本机保存的草稿和最近会话，请检查设备存储。")
                        }
                    },
                ) else CloudDirectoryPage(
                    directory = application.cloudDirectory,
                    initialComputer = invitedComputer,
                    onInitialComputerConsumed = { invitedComputer="" },
                    selection = deviceUiState,
                    currentTargetName = currentDevice?.displayName,
                    onConnect = { binding ->
                        selectDevice(ManagedDevice(binding, System.currentTimeMillis(), null))
                    },
                    contentPadding = innerPadding,
                    userSwitching = userSelections > 0,
                )
                AppScreen.UserCenter.name -> UserCenterPage(
                    deviceId = currentDevice?.id,
                    repository = userCenterRepository,
                    foregroundRefreshToken = foregroundRefreshToken,
                    contentPadding = innerPadding,
                )
                AppScreen.ModelProviders.name -> ModelProvidersPage(
                    controller = modelProvidersController,
                    connected = canOperate,
                    foregroundRefreshToken = foregroundRefreshToken,
                    contentPadding = innerPadding,
                )
                AppScreen.CodingSessions.name -> {
                    val workspaceId = codingWorkspaceId
                    if (workspaceId == null) {
                        activeScreen = AppScreen.Main.name
                    } else {
                        CodingSessionListPage(
                            canOperate = canOperate,
                            workspaceId = workspaceId,
                            workspaceTitle = codingWorkspaceTitle ?: workspaceId,
                            repository = codingRepository,
                            listState = codingSessionListState,
                            restoreFocusTarget = codingRestoreFocusTarget,
                            onFocusRestored = { codingRestoreFocusTarget = null },
                            externalStatusText = codingSessionCreateStatusText,
                            targetId = currentDevice?.id,
                            reloadToken = codingSessionListReloadToken,
                            foregroundRefreshToken = foregroundRefreshToken,
                            pendingSessionIds = pendingSessionIds,
                            onOpenSession = { session: CodingSession ->
                                codingSessionId = session.id
                                codingSessionTitle = session.title
                                codingSessionCreateStatusText = null
                                activeScreen = AppScreen.CodingChat.name
                            },
                            contentPadding = innerPadding,
                        )
                    }
                }
                AppScreen.CodingChat.name -> {
                    val sessionId = codingSessionId
                    if (sessionId == null) {
                        activeScreen = AppScreen.CodingSessions.name
                    } else key(currentDevice?.hostId, sessionId) {
                        CodingMessageListPage(
                            sessionId = sessionId,
                            deviceId = currentDevice?.id,
                            sessionTitle = codingSessionTitle ?: sessionId,
                            workspaceId = codingWorkspaceId,
                            repository = codingRepository,
                            contentPadding = innerPadding,
                            onFullMessage = { viewingFullMessage = it },
                            canOperate = canOperate,
                            pendingAction = {
                                requestInChat?.let { item -> WorkRow("待处理", item.title, !selectionState.switching) { showRequest(item) } }
                                if (!deviceUiState.connected) Text("目标尚未连接，草稿保留在这里。", Modifier.padding(horizontal = 16.dp))
                            },
                            onMessagesChanged = { codingChatMessages = it },
                            onSessionsChanged = { codingSessionListReloadToken += 1 },
                            onOpenCreatedSession = { openCreatedCodingSession(it) },
                            onMessageSent = notificationSounds::playMessageSent,
                            // The uncertain send landed: a deliberate repeat must get a new operation ID.
                            onSubmissionStarted = ::saveSubmissionNow,
                            foregroundRefreshToken = foregroundRefreshToken,
                            retainedDraft = codingTransient,
                        )
                    }
                }
                AppScreen.CodingSessionSettings.name -> {
                    val sessionId = codingSessionId
                    if (sessionId == null) {
                        activeScreen = AppScreen.CodingSessions.name
                    } else {
                        CodingSessionSettingsPage(
                            canOperate = canOperate,
                            onToolbarSave = { sessionSave = it },
                            sessionId = sessionId,
                            sessionTitle = codingSessionTitle ?: sessionId,
                            repository = codingRepository,
                            onSaved = {
                                activeScreen = AppScreen.CodingChat.name
                            },
                            contentPadding = innerPadding,
                        )
                    }
                }
                AppScreen.OfficeChat.name -> {
                    val sessionId = officeSessionId
                    if (sessionId == null) {
                        selectedRoute = MainTabDestination.Office.route
                        activeScreen = AppScreen.Main.name
                    } else key(currentDevice?.hostId, sessionId) {
                        CodingMessageListPage(
                            sessionId = sessionId,
                            deviceId = currentDevice?.id,
                            sessionTitle = officeSessionTitle ?: sessionId,
                            workspaceId = officeWorkspaceId,
                            repository = officeRepository,
                            contentPadding = innerPadding,
                            onFullMessage = { viewingFullMessage = it },
                            canOperate = canOperate,
                            pendingAction = {
                                requestInChat?.let { item -> WorkRow("待处理", item.title, !selectionState.switching) { showRequest(item) } }
                                if (!deviceUiState.connected) Text("目标尚未连接，草稿保留在这里。", Modifier.padding(horizontal = 16.dp))
                            },
                            onMessagesChanged = { officeChatMessages = it },
                            onSessionsChanged = { officeSessionListReloadToken += 1 },
                            onOpenCreatedSession = { openCreatedOfficeSession(it) },
                            onMessageSent = notificationSounds::playMessageSent,
                            // The uncertain send landed: a deliberate repeat must get a new operation ID.
                            onSubmissionStarted = ::saveSubmissionNow,
                            foregroundRefreshToken = foregroundRefreshToken,
                            retainedDraft = officeTransient,
                        )
                    }
                }
                AppScreen.OfficeSessionSettings.name -> {
                    val sessionId = officeSessionId
                    if (sessionId == null) {
                        selectedRoute = MainTabDestination.Office.route
                        activeScreen = AppScreen.Main.name
                    } else {
                        CodingSessionSettingsPage(
                            canOperate = canOperate,
                            onToolbarSave = { sessionSave = it },
                            sessionId = sessionId,
                            sessionTitle = officeSessionTitle ?: sessionId,
                            repository = officeRepository,
                            onSaved = {
                                activeScreen = AppScreen.OfficeChat.name
                            },
                            contentPadding = innerPadding,
                        )
                    }
                }
                AppScreen.WindowsSettings.name -> WindowsSettingsRootPage(
                    deviceName = currentDevice?.displayName,
                    state = windowsSettingsState,
                    restoreFocusTarget = windowsSettingsRestoreFocusTarget,
                    onFocusRestored = { windowsSettingsRestoreFocusTarget = null },
                    onOpenDefaults = {
                        activeScreen = AppScreen.WindowsDefaultsSettings.name
                    },
                    onOpenCustomApproval = {
                        activeScreen = AppScreen.WindowsCustomApprovalSettings.name
                    },
                    onOpenOfficial = {
                        activeScreen = AppScreen.WindowsOfficialSettings.name
                    },
                    onReload = { windowsSettingsController.load() },
                    contentPadding = innerPadding,
                )
                AppScreen.WindowsDefaultsSettings.name -> WindowsDefaultsSettingsPage(
                    toolbarOwnsSave = true,
                    state = windowsSettingsState,
                    controller = windowsSettingsController,
                    onSaved = {
                        windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.Defaults
                        activeScreen = AppScreen.WindowsSettings.name
                    },
                    contentPadding = innerPadding,
                )
                AppScreen.WindowsCustomApprovalSettings.name -> WindowsCustomApprovalSettingsPage(
                    toolbarOwnsSave = true,
                    state = windowsSettingsState,
                    controller = windowsSettingsController,
                    onSaved = {
                        windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.CustomApproval
                        activeScreen = AppScreen.WindowsSettings.name
                    },
                    contentPadding = innerPadding,
                )
                AppScreen.WindowsOfficialSettings.name -> WindowsOfficialSettingsPage(
                    toolbarOwnsSave = true,
                    state = windowsSettingsState,
                    controller = windowsSettingsController,
                    onSaved = {
                        windowsSettingsRestoreFocusTarget = WindowsSettingsFocusTarget.Official
                        activeScreen = AppScreen.WindowsSettings.name
                    },
                    contentPadding = innerPadding,
                )
                AppScreen.LocalSettings.name -> LocalSettingsPage(
                    themeMode = themeMode,
                    focusRequest = themeFocusRequest,
                    onFocusRestored = onThemeFocusRestored,
                    onThemeModeSelected = onThemeModeSelected,
                    notificationSoundSettings = notificationSoundSettings,
                    onNotificationSoundSettingChanged = { cue, enabled ->
                        if (notificationSounds.updateSetting(cue, enabled)) {
                            notificationSoundSettings = notificationSounds.currentSettings()
                            true
                        } else {
                            false
                        }
                    },
                    contentPadding = innerPadding,
                )
                else -> MainTabContent(
                    destination = selectedDestination,
                    currentDevice = currentDevice,
                    targetStatus = deviceUiState.statusText ?: if (currentDevice != null && !deviceUiState.connected) "目标尚未连接。" else null,
                    codingRepository = codingRepository,
                    officeRepository = officeRepository,
                    codingWorkspaceListState = codingWorkspaceListState,
                    officeSessionListState = officeSessionListState,
                    profileListState = profileListState,
                    canOperate = canOperate,
                    codingRestoreFocusTarget = codingRestoreFocusTarget,
                    officeRestoreFocusTarget = officeRestoreFocusTarget,
                    restoreFocusTarget = mainRestoreFocusTarget,
                    onFocusRestored = {
                        mainRestoreFocusTarget = null
                        codingRestoreFocusTarget = null
                        officeRestoreFocusTarget = null
                    },
                    onOpenCodingWorkspace = { workspace: CodingWorkspace ->
                        if (codingWorkspaceId != workspace.id) codingTransient.clearSessionCreateTitle()
                        codingWorkspaceId = workspace.id
                        codingWorkspaceTitle = workspace.name
                        codingSessionCreateStatusText = null
                        codingSessionCreateInProgress = false
                        codingSessionCreateDialogVisible = false
                        codingSessionListReloadToken = 0
                        activeScreen = AppScreen.CodingSessions.name
                    },
                    onOfficeWorkspaceResolved = { workspace: CodingWorkspace? ->
                        if (workspace != null && officeWorkspaceId != workspace.id) {
                            officeTransient.clearSessionCreateTitle()
                        }
                        if (workspace != null) {
                            officeWorkspaceId = workspace.id
                            officeWorkspaceTitle = workspace.name
                        }
                    },
                    onOpenOfficeSession = { session: CodingSession ->
                        officeSessionId = session.id
                        officeSessionTitle = session.title
                        officeSessionCreateStatusText = null
                        activeScreen = AppScreen.OfficeChat.name
                    },
                    officeSessionCreateStatusText = officeSessionCreateStatusText,
                    officeSessionListReloadToken = officeSessionListReloadToken,
                    foregroundRefreshToken = foregroundRefreshToken,
                    pendingSessionIds = pendingSessionIds,
                    onCloudAccountClick = { activeScreen = AppScreen.CloudAccount.name },
                    onLocalSettingsClick = { activeScreen = AppScreen.LocalSettings.name },
                    onAboutClick = { activeScreen = AppScreen.About.name },
                    identifier = identifier,
                    continueSession = currentDevice?.let { recentStore?.lastForTarget(it.hostId, "coding") },
                    onContinue = ::openRecent,
                    contentPadding = innerPadding,
                )
            }
        }
    }

    if (codingSessionCreateDialogVisible) {
        TitledAlertDialog(
            onDismissRequest = {
                if (!codingSessionCreateInProgress) {
                    codingSessionCreateDialogVisible = false
                    codingTransient.clearSessionCreateTitle()
                }
            },
            title = "新建会话",
            text = {
                OutlinedTextField(
                    value = codingTransient.sessionCreateTitle,
                    onValueChange = { codingTransient.sessionCreateTitle = it },
                    enabled = !codingSessionCreateInProgress,
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val submittedTitle = codingTransient.sessionCreateTitle.trim()
                        if (submittedTitle.isNotBlank()) {
                            codingSessionCreateDialogVisible = false
                            createCodingSession(submittedTitle)
                        }
                    },
                    enabled = canOperate && !codingSessionCreateInProgress &&
                        codingTransient.sessionCreateTitle.isNotBlank(),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        codingSessionCreateDialogVisible = false
                        codingTransient.clearSessionCreateTitle()
                    },
                    enabled = !codingSessionCreateInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (officeSessionCreateDialogVisible) {
        TitledAlertDialog(
            onDismissRequest = {
                if (!officeSessionCreateInProgress) {
                    officeSessionCreateDialogVisible = false
                    officeTransient.clearSessionCreateTitle()
                }
            },
            title = "新建会话",
            text = {
                OutlinedTextField(
                    value = officeTransient.sessionCreateTitle,
                    onValueChange = { officeTransient.sessionCreateTitle = it },
                    enabled = !officeSessionCreateInProgress,
                    label = { Text("标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val submittedTitle = officeTransient.sessionCreateTitle.trim()
                        if (submittedTitle.isNotBlank()) {
                            officeSessionCreateDialogVisible = false
                            createOfficeSession(submittedTitle)
                        }
                    },
                    enabled = canOperate && !officeSessionCreateInProgress &&
                        officeTransient.sessionCreateTitle.isNotBlank(),
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        officeSessionCreateDialogVisible = false
                        officeTransient.clearSessionCreateTitle()
                    },
                    enabled = !officeSessionCreateInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (codingFullForkDialogVisible) {
        val titleValid = codingTransient.forkTitle.trim().isNotEmpty()
        TitledAlertDialog(
            onDismissRequest = {
                if (!codingThreadOperationInProgress) {
                    codingFullForkDialogVisible = false
                    codingTransient.forkTitle = ""
                }
            },
            title = "完整分叉",
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("将从当前完整会话历史创建分叉。")
                    OutlinedTextField(
                        value = codingTransient.forkTitle,
                        onValueChange = { codingTransient.forkTitle = it },
                        enabled = !codingThreadOperationInProgress,
                        label = { Text("标题") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { runFullFork(codingTransient.forkTitle) },
                    enabled = canOperate && !codingThreadOperationInProgress && titleValid,
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        codingFullForkDialogVisible = false
                        codingTransient.forkTitle = ""
                    },
                    enabled = !codingThreadOperationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (codingCompactDialogVisible) {
        TitledAlertDialog(
            onDismissRequest = {
                if (!codingThreadOperationInProgress) {
                    codingCompactDialogVisible = false
                }
            },
            title = "压缩上下文",
            text = { Text("将请求 Windows 端压缩当前会话上下文。") },
            confirmButton = {
                TextButton(
                    onClick = { runCompactContext() },
                    enabled = canOperate && !codingThreadOperationInProgress,
                ) {
                    Text("压缩")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { codingCompactDialogVisible = false },
                    enabled = !codingThreadOperationInProgress,
                ) {
                    Text("取消")
                }
            },
        )
    }

    codingThreadOperationErrorText?.let { errorText ->
        ThreadOperationErrorDialog(text = errorText, onDismiss = { codingThreadOperationErrorText = null })
    }

    UpdateToastHost(
        message = updateState.toastMessage,
        onConsumed = updateController::consumeToastMessage,
    )

    if (updateState.updatePromptVisible && updatePromptAllowed) {
        val release = updateState.manifest?.app
        if (release != null) {
            UpdatePromptDialog(
                release = release,
                onLater = updateController::deferPrompt,
                onUpdateNow = updateController::beginUpdate,
            )
        }
    }

    if (canOperate && currentRequest != null) {
        val requestId = currentRequest.key.substringAfter('/')
        val later = { selectedRequest = null }
        when (currentRequest.key.substringBefore('/')) {
            "approval" -> if (remoteApprovalState.activeRequest?.requestId == requestId) RemoteApprovalDialog(remoteApprovalState, { remoteApprovalController?.respond(it, requestId) }, later)
            "plan" -> if (remotePlanExecutionState.activeRequest?.requestId == requestId) RemotePlanExecutionDialog(remotePlanExecutionState, { remotePlanExecutionController?.respond(it, requestId) }, later)
            "input" -> if (remoteToolInputState.activeRequest?.requestId == requestId) RemoteToolInputDialog(remoteToolInputState,
                { id, values -> remoteToolInputController?.updateAnswer(id, values, requestId) },
                { remoteToolInputController?.submit(requestId) }, { remoteToolInputController?.cancel(requestId) }, later)
        }
    }
}

@Composable
internal fun MyCodexTopBar(
    title: String,
    dynamicTitle: Boolean = false,
    onBack: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
    menuFocus: androidx.compose.ui.focus.FocusRequester? = null,
    target: String? = null,
    onTarget: (() -> Unit)? = null,
    announceTitleWithTarget: Boolean = true,
    ownsPageTitle: Boolean = true,
    targetFocus: androidx.compose.ui.focus.FocusRequester? = null,
    actions: @Composable () -> Unit = {},
) {
    var showFullDynamicTitle by remember(title, dynamicTitle) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_top_bar")
            .pageTitle(title.takeIf { ownsPageTitle }),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) TopBarIconAction(R.drawable.ic_arrow_back, "返回", onClick = onBack,
                    modifier = Modifier.testTag("app_top_bar_back"))
                else if (onMenu != null) TopBarIconAction(R.drawable.ic_menu, "打开工作导航", onClick = onMenu,
                    modifier = (menuFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                        .focusProperties { canFocus = true }.testTag(MenuButtonTag))
                val focus = targetFocus?.let { Modifier.focusRequester(it) } ?: Modifier
                val titleButton = if (onTarget != null) {
                    // Focusable in touch mode too, so closing the target chooser can return focus here.
                    focus.focusProperties { canFocus = true }.testTag(TargetButtonTag).clickable(onClickLabel = if (target == null) null else "切换目标", role = Role.Button, onClick = onTarget)
                        .clearAndSetSemantics {
                            if (ownsPageTitle && announceTitleWithTarget && target != null) heading()
                            contentDescription = when {
                                target == null -> "选择目标"
                                announceTitleWithTarget -> "$title，$target"
                                else -> "目标：$target"
                            }
                        }
                } else Modifier
                Column(Modifier.weight(1f).then(titleButton).padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = title,
                        modifier = Modifier
                            .testTag("app_top_bar_title")
                            .semantics { if (ownsPageTitle) heading() },
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                        maxLines = when {
                            !dynamicTitle -> 1
                            showFullDynamicTitle -> Int.MAX_VALUE
                            else -> 2
                        },
                        overflow = if (dynamicTitle) TextOverflow.Clip else TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (dynamicTitle && !showFullDynamicTitle && result.hasVisualOverflow) {
                                showFullDynamicTitle = true
                            }
                        },
                    )
                    // The arrow is part of the text and joined to its last word, so it follows that word when a name wraps.
                    if (onTarget != null) Text(
                        text = buildAnnotatedString {
                            append((target ?: "选择目标") + "\u2060")
                            appendInlineContent(TargetArrowId, "▾")
                        },
                        inlineContent = mapOf(TargetArrowId to InlineTextContent(
                            Placeholder(20.sp, 20.sp, PlaceholderVerticalAlign.TextCenter),
                        ) {
                            Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null,
                                modifier = Modifier.fillMaxSize(), tint = MaterialTheme.colorScheme.primary)
                        }),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Box(
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    actions()
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private const val TargetArrowId = "target_arrow"

@Composable
private fun TopBarIconAction(iconRes: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
        Icon(painterResource(iconRes), contentDescription = label, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun TopBarTextAction(
    text: String,
    testTag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .testTag(testTag)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Text(text)
    }
}

@Composable
private fun MyCodexBottomNavigation(
    selectedDestination: MainTabDestination,
    onDestinationSelected: (MainTabDestination) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bottom_navigation"),
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp)
                    .padding(vertical = 4.dp),
            ) {
                MainTabDestination.entries.forEach { destination ->
                    BottomNavigationButton(
                        destination = destination,
                        selected = destination == selectedDestination,
                        onClick = { onDestinationSelected(destination) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.BottomNavigationButton(
    destination: MainTabDestination,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 64.dp)
            .navigationTabTag(destination)
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .background(
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0f)
                    },
                    shape = MaterialTheme.shapes.extraLarge,
                )
                .padding(horizontal = 20.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(destination.iconRes),
                contentDescription = null,
                tint = contentColor,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = destination.label,
            color = contentColor,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else null,
            maxLines = 1,
        )
    }
}

private fun Modifier.navigationTabTag(destination: MainTabDestination): Modifier {
    return when (destination) {
        MainTabDestination.Coding -> testTag("tab_coding")
        MainTabDestination.Office -> testTag("tab_office")
        MainTabDestination.Profile -> testTag("tab_profile")
    }
}

private const val CreatingSessionStatus = "正在新建会话。"
private const val LocalDataNotice = "本机数据未清除"

private fun windowTitle(title: String, subject: String?): String =
    if (subject.isNullOrBlank()) title else "$title · $subject"

internal enum class AppScreen {
    CloudAccount,
    Inbox,
    About,
    Main,
    AddDevice,
    UserCenter,
    ModelProviders,
    CodingSessions,
    CodingChat,
    CodingSessionSettings,
    OfficeChat,
    OfficeSessionSettings,
    WindowsSettings,
    WindowsDefaultsSettings,
    WindowsCustomApprovalSettings,
    WindowsOfficialSettings,
    LocalSettings,
}

internal object AppFocusTarget {
    const val ProfileCloudAccount = "profile_cloud_account"
    const val ProfileLocalSettings = "profile_local_settings"
    const val ProfileAbout = "profile_about"
    /** The ☰ button, after Back from a page opened in the work drawer. */
    const val WorkMenu = "work_menu"
    const val CodingWorkspaceEmpty = "coding_workspace_empty"
    const val CodingSessionCreateButton = "coding_session_create_button"
    const val CodingWorkspacePrefix = "coding_workspace:"
    const val CodingSessionPrefix = "coding_session:"

    fun codingWorkspace(workspaceId: String): String {
        return CodingWorkspacePrefix + workspaceId
    }

    fun codingSession(sessionId: String): String {
        return CodingSessionPrefix + sessionId
    }
}

internal fun adjacentItemId(
    oldIds: List<String>,
    sourceId: String,
    newIds: List<String>,
): String? {
    if (newIds.isEmpty()) return null
    val sourceIndex = oldIds.indexOf(sourceId)
    if (sourceIndex < 0) return newIds.first()

    oldIds.drop(sourceIndex + 1).firstOrNull(newIds::contains)?.let { return it }
    oldIds.take(sourceIndex).asReversed().firstOrNull(newIds::contains)?.let { return it }
    return newIds[sourceIndex.coerceAtMost(newIds.lastIndex)]
}

@Composable
private fun MainTabContent(
    destination: MainTabDestination,
    currentDevice: ManagedDevice?,
    targetStatus: String?,
    codingRepository: CodingRemoteRepository,
    officeRepository: CodingRemoteRepository,
    codingWorkspaceListState: LazyListState,
    officeSessionListState: LazyListState,
    profileListState: LazyListState,
    canOperate: Boolean,
    codingRestoreFocusTarget: String?,
    officeRestoreFocusTarget: String?,
    restoreFocusTarget: String?,
    onFocusRestored: () -> Unit,
    onOpenCodingWorkspace: (CodingWorkspace) -> Unit,
    onOfficeWorkspaceResolved: (CodingWorkspace?) -> Unit,
    onOpenOfficeSession: (CodingSession) -> Unit,
    officeSessionCreateStatusText: String? = null,
    officeSessionListReloadToken: Int = 0,
    foregroundRefreshToken: Int = 0,
    pendingSessionIds: Set<String> = emptySet(),
    onCloudAccountClick: () -> Unit,
    onLocalSettingsClick: () -> Unit,
    onAboutClick: () -> Unit,
    identifier: String?, continueSession: RecentSession?,
    onContinue: (RecentSession) -> Unit,
    contentPadding: PaddingValues,
) {
    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        if (destination != MainTabDestination.Profile) {
            val hint = targetStatus ?: if (currentDevice == null) "点顶部的「选择目标」开始使用。" else null
            if (hint != null) Text(hint, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite })
            if (currentDevice == null) return@Column
        }
        when (destination) {
            MainTabDestination.Coding -> CodingWorkspaceListPage(
                canOperate = canOperate,
                currentDevice = currentDevice,
                continueTitle = continueSession?.title,
                onContinue = { continueSession?.let(onContinue) },
                repository = codingRepository,
                listState = codingWorkspaceListState,
                restoreFocusTarget = codingRestoreFocusTarget,
                onFocusRestored = onFocusRestored,
                onOpenWorkspace = onOpenCodingWorkspace,
                contentPadding = PaddingValues(0.dp),
            )
            MainTabDestination.Office -> OfficeSessionRootPage(
                canOperate = canOperate,
                currentDevice = currentDevice,
                repository = officeRepository,
                listState = officeSessionListState,
                restoreFocusTarget = officeRestoreFocusTarget,
                externalStatusText = officeSessionCreateStatusText,
                reloadToken = officeSessionListReloadToken,
                foregroundRefreshToken = foregroundRefreshToken,
                pendingSessionIds = pendingSessionIds,
                onWorkspaceResolved = onOfficeWorkspaceResolved,
                onFocusRestored = onFocusRestored,
                onOpenSession = onOpenOfficeSession,
                contentPadding = PaddingValues(0.dp),
            )
            MainTabDestination.Profile -> LazyColumn(Modifier.fillMaxSize(), state = profileListState,
                contentPadding = PaddingValues(16.dp)) {
                item { AppSettingsGroupItem(first = true, last = false) { ProfileActionRow("MyCodex 账号", maskIdentifier(identifier), "profile_cloud_account",
                    restoreFocusTarget == AppFocusTarget.ProfileCloudAccount, onFocusRestored, onCloudAccountClick) } }
                item { AppSettingsGroupItem(first = false, last = false) { ProfileActionRow("设置", "", "profile_local_settings_row",
                    restoreFocusTarget == AppFocusTarget.ProfileLocalSettings, onFocusRestored, onLocalSettingsClick) } }
                item { AppSettingsGroupItem(first = false, last = true) { ProfileActionRow("关于与帮助", "", "profile_about_row",
                    restoreFocusTarget == AppFocusTarget.ProfileAbout, onFocusRestored, onAboutClick) } }
            }
        }
    }
}

@Composable
private fun ProfileActionRow(
    title: String,
    body: String,
    testTag: String,
    restoreFocus: Boolean = false,
    onFocusRestored: () -> Unit = {},
    onClick: () -> Unit,
) {
    NativeAccessibleActionRow(
        title = title,
        body = body,
        testTag = testTag,
        restoreFocus = restoreFocus,
        onFocusRestored = onFocusRestored,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun DeviceStoreSnapshot.currentDevice(): ManagedDevice? {
    return devices.firstOrNull { it.id == currentDeviceId }
}

@Preview(showBackground = true)
@Composable
private fun MyCodexAppPreview() {
    MyCodexTheme(dynamicColor = false) {
        MyCodexApp(
            themeMode = ThemeMode.System,
            onThemeModeSelected = { true },
        )
    }
}
