package com.mycodex.mobile

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withTagValue
import org.hamcrest.Matchers.equalTo
import com.mycodex.mobile.cloud.CloudPeer
import com.mycodex.mobile.cloud.CloudTarget
import com.mycodex.mobile.devices.DeviceSelectionState
import com.mycodex.mobile.ui.theme.MyCodexTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TargetChooserFlowTest {
    @get:Rule val ui = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test fun bothWorkTabsKeepTheirVisibleTitleAndAnnounceOnlyTheSwitchActionAndTarget() {
        var title by mutableStateOf("编程")
        val target = "CXH-PC · Windows"
        ui.setContent { MyCodexTopBar(title, target = target, onTarget = {}, announceTitleWithTarget = false) }
        for (tab in listOf("编程", "办公")) {
            ui.runOnIdle { title = tab }
            ui.onNodeWithTag("app_top_bar_title", useUnmergedTree = true).assertTextEquals(tab)
            val label = "目标：$target"
            ui.onNode(hasContentDescription(label)).assertContentDescriptionEquals(label)
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher("onClickLabel 切换目标") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "切换目标" })
                .assertHasClickAction()
        }
    }

    @Test fun closingTheChooserCanReturnFocusToTheTargetButtonInTouchMode() {
        val focus = androidx.compose.ui.focus.FocusRequester()
        val label = "同步消息，WSL Ubuntu"
        ui.setContent {
            MyCodexTheme(dynamicColor = false) {
                MyCodexTopBar("同步消息", target = "WSL Ubuntu", onTarget = {}, targetFocus = focus)
            }
        }
        ui.onNode(hasContentDescription(label)).performTouchInput { click() }
        ui.runOnIdle { focus.requestFocus() }
        ui.onNode(hasContentDescription(label)).assertIsFocused()
    }

    @Test fun theTargetButtonCarriesTheTagUsedToMoveTalkBackFocusBack() {
        ui.setContent { MyCodexTopBar("同步消息", target = "WSL Ubuntu", onTarget = {}) }
        ui.onNodeWithTag(TargetButtonTag)
            .assertContentDescriptionEquals("同步消息，WSL Ubuntu")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher("onClickLabel 切换目标") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "切换目标" })
            .assertHasClickAction()
        // Without TalkBack the action is a no-op, never an error.
        ui.runOnIdle {
            val composeView = (ui.activity.findViewById<android.view.ViewGroup>(android.R.id.content)).getChildAt(0)
            val root = (composeView as android.view.ViewGroup).getChildAt(0)
            assertEquals(false, root.requestComposeAccessibilityFocus(TargetButtonTag))
            assertEquals(false, root.requestComposeAccessibilityFocus("missing"))
        }
    }

    @Test fun targetRowsUseTheirComputerHeadingAndConnectById() {
        val desk = CloudPeer("desk", "书房电脑", "approved", "", "", "", true, false)
        val laptop = desk.copy(id = "laptop", name = "笔记本")
        val windows = CloudTarget("desk-windows", desk.id, desk.name, "Windows", "approved", "", "")
        val other = windows.copy(id = "laptop-windows", computerId = laptop.id, computer = laptop.name)
        var chosen: CloudTarget? = null
        ui.setContent {
            MyCodexTheme(dynamicColor = false) {
                TargetChooser({ listOf(laptop, desk) to listOf(other, windows) }, windows.id,
                    DeviceSelectionState(currentHostId = windows.id, connected = true),
                    onChoose = { chosen = it; null }, onManage = {}, onClose = {})
            }
        }
        for ((peer, target) in listOf(desk to windows, laptop to other)) {
            ui.onNodeWithText(peer.name).performScrollTo()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            val tag = "target_${target.id}"
            val row = ui.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo()
            val expected = if (peer == desk) "Windows，当前目标" else "Windows"
            onView(withTagValue(equalTo<Any>(tag))).check(matches(withContentDescription(expected)))
            if (peer == laptop) row.performTouchInput { click() }
        }
        ui.runOnIdle { assertEquals(other, chosen) }
    }

    @Test fun twoTapsSwitchInEitherDirectionAndAFailedSwitchKeepsTheOriginalTarget() {
        val desk = CloudPeer("desk", "书房电脑", "approved", "", "", "", true, false)
        fun target(id: String, name: String) = CloudTarget(id, desk.id, desk.name, name, "approved", "", "")
        val wsl = target("wsl", "WSL Ubuntu")
        val ssh = target("ssh", "SSH · 测试机")
        var attempts = 0
        var failNext = false
        ui.setContent {
            MyCodexTheme(dynamicColor = false) {
                var current by remember { mutableStateOf(wsl) }
                var visible by remember { mutableStateOf(false) }
                MyCodexTopBar("同步消息", target = current.displayName, onTarget = { visible = true })
                if (visible) TargetChooser({ listOf(desk) to listOf(wsl, ssh) }, current.id,
                    DeviceSelectionState(currentHostId = current.id, connected = true),
                    onChoose = {
                        attempts++
                        if (failNext) "电脑已离线，仍在 WSL Ubuntu。" else { current = it; null }
                    }, onManage = {}, onClose = { visible = false })
            }
        }
        fun choose(from: String, to: String) {
            ui.onNode(hasContentDescription("同步消息，$from"))
                .assertContentDescriptionEquals("同步消息，$from")
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .performClick()
            ui.onNodeWithTag("target_$to", useUnmergedTree = true).performScrollTo().performTouchInput { click() }
        }
        choose("WSL Ubuntu", "ssh")
        choose("SSH · 测试机", "wsl")
        ui.runOnIdle { failNext = true }
        choose("WSL Ubuntu", "ssh")
        ui.onNodeWithText("电脑已离线，仍在 WSL Ubuntu。").assertExists()
        assertEquals(3, attempts)
    }
}
