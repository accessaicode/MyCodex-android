package com.mycodex.mobile

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wiring inside composables that the pure decision tests cannot reach. */
class ShellReviewSourceContractTest {
    private val app = read("src/main/java/com/mycodex/mobile/MyCodexApp.kt")

    @Test fun noticeContextEndsWheneverASwitchOutsideTheNoticeLandsOrAccessEnds() {
        val select = app.substringAfter("suspend fun selectDevice(").substringBefore("suspend fun connectTarget(")
        assertTrue(select.contains("noticeContextAfterTargetChange("))
        assertTrue(select.contains("partOfNoticeFlow = notice != null || returningFromNotice"))
        assertTrue(select.indexOf("saveCurrentWorkspace()") < select.indexOf("preserveNoticeOrigin("))
        assertTrue(select.contains("if (noticeChange != NoticeContextChange.Keep) leaveNoticeContext(device.tenantId)"))
        val accessEnded = app.substringAfter("val reason = when {").substringBefore("accessNotice = reason")
        assertTrue(accessEnded.contains("noticeContextAfterTargetChange("))
        assertTrue(accessEnded.contains("leaveNoticeContext(owner)"))
        assertTrue(app.contains("connectTarget(target, returningFromNotice = true)"))
        val chooser = app.substringAfter("TargetChooser({").substringBefore("onManage")
        assertFalse("the chooser no longer has its own partial clearing", chooser.contains("hasSavedNoticeDrafts"))
    }

    @Test fun userSelectionsAreCountedAndPreemptTheBackgroundReconnect() {
        val select = app.substringAfter("suspend fun selectDevice(").substringBefore("suspend fun connectTarget(")
        assertTrue(select.contains("if (selection.state.value.switching && userSelections == 0) application.cancelDeviceSelection()"))
        assertTrue(select.contains("userSelections += 1"))
        assertTrue(select.contains("finally { userSelections -= 1 }"))
        assertTrue(select.contains("return selectionFailureText(wanted(), selection.state.value, device.hostId)"))
        assertTrue(app.contains("backDuringSwitch(application.deviceSelection.state.value.switching, userSelections > 0, onDirectory)"))
        val recent = app.substringAfter("fun openRecent(").substringBefore("LaunchedEffect(Unit)")
        assertTrue(recent.contains("if (recentOpening) return"))
        assertTrue(recent.contains("finally { recentOpening = false }"))
    }

    @Test fun staleStatusIsClearedAndCancelledCreatesDoNotStick() {
        val refresh = app.substringAfter("pendingConfirmed = pending != null").substringBefore("LaunchedEffect(")
        assertTrue(refresh.contains("application.deviceSelection.clearStatus(hostId)"))
        val reset = app.substringAfter("LaunchedEffect(remoteScope) {").substringBefore("val identifier")
        assertTrue(reset.contains("if (codingSessionCreateStatusText == CreatingSessionStatus) codingSessionCreateStatusText = null"))
        assertTrue(reset.contains("if (officeSessionCreateStatusText == CreatingSessionStatus) officeSessionCreateStatusText = null"))
        val restore = app.substringAfter("fun restoreWorkspace(").substringBefore("var initialDirectoryChecked")
        assertTrue(restore.contains("codingChatMenuExpanded = false"))
        assertTrue(restore.contains("officeChatMenuExpanded = false"))
    }

    @Test fun dialogsSurviveRecreationAndHoldBackTheUpdatePrompt() {
        assertTrue(app.contains("var accessNotice by rememberSaveable { mutableStateOf(\"\") }"))
        assertTrue(app.contains("var returnTargetUnavailable by rememberSaveable(account)"))
        assertTrue(app.contains("var selectedRequest by rememberSaveable(currentDevice?.hostId, selectionState.generation)"))
        val gate = app.substringAfter("val updatePromptAllowed =").substringBefore("SideEffect")
        listOf("visibleInvitation == null", "accessNotice.isEmpty()", "codingThreadOperationErrorText == null", "workError.isEmpty()")
            .forEach { assertTrue(it, gate.contains(it)) }
    }

    @Test fun invitationPollingIgnoresNavigationAndSkipsAccountAndDirectoryPages() {
        assertTrue(app.contains("LaunchedEffect(account, identity?.deviceId, currentDevice, lifecycleOwner) {"))
        assertFalse(app.contains("LaunchedEffect(account, identity?.deviceId, currentDevice, activeScreen"))
        assertTrue(app.contains("val visibleInvitation = invitation?.takeIf { invitationsSurfaceOn(activeScreen) }"))
        assertTrue(app.contains("visibleInvitation?.let { peer ->"))
        val dialog = app.substringAfter("title = \"电脑请求连接\"").substringBefore("confirmButton")
        assertTrue(dialog.contains("if (invitationDenied) membershipNotice.orEmpty() else invitationError"))
        assertTrue(dialog.contains("Text(message"))
        assertTrue(dialog.contains("liveRegion = LiveRegionMode.Polite"))
    }

    @Test fun focusReturnsToTheTargetButtonMenuAndAboutRow() {
        assertTrue(app.contains("focus.focusProperties { canFocus = true }.testTag(TargetButtonTag).clickable(onClickLabel = if (target == null) null else \"切换目标\", role = Role.Button, onClick = onTarget)"))
        assertTrue(app.contains("restoreFocusTarget == AppFocusTarget.ProfileAbout, onFocusRestored, onAboutClick"))
        assertTrue(app.contains("restoreMenuFocus = mainRestoreFocusTarget == AppFocusTarget.WorkMenu"))
        val back = app.substringAfter("fun goBack()").substringBefore("BackHandler(")
        assertTrue(back.contains("focusAfterBack(activeScreen, directoryEntry)"))
        val manage = app.substringAfter("onManage = {").substringBefore("onClose")
        assertTrue(manage.contains("directoryEntry = DirectoryEntry.TargetChooser"))
        val drawer = read("src/main/java/com/mycodex/mobile/WorkspaceNavigation.kt")
            .substringAfter("internal fun WorkDrawer(").substringBefore("ModalNavigationDrawer(")
        assertTrue(drawer.contains("if (restoreMenuFocus && enabled && !modal)"))
        assertTrue(drawer.contains("onMenuFocusRestored()"))
    }

    @Test fun myComputersOriginNeverOutlivesTheVisit() {
        val reset = app.substringAfter("LaunchedEffect(activeScreen) {").substringBefore("val rootPage")
        assertTrue(reset.contains("directoryOrigin = AppScreen.Main.name"))
        assertTrue(reset.contains("invitation = null"))
        val accept = app.substringAfter("fun respond(allow: Boolean)").substringBefore("TitledAlertDialog(")
        assertTrue(accept.indexOf("directoryOrigin = origin") in 0 until accept.indexOf("activeScreen = AppScreen.AddDevice.name"))
    }

    @Test fun accountDeletionPurgesLocalDataAfterUnbinding() {
        val account = read("src/main/java/com/mycodex/mobile/cloud/CloudAccountPage.kt")
        val delete = account.substringAfter("val deleted = accountId").substringBefore("onLogout()")
        assertTrue(delete.indexOf("directory.deleteAccount()") < delete.indexOf("onAccountDeleted(deleted)"))
        val purge = app.substringAfter("onAccountDeleted = { deleted ->").substringBefore(") else CloudDirectoryPage(")
        assertTrue(purge.indexOf("navigation.boundAccountId = null") < purge.indexOf("DeviceWorkspaceStateStore.purgeAccount(context, deleted)"))
        assertTrue(purge.contains(".purge()"))
    }

    @Test fun wordingAndAnnouncementsMatchTheSpec() {
        assertTrue(app.contains("windowTitle(\"当前目标设置\", currentDevice?.displayName)"))
        assertFalse(app.contains("当前设备设置"))
        val navigation = read("src/main/java/com/mycodex/mobile/WorkspaceNavigation.kt")
        val about = navigation.substringAfter("internal fun AboutPage(").substringBefore("分享诊断日志")
        assertFalse("the update row never shows update status", about.contains("statusText"))
        assertFalse(about.substringAfter("检查更新").contains("liveRegion"))
        assertTrue(about.contains("AppSettingsHeading(\"MyCodex \" + update.installed.versionName"))
        assertTrue("the version is named once, by the heading", about.contains("WorkRow(\"检查更新\", onClick = check)"))
        assertFalse(about.contains("当前版本"))
        assertTrue(navigation.contains("if (pending.isEmpty()) item { Text(pendingEmptyText"))
        val settings = read("src/main/java/com/mycodex/mobile/LocalSettingsPage.kt")
        assertTrue(settings.indexOf("AppSettingsHeading(\"主题\")") in 0 until settings.indexOf("ThemeSettingsGroup(\n"))
        val account = read("src/main/java/com/mycodex/mobile/cloud/CloudAccountPage.kt")
        val clear = account.substringAfter("LaunchedEffect(status) {")
        assertTrue(clear.contains("if (status == PASSWORD_UPDATED)"))
        assertTrue(clear.contains("status = \"\""))
        val directory = read("src/main/java/com/mycodex/mobile/cloud/CloudDirectoryPage.kt")
        assertTrue(directory.contains("if (loaded) Text(\"请在电脑上打开 MyCodex，并登录同一账号。\")"))
        assertTrue(directory.contains("Text(\"正在读取电脑列表…\")"))
    }

    @Test fun reReviewWiring() {
        // P1-A: the origin is only written back when that loses nothing, and a dropped pre-notice draft is reported.
        val preserve = app.substringAfter("fun preserveNoticeOrigin(").substringBefore("suspend fun selectDevice(")
        assertTrue(preserve.indexOf("mergeNoticeOrigin(") < preserve.indexOf("workspaceStateStore.save("))
        assertTrue(preserve.contains("merge.record?.let { workspaceStateStore.save(owner, originHost, it) }"))
        assertTrue(app.contains("if (droppedModes.isNotEmpty()) shellNotices = shellNotices.withNotice(DraftNotKeptTitle, draftNotKeptText(droppedModes))"))
        // P2-B: pickers are blocked only by a switch the user started.
        assertTrue(app.substringAfter("TargetChooser({").substringBefore("onManage").contains("userSwitching = userSelections > 0"))
        assertTrue(app.substringAfter("else CloudDirectoryPage(").substringBefore("AppScreen.UserCenter.name").contains("userSwitching = userSelections > 0"))
        val navigation = read("src/main/java/com/mycodex/mobile/WorkspaceNavigation.kt")
        val chooser = navigation.substringAfter("internal fun TargetChooser(").substringBefore("internal fun InboxPage(")
        assertFalse(chooser.contains("!selection.switching"))
        val directory = read("src/main/java/com/mycodex/mobile/cloud/CloudDirectoryPage.kt")
        assertTrue(directory.contains("val enabled = !busy && !userSwitching"))
        assertFalse(directory.contains("latestSelection.switching"))
        // P2-C: the background loop survives preemption and waits for a user switch to settle.
        val loop = app.substringAfter("retryConnectionUntilDone {").substringBefore("LifecycleEventEffect(Lifecycle.Event.ON_RESUME)")
        assertTrue(loop.indexOf("state.first { !it.switching }") < loop.indexOf("survivingPreemption {"))
        // P2-D / P2-E
        assertTrue(app.contains("application.cloudNotices.open.handleOpened(notice) {"))
        assertFalse(app.contains("checkNotNull(workspaceStateStore.noticeDrafts(owner))"))
        assertTrue(app.substringAfter("fun goBack()").substringBefore("BackHandler(").contains("NoticeBack.ForgetThenNormal"))
        val autosave = app.substringAfter("snapshotFlow {").substringBefore("fun leaveNoticeContext(")
        assertTrue(autosave.contains("userSelections == 0"))
        // P2-F
        assertFalse(app.contains("accessNotice = \"账号已"))
        assertTrue(app.contains("shellNotices.isEmpty() &&"))
        val settings = read("src/main/java/com/mycodex/mobile/LocalSettingsPage.kt")
        assertTrue(settings.indexOf("AppSettingsHeading(\"通知\")") in 0 until settings.indexOf("WorkRow(\"系统通知\""))
        val reselect = app.substringAfter("LaunchedEffect(currentRequest?.key, activeRequestId) {").substringBefore("var invitation by")
        assertTrue(reselect.contains("showRequest(item)"))
        assertTrue(reselect.contains("selectedRequest = null"))
    }

    @Test fun finalReviewWiring() {
        // P2-3: the loop retries the current target whatever target a failed switch left in targetHostId.
        val loop = app.substringAfter("retryConnectionUntilDone {").substringBefore("LifecycleEventEffect(Lifecycle.Event.ON_RESUME)")
        assertTrue(loop.contains("shouldReconnectInBackground("))
        assertFalse(loop.contains("targetHostId"))
        // P2-5: local-data messages are combined, never assigned over each other.
        assertFalse(app.contains("shellNotice = "))
        assertTrue(app.contains("shellNotices.withNotice(LocalDataNotice, \"无法清理本机保存的目标选择，请检查设备存储。\")"))
        assertTrue(app.contains("shellNotices.withNotice(LocalDataNotice, \"账号已注销，但无法清除本机保存的草稿和最近会话，请检查设备存储。\")"))
        // P2-6: TalkBack focus follows input focus back to ☰ and the target button.
        val navigation = read("src/main/java/com/mycodex/mobile/WorkspaceNavigation.kt")
        val drawer = navigation.substringAfter("internal fun WorkDrawer(").substringBefore("ModalNavigationDrawer(")
        assertTrue(drawer.contains("view.requestComposeAccessibilityFocus(MenuButtonTag)"))
        assertTrue(drawer.substringAfter("LaunchedEffect(modal, enabled)").contains("focusMenu()"))
        val target = app.substringAfter("LaunchedEffect(restoreTargetFocus, showTargets, workPage)").substringBefore("WorkDrawer(")
        assertTrue(target.indexOf("targetFocus.requestFocus()") < target.indexOf("appView.requestComposeAccessibilityFocus(TargetButtonTag)"))
        assertTrue(app.contains("testTag(TargetButtonTag).clickable(onClickLabel = if (target == null) null else \"切换目标\", role = Role.Button, onClick = onTarget)"))
        assertTrue(app.contains(".testTag(MenuButtonTag)"))
        val native = read("src/main/java/com/mycodex/mobile/AccessibleNativeControls.kt")
        assertTrue(native.contains("performAction(node.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)"))
    }

    private fun read(relativePath: String): String {
        val file = listOf(File(relativePath), File("app/$relativePath")).firstOrNull { it.isFile }
            ?: error("Could not find project file: $relativePath")
        return file.readText(Charsets.UTF_8)
    }
}
