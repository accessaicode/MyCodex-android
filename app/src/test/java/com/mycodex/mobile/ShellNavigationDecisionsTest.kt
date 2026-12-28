package com.mycodex.mobile

import com.mycodex.mobile.devices.DeviceSelectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellNavigationDecisionsTest {
    private fun change(
        noticeOpen: Boolean = true,
        partOfNoticeFlow: Boolean = false,
        previousHost: String? = "B",
        nextHost: String? = "C",
        originHost: String? = "A",
        originSaved: Boolean = true,
    ): Pair<NoticeContextChange, Boolean> {
        var checked = false
        val result = noticeContextAfterTargetChange(noticeOpen, partOfNoticeFlow, previousHost, nextHost, originHost) {
            checked = true
            originSaved
        }
        return result to checked
    }

    @Test fun connectingAnotherComputerDuringANoticeEndsItsReturnContext() {
        // On A, a notice opened B; My Computers then connects C. Back from C must not reconnect A.
        assertEquals(NoticeContextChange.Clear, change().first)
        // Recents or the chooser may also go straight back to the origin.
        assertEquals(NoticeContextChange.Clear, change(nextHost = "A").first)
    }

    @Test fun noticeOpenedWithoutATargetIsClearedWhenTheChooserPicksOne() {
        // Back from C would otherwise disconnect C because the origin had no target.
        val (result, checked) = change(originHost = null)
        assertEquals(NoticeContextChange.Clear, result)
        assertFalse("nothing is stored for a missing origin", checked)
    }

    @Test fun originDraftsAreWrittenBeforeClearingWhenTheirRecordDoesNotHoldThem() {
        assertEquals(NoticeContextChange.PreserveOriginThenClear, change(originSaved = false).first)
        // Notice on the origin's own host: the switch saves the notice workspace over that record, so never trust it.
        val (sameHost, checked) = change(previousHost = "A", originHost = "A", originSaved = true)
        assertEquals(NoticeContextChange.PreserveOriginThenClear, sameHost)
        assertFalse(checked)
        // Access to the notice's own host ended.
        assertEquals(NoticeContextChange.PreserveOriginThenClear, change(previousHost = "A", nextHost = null, originHost = "A").first)
    }

    @Test fun theNoticeFlowItselfAndReconnectsToTheSameTargetKeepTheContext() {
        assertEquals(NoticeContextChange.Keep, change(partOfNoticeFlow = true).first)
        assertEquals(NoticeContextChange.Keep, change(previousHost = "B", nextHost = "B").first)
        val (none, checked) = change(noticeOpen = false)
        assertEquals(NoticeContextChange.Keep, none)
        assertFalse(checked)
    }

    @Test fun backDuringAnAutomaticReconnectStillNavigates() {
        assertEquals(BackDuringSwitch.Navigate, backDuringSwitch(switching = true, userStarted = false, onDirectory = false))
        assertEquals(BackDuringSwitch.Navigate, backDuringSwitch(switching = true, userStarted = false, onDirectory = true))
        assertEquals(BackDuringSwitch.Navigate, backDuringSwitch(switching = false, userStarted = false, onDirectory = false))
    }

    @Test fun backCancelsASwitchTheUserStarted() {
        assertEquals(BackDuringSwitch.CancelAndStay, backDuringSwitch(switching = true, userStarted = true, onDirectory = false))
        assertEquals(BackDuringSwitch.CancelAndNavigate, backDuringSwitch(switching = true, userStarted = true, onDirectory = true))
    }

    @Test fun supersededSelectionsAreSilentWhileRealFailuresKeepTheirReason() {
        val rolledBack = DeviceSelectionState(currentHostId = "A", targetHostId = "B", statusText = "已取消切换。已恢复与「A」的连接。")
        assertEquals(SelectionCancelledSilently, selectionFailureText(stillWanted = false, state = rolledBack, hostId = "B"))
        val offline = rolledBack.copy(statusText = "无法连接 B。电脑已离线。")
        assertEquals("无法连接 B。电脑已离线。", selectionFailureText(stillWanted = true, state = offline, hostId = "B"))
        assertEquals("连接未完成，请重试。", selectionFailureText(true, offline.copy(switching = true), "B"))
        assertEquals("连接未完成，请重试。", selectionFailureText(true, offline, "C"))
    }

    @Test fun backReturnsFocusToTheControlThatOpenedThePage() {
        for (screen in listOf(AppScreen.Inbox, AppScreen.UserCenter, AppScreen.ModelProviders, AppScreen.WindowsSettings)) {
            assertEquals(BackFocus.WorkMenu, focusAfterBack(screen.name, DirectoryEntry.Other))
        }
        assertEquals(BackFocus.ProfileAbout, focusAfterBack(AppScreen.About.name, DirectoryEntry.Other))
        assertEquals(BackFocus.WorkMenu, focusAfterBack(AppScreen.AddDevice.name, DirectoryEntry.Drawer))
        assertEquals(BackFocus.TargetButton, focusAfterBack(AppScreen.AddDevice.name, DirectoryEntry.TargetChooser))
        assertEquals(BackFocus.None, focusAfterBack(AppScreen.AddDevice.name, DirectoryEntry.Other))
        assertEquals(BackFocus.None, focusAfterBack(AppScreen.CodingChat.name, DirectoryEntry.Drawer))
    }

    @Test fun invitationsStayOffMyComputersAndTheAccountPage() {
        assertFalse(invitationsSurfaceOn(AppScreen.AddDevice.name))
        assertFalse(invitationsSurfaceOn(AppScreen.CloudAccount.name))
        assertTrue(invitationsSurfaceOn(AppScreen.Main.name))
        assertTrue(invitationsSurfaceOn(AppScreen.CodingChat.name))
    }

    @Test fun inboxOnlyClaimsNoPendingRequestsAfterTheTargetWasChecked() {
        val confirmed = inboxPendingEmptyText(hasTarget = true, connected = true, confirmed = true)
        assertEquals("当前连接暂无待处理请求", confirmed)
        val texts = listOf(
            inboxPendingEmptyText(hasTarget = false, connected = false, confirmed = false),
            inboxPendingEmptyText(hasTarget = true, connected = false, confirmed = false),
            inboxPendingEmptyText(hasTarget = true, connected = true, confirmed = false),
        )
        assertEquals(3, texts.toSet().size)
        texts.forEach { assertTrue(it != confirmed && !it.contains("暂无待处理")) }
    }

    @Test fun noticesWithTheSameTitleAreCombinedInsteadOfReplaced() {
        val deletion = emptyList<Pair<String, String>>().withNotice("本机数据未清除", "账号已注销，但无法清除本机保存的草稿和最近会话。")
        val both = deletion.withNotice("本机数据未清除", "无法清理本机保存的目标选择。")
        assertEquals(1, both.size)
        assertEquals("账号已注销，但无法清除本机保存的草稿和最近会话。\n无法清理本机保存的目标选择。", both.single().second)
        assertEquals(both, both.withNotice("本机数据未清除", "无法清理本机保存的目标选择。"))
        val queued = both.withNotice(DraftNotKeptTitle, draftNotKeptText(listOf("coding")))
        assertEquals(listOf("本机数据未清除", DraftNotKeptTitle), queued.map { it.first })
    }

    @Test fun droppedDraftMessageNamesOnlyTheAffectedModes() {
        assertTrue(draftNotKeptText(listOf("coding")).startsWith("提醒前在编程中"))
        assertFalse(draftNotKeptText(listOf("coding")).contains("办公"))
        assertTrue(draftNotKeptText(listOf("office")).contains("办公会话"))
        assertTrue(draftNotKeptText(listOf("coding", "office")).contains("编程和办公"))
    }
}
