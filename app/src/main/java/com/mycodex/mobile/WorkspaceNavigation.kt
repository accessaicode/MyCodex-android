package com.mycodex.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.mycodex.mobile.cloud.*
import com.mycodex.mobile.updates.AndroidUpdateUiState
import com.mycodex.mobile.devices.DeviceSelectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class PendingWork(val key: String, val session: String?, val title: String)

/** One click and one accessibility node for the whole row. */
@Composable
internal fun WorkRow(title: String, detail: String = "", enabled: Boolean = true, modifier: Modifier = Modifier,
                     destructive: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ListItem(headlineContent = { Text(title) },
        supportingContent = if (detail.isEmpty()) null else ({ Text(detail) }),
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            headlineColor = if (!enabled) scheme.onSurfaceVariant else if (destructive) scheme.error else scheme.onSurface,
        ),
        modifier = modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick))
}

@Composable
internal fun WorkDrawer(
    drawer: DrawerState, enabled: Boolean, menuFocus: FocusRequester, pending: Int, currentTargetId: String?, recent: List<RecentSession>,
    onPage: (AppScreen) -> Unit, onRecent: (RecentSession) -> Unit, providersSupported: Boolean = false,
    restoreMenuFocus: Boolean = false, onMenuFocusRestored: () -> Unit = {}, content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val modal = drawer.isOpen || drawer.targetValue == DrawerValue.Open || drawer.isAnimationRunning
    var returnMenuFocus by remember(drawer) { mutableStateOf(false) }
    // Input focus for keyboards, and TalkBack's focus too, as the native rows restore it.
    fun focusMenu() {
        menuFocus.requestFocus()
        view.requestComposeAccessibilityFocus(MenuButtonTag)
    }
    LaunchedEffect(modal, enabled) {
        if (modal) returnMenuFocus = true
        else if (returnMenuFocus) {
            returnMenuFocus = false
            if (enabled) {
                withFrameNanos { }
                focusMenu()
            }
        }
    }
    // Back from a page opened in this drawer returns focus to the menu button that opened it, once.
    LaunchedEffect(restoreMenuFocus, enabled, modal) {
        if (restoreMenuFocus && enabled && !modal) {
            withFrameNanos { }
            focusMenu()
            onMenuFocusRestored()
        }
    }
    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = enabled, drawerContent = {
        val firstAction = remember { FocusRequester() }
        val menuList = rememberLazyListState()
        LaunchedEffect(drawer.isOpen) {
            if (drawer.isOpen) {
                menuList.scrollToItem(0)
                withFrameNanos { }
                firstAction.requestFocus()
            }
        }
        ModalDrawerSheet {
            LazyColumn(state = menuList, modifier = Modifier.focusProperties {
                onExit = { if (drawer.isOpen) cancelFocusChange() }
            }.focusGroup()) {
                item { AppSettingsHeading(stringResource(R.string.navigation_menu), Modifier.padding(horizontal = 16.dp)) }
                item { WorkRow("任务提醒", if (pending > 0) "$pending 项待处理" else "",
                    modifier = Modifier.focusRequester(firstAction).focusProperties { canFocus = true }) { onPage(AppScreen.Inbox) } }
                item { WorkRow("我的电脑") { onPage(AppScreen.AddDevice) } }
                item { WorkRow("当前目标设置", enabled = currentTargetId != null) { onPage(AppScreen.WindowsSettings) } }
                item { WorkRow("模型账号与用量", enabled = currentTargetId != null) { onPage(AppScreen.UserCenter) } }
                // Offered only by computers that say they support it.
                if (providersSupported) item { WorkRow("模型提供商", enabled = currentTargetId != null) { onPage(AppScreen.ModelProviders) } }
                if (recent.isNotEmpty()) item { HorizontalDivider(); AppSettingsHeading("最近会话", Modifier.padding(horizontal = 16.dp)) }
                items(recent.take(3)) { row ->
                    WorkRow(row.title, if (row.target == currentTargetId) "" else row.targetName) { onRecent(row) }
                }
            }
        }
    }) {
        CompositionLocalProvider(LocalWorkSurfaceHidden provides modal) {
            Box(if (modal) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier) { content() }
        }
    }
    BackHandler(enabled = modal) { scope.launch { drawer.close() } }
}

internal fun describeCloudError(error: Exception): String =
    (error as? CloudError)?.userMessage() ?: "无法访问云服务，请检查网络并重试。"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TargetChooser(loadDirectory: suspend () -> Pair<List<CloudPeer>, List<CloudTarget>>, current: String?, selection: DeviceSelectionState,
                           onChoose: suspend (CloudTarget) -> String?, onManage: () -> Unit, onClose: () -> Unit,
                           // Only a switch the user started blocks choosing; a background reconnect yields to the choice.
                           userSwitching: Boolean = selection.switching, membershipNotice: String? = null) {
    val scope = rememberCoroutineScope()
    var peers by remember { mutableStateOf(emptyList<CloudPeer>()) }
    var targets by remember { mutableStateOf(emptyList<CloudTarget>()) }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var focusRestored by remember { mutableStateOf(false) }
    val latestLoad by rememberUpdatedState(loadDirectory)
    LaunchedEffect(error, membershipNotice) {
        if (error == membershipNotice) error = ""
    }
    LaunchedEffect(reload) {
        loading = true
        try {
            val result = latestLoad()
            peers = result.first
            targets = result.second
            error = ""
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = describeCloudError(e) }
        finally { loading = false }
    }
    val title = "切换目标"
    ModalBottomSheet(onDismissRequest = onClose, modifier = Modifier.semantics { paneTitle = title },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // Outside the list, so that a target chosen further down still shows and announces its progress.
        AppSettingsHeading(title, Modifier.padding(horizontal = 16.dp))
        if (loading || busy || selection.switching) LinearProgressIndicator(Modifier.fillMaxWidth())
        val progress = selection.statusText?.takeIf { busy && selection.switching }.orEmpty()
        if (progress.isNotBlank()) Text(progress, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite })
        // An error can be long and must scroll with the targets.
        val listState = rememberLazyListState()
        LaunchedEffect(error) { if (error.isNotEmpty()) listState.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding(), listState) {
            val message = error.ifEmpty { if (busy) "" else membershipNotice.orEmpty() }
            if (message.isNotBlank()) item {
                Text(message, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite })
                if (!busy && !loading && message != membershipNotice) TextButton(onClick = { reload++ }) { Text("重新加载") }
            }
            val computer = targets.find { it.id == current }?.computerId
            val paired = peers.filter { it.state == "approved" || it.limitedAccess }.sortedByDescending { it.id == computer }
            if (paired.isEmpty() && !loading && error.isBlank()) item { Text("还没有已配对的电脑。", Modifier.padding(16.dp)) }
            for (peer in paired) {
                val owned = targets.approvedFor(peer.id)
                val peerName = if (paired.count { it.name == peer.name } > 1) peer.label else peer.name
                item { AppSettingsHeading(peerName + if (peer.online) "" else " · 离线", Modifier.padding(horizontal = 16.dp)) }
                if (!peer.online) item { Text("请在这台电脑上打开 MyCodex。$PhoneWakeHint", Modifier.padding(horizontal = 16.dp)) }
                if (owned.isEmpty()) item { Text("在电脑上编辑目标，勾选“允许远程控制”。", Modifier.padding(16.dp)) }
                items(owned.sortedByDescending { it.id == current }, key = { it.id }) { target ->
                    val selected = target.id == current
                    NativeAccessibleActionRow(title = target.displayName, body = if (selected) "✓ 当前目标" else "",
                        contentDescription = if (selected) "${target.displayName}，当前目标" else target.displayName,
                        testTag = "target_${target.id}", enabled = peer.online && !busy && !userSwitching,
                        restoreFocus = target.id == current && !focusRestored, onFocusRestored = { focusRestored = true },
                        modifier = Modifier.fillMaxWidth(), onClick = {
                        if (!busy) {
                            busy = true
                            error = ""
                            scope.launch {
                                try {
                                    val failure = onChoose(target)
                                    if (failure == null) onClose() else error = failure
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { error = describeCloudError(e) }
                                finally { busy = false }
                            }
                        }
                    })
                }
            }
            item { WorkRow("管理电脑", "配对与授权", !busy && !userSwitching) { onManage() } }
        }
    }
}

/** The reminders read so far. Reads wait for each other: one that is cancelled halfway must not swallow the next. */
@Stable
internal class NoticeFeed(private val directory: CloudDirectory) {
    var notices by mutableStateOf(emptyList<CloudNotice>()); private set
    var targets by mutableStateOf(emptyList<CloudTarget>()); private set
    var next by mutableLongStateOf(0L); private set
    var error by mutableStateOf(""); private set
    var loading by mutableStateOf(false); private set
    private val reading = Mutex()

    /**
     * Reads the newest reminders. Older ones already on the page stay while the two still meet, except those of a
     * target that is no longer shared, which Cloud leaves out as well.
     */
    suspend fun refresh() = read {
        val (page, cursor) = directory.notices(0)
        val shared = targets.filter { it.grant == "approved" }.mapTo(mutableSetOf()) { it.id }
        val older = notices.filter { it.targetId in shared }
        val known = older.mapTo(mutableSetOf()) { it.historyKey }
        val meets = cursor > 0 && page.any { it.historyKey in known }
        notices = (if (meets) page + older else page).distinctBy { it.historyKey }
        if (!meets) next = cursor
    }

    suspend fun loadOlder() = read {
        if (next == 0L) return@read
        val (page, cursor) = directory.notices(next)
        notices = (notices + page).distinctBy { it.historyKey }
        next = cursor
    }

    private suspend fun read(page: suspend () -> Unit) = reading.withLock {
        loading = true
        try {
            targets = directory.targets()
            page()
            error = ""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = describeCloudError(e) }
        finally { loading = false }
    }
}

@Composable
internal fun InboxPage(directory: CloudDirectory, pending: List<PendingWork>, pendingEmptyText: String, targetName: String?,
                       recent: List<RecentSession>, onPending: (PendingWork) -> Unit,
                       onNotice: (CloudNotice) -> Unit, padding: PaddingValues, noticeRevision: Long, resumeCount: Int) {
    val owner by directory.sessions.accountId.collectAsState()
    val feed = remember(directory, owner) { NoticeFeed(directory) }
    val notices = feed.notices
    val scope = key(owner) { rememberCoroutineScope() }
    LaunchedEffect(feed, noticeRevision, resumeCount) { if (owner != null) feed.refresh() }
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item { AppSettingsHeading("待处理", Modifier.padding(bottom = 8.dp)) }
        if (pending.isEmpty()) item { Text(pendingEmptyText, Modifier.padding(16.dp)) }
        itemsIndexed(pending, key = { _, item -> item.key }) { index, item ->
            AppSettingsGroupItem(index == 0, index == pending.lastIndex) {
                WorkRow(item.title, targetName.orEmpty()) { onPending(item) }
            }
        }
        for ((heading, events) in listOf("已完成" to notices.filter { it.kind == "completed" },
            "其他目标与历史提醒" to notices.filter { it.kind != "completed" })) {
            if (events.isNotEmpty()) {
                item { AppSettingsHeading(heading, Modifier.padding(top = 8.dp, bottom = 8.dp)) }
                itemsIndexed(events, key = { _, notice -> notice.historyKey }) { index, notice ->
                    val target = feed.targets.find { it.id == notice.targetId }
                    val session = recent.find { it.target == notice.targetId && it.session == notice.sessionId && it.mode == notice.mode }
                    val time = notice.occurredAt?.let { value -> runCatching {
                        java.time.Instant.parse(value).atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                    }.getOrNull() }
                    val location = target?.let { "${it.computer} · ${it.displayName}" } ?: session?.targetName ?: "目标已停止共享"
                    val event = if (notice.kind == "approval") "历史审批提醒" else "任务已完成"
                    AppSettingsGroupItem(index == 0, index == events.lastIndex) {
                        WorkRow(session?.title ?: event, listOfNotNull(event.takeIf { session != null }, location, time).joinToString(" · "),
                            target?.grant == "approved") { onNotice(notice) }
                    }
                }
            }
        }
        if (feed.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        // Opening the page, returning to the app and a new reminder all read the list again; only a failure needs a hand.
        if (feed.error.isNotBlank()) {
            item { Text(feed.error, Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
            item { TextButton(onClick = { scope.launch { feed.refresh() } }, enabled = !feed.loading) { Text("重新加载") } }
        }
        if (feed.next > 0) item { TextButton(onClick = { scope.launch { feed.loadOlder() } }, enabled = !feed.loading) { Text("更早的提醒") } }
    }
}

internal fun maskIdentifier(value: String?): String {
    if (value.isNullOrBlank()) return "账号与安全"
    return if ('@' in value) value.take(1) + "***@" + value.substringAfter('@')
        else if (value.length >= 7) value.take(3) + "****" + value.takeLast(4) else "已登录账号"
}

@Composable
internal fun AboutPage(update: AndroidUpdateUiState, diagnostics: String?,
                       check: () -> Unit, share: () -> Unit, padding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
        item { AppSettingsHeading("MyCodex " + update.installed.versionName, Modifier.padding(bottom = 8.dp)) }
        // Check results are one-time Toasts; the heading names the installed version, so the row never re-announces status.
        item { AppSettingsGroupItem(first = true, last = false) { WorkRow("检查更新", onClick = check) } }
        item { AppSettingsGroupItem(first = false, last = true) { WorkRow("分享诊断日志", diagnostics.orEmpty(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, onClick = share) } }
    }
}

/** A selection the user superseded (navigated away, started another switch, pressed Back) ends without a message. */
internal const val SelectionCancelledSilently = ""

/** Text for a failed selection. Failures caused by the user moving on stay silent instead of opening an error dialog. */
internal fun selectionFailureText(stillWanted: Boolean, state: DeviceSelectionState, hostId: String): String =
    if (!stillWanted) SelectionCancelledSilently
    else state.statusText?.takeIf { !state.switching && state.targetHostId == hostId } ?: "连接未完成，请重试。"

internal enum class NoticeContextChange { Keep, Clear, PreserveOriginThenClear }

/**
 * A target change outside the notice flow (My Computers, recent sessions, the target chooser, ended access) ends the
 * notice's return context; otherwise a later Back from any chat would reconnect the origin or disconnect the new target.
 * The origin's drafts are written into the origin's own workspace record first unless that record already holds them.
 * Leaving the notice's own host always rewrites that record with the notice workspace, so it is never trusted then.
 */
internal fun noticeContextAfterTargetChange(
    noticeOpen: Boolean,
    partOfNoticeFlow: Boolean,
    previousHost: String?,
    nextHost: String?,
    originHost: String?,
    originDraftsSaved: () -> Boolean,
): NoticeContextChange = when {
    !noticeOpen || partOfNoticeFlow || previousHost == nextHost -> NoticeContextChange.Keep
    originHost == null -> NoticeContextChange.Clear
    originHost == previousHost -> NoticeContextChange.PreserveOriginThenClear
    originDraftsSaved() -> NoticeContextChange.Clear
    else -> NoticeContextChange.PreserveOriginThenClear
}

internal enum class BackDuringSwitch { Navigate, CancelAndNavigate, CancelAndStay }

/**
 * Back cancels a switch the user started; outside My Computers it stays, because that switch navigates when it lands.
 * An automatic reconnect of the current target never swallows Back and keeps running; a later user switch preempts it.
 */
internal fun backDuringSwitch(switching: Boolean, userStarted: Boolean, onDirectory: Boolean): BackDuringSwitch = when {
    !switching || !userStarted -> BackDuringSwitch.Navigate
    onDirectory -> BackDuringSwitch.CancelAndNavigate
    else -> BackDuringSwitch.CancelAndStay
}

/** How My Computers was opened, so Back can return focus to the control that opened it. */
internal object DirectoryEntry {
    const val Drawer = "drawer"
    const val TargetChooser = "target_chooser"
    const val Other = ""
}

internal enum class BackFocus { None, WorkMenu, TargetButton, ProfileAbout }

/** Where focus returns after Back leaves [screen]. Pages opened from the work drawer return to its menu button. */
internal fun focusAfterBack(screen: String, directoryEntry: String): BackFocus = when (screen) {
    AppScreen.Inbox.name, AppScreen.UserCenter.name, AppScreen.ModelProviders.name, AppScreen.WindowsSettings.name -> BackFocus.WorkMenu
    AppScreen.About.name -> BackFocus.ProfileAbout
    AppScreen.AddDevice.name -> when (directoryEntry) {
        DirectoryEntry.Drawer -> BackFocus.WorkMenu
        DirectoryEntry.TargetChooser -> BackFocus.TargetButton
        else -> BackFocus.None
    }
    else -> BackFocus.None
}

/** My Computers lists invitations inline, and the account page may be signing out or deleting the account. */
internal fun invitationsSurfaceOn(screen: String): Boolean =
    screen != AppScreen.AddDevice.name && screen != AppScreen.CloudAccount.name

/** Empty inbox text that does not claim "no pending requests" before the current target has been checked. */
internal fun inboxPendingEmptyText(hasTarget: Boolean, connected: Boolean, confirmed: Boolean): String = when {
    !hasTarget -> "尚未选择目标，没有可显示的待处理请求。"
    !connected -> "目标未连接，暂时无法确认待处理请求。"
    !confirmed -> "尚未确认当前目标的待处理请求。"
    else -> "当前连接暂无待处理请求"
}

/**
 * Whether a resume may open MyCodex on the computer for the current target. Only opening the app or coming back to it
 * counts, not a screen rebuilt for a new theme or rotation; a switch or an opened notice brings its own permission.
 * A connection that is kept needs none, and an unused one would let a retry reopen what is closed later.
 */
internal fun resumeMayWake(leftScreen: Boolean, switching: Boolean, noticeOpen: Boolean, keepsConnection: Boolean) =
    leftScreen && !switching && !noticeOpen && !keepsConnection

/**
 * One background reconnect attempt. A user switch preempts it by cancelling only the selection inside it; that
 * counts as a failed attempt so the retry loop keeps going. Cancellation of the loop itself still stops it.
 */
internal suspend fun survivingPreemption(attempt: suspend () -> Boolean): Boolean = try {
    attempt()
} catch (cancelled: CancellationException) {
    currentCoroutineContext().ensureActive()
    false
}

/**
 * Handles an opened notice and then clears it, also when Back cancelled its switch. It stays open only if this
 * handler itself was cancelled (recreation or a newer notice), so the next handler can take it over.
 */
internal suspend fun <T : Any> MutableStateFlow<T?>.handleOpened(item: T, handle: suspend () -> Unit) {
    try {
        handle()
    } finally {
        if (currentCoroutineContext().isActive) compareAndSet(item, null)
    }
}

internal enum class NoticeBack { Normal, ReturnToOrigin, ForgetThenNormal }

/**
 * Back from a chat opened by a notice returns to the page before it. Without its draft backup (cleared by a switch
 * that finished after the state was saved, or another account's context) the context is dropped and Back works normally.
 */
internal fun noticeBack(noticeOrigin: String?, owner: String?, onChat: Boolean, readDrafts: () -> JSONObject?): NoticeBack {
    if (noticeOrigin == null || owner == null || !onChat) return NoticeBack.Normal
    val sameAccount = try { JSONObject(noticeOrigin).optString("noticeAccount") == owner } catch (_: org.json.JSONException) { false }
    val drafts = if (sameAccount) try { readDrafts() } catch (_: Exception) { null } else null
    return if (drafts == null) NoticeBack.ForgetThenNormal else NoticeBack.ReturnToOrigin
}

/**
 * Whether the background loop should try to reconnect [targetHost] now. Only the current, unconnected target is retried;
 * a failed switch to another target leaves that target in [DeviceSelectionState.targetHostId] with its error, which the
 * chooser or dialog already showed, and must not stop the current target from reconnecting.
 */
internal fun shouldReconnectInBackground(state: DeviceSelectionState, targetHost: String, noticeOpen: Boolean, owned: Boolean): Boolean =
    !noticeOpen && owned && !state.switching && !state.connected && state.currentHostId == targetHost

/** A one-time shell message. Messages with the same title are combined rather than replacing each other. */
internal fun List<Pair<String, String>>.withNotice(title: String, text: String): ArrayList<Pair<String, String>> {
    val notices = ArrayList(this)
    val index = notices.indexOfFirst { it.first == title }
    if (index < 0) notices += title to text
    else if (text !in notices[index].second.split('\n')) notices[index] = title to notices[index].second + "\n" + text
    return notices
}

internal const val DraftNotKeptTitle = "草稿未全部保留"

/** Names the modes whose pre-notice draft was not kept because the notice conversation of that mode also had one. */
internal fun draftNotKeptText(modes: List<String>): String {
    val names = modes.joinToString("和") { if (it == "office") MainTabDestination.Office.label else MainTabDestination.Coding.label }
    return "提醒前在${names}中未发送的草稿未保留：提醒打开的${names}会话里也有未发送的草稿，已保留这一份。"
}

/** Test tags of the top-bar controls that focus returns to; also used to move TalkBack's focus there. */
internal const val MenuButtonTag = "app_top_bar_menu"
internal const val TargetButtonTag = "app_top_bar_target"
