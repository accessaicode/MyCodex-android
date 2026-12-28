package com.mycodex.mobile

import android.view.accessibility.AccessibilityEvent
import androidx.lifecycle.ViewModelProvider
import android.view.View
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mycodex.mobile.ui.theme.MyCodexTheme
import com.mycodex.mobile.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MainScaffoldTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test
    fun bottomNavigationHasExactlyThreeTabsWithRoleAndSelectedState() {
        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                MyCodexApp(
                    themeMode = ThemeMode.System,
                    onThemeModeSelected = { true },
                )
            }
        }

        composeRule.openMainTabs()
        val tabRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        composeRule.onNodeWithTag("bottom_navigation").assertExists().assertHasNoClickAction()
        assertTrue(
            composeRule.onNodeWithTag("bottom_navigation")
                .getUnclippedBoundsInRoot()
                .let { bounds -> bounds.bottom - bounds.top < 92.dp },
        )
        composeRule.onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag("bottom_navigation")),
            useUnmergedTree = true,
        ).assertCountEquals(3)
        composeRule.onNodeWithTag("tab_coding")
            .assert(tabRole)
            .assertIsSelected()
            .assertTextEquals("编程")
            .assertHasClickAction()
        composeRule.onNodeWithTag("tab_office")
            .assert(tabRole)
            .assertIsNotSelected()
            .assertTextEquals("办公")
            .assertHasClickAction()
        composeRule.onNodeWithTag("tab_profile")
            .assert(tabRole)
            .assertIsNotSelected()
            .assertTextEquals("我的")
            .assertHasClickAction()

        composeRule.onNodeWithTag("tab_office")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        composeRule.onNodeWithTag("tab_coding").assertIsSelected()
        composeRule.onNodeWithTag("tab_office").assertIsNotSelected()

        composeRule.onNodeWithTag("tab_office").performClick()

        composeRule.onNodeWithTag("tab_coding").assertIsNotSelected()
        composeRule.onNodeWithTag("tab_office").assertIsSelected().assertHasClickAction()
        composeRule.onNodeWithTag("app_top_bar_title", useUnmergedTree = true).assertTextEquals("办公")
        composeRule.onNodeWithText("点顶部的「选择目标」开始使用。").assertExists()
    }

    @Test
    fun appShellTargetsMeetMinimumSizeAtNormalAndDoubleFontScale() {
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = fontScale),
            ) {
                MyCodexTheme(dynamicColor = false) {
                    MyCodexApp(
                        themeMode = ThemeMode.System,
                        onThemeModeSelected = { true },
                    )
                }
            }
        }

        composeRule.openMainTabs()
        val normalBottomBarHeight = composeRule.onNodeWithTag("bottom_navigation")
            .getUnclippedBoundsInRoot()
            .let { bounds -> bounds.bottom - bounds.top }
        composeRule.onNodeWithTag("bottom_navigation").assertHeightIsAtLeast(72.dp)
        listOf("tab_coding", "tab_office", "tab_profile").forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        composeRule.onNodeWithTag("app_top_bar").assertHeightIsAtLeast(64.dp)
        composeRule.onNodeWithTag("app_top_bar_title", useUnmergedTree = true).assertExists()

        composeRule.runOnIdle { fontScale = 2f }
        composeRule.onNodeWithTag("bottom_navigation").assertHeightIsAtLeast(72.dp)
        val doubleFontBottomBarHeight = composeRule.onNodeWithTag("bottom_navigation")
            .getUnclippedBoundsInRoot()
            .let { bounds -> bounds.bottom - bounds.top }
        assertTrue(doubleFontBottomBarHeight > normalBottomBarHeight)
        listOf("tab_coding", "tab_office", "tab_profile").forEach { tag ->
            composeRule.onNodeWithTag(tag)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun topBarKeepsFullDynamicTitleInOneHeadingAndRequiresActivation() {
        val longTitle = "这是一个需要换行并在两行仍溢出时完整展开的超长会话标题，用于验证标题不会永久省略"
        var backCalls = 0
        var actionCalls = 0
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MyCodexTheme(dynamicColor = false) {
                    MyCodexTopBar(
                        title = longTitle,
                        dynamicTitle = true,
                        onBack = { backCalls += 1 },
                        actions = {
                            TextButton(
                                onClick = { actionCalls += 1 },
                                modifier = Modifier
                                    .testTag("test_top_bar_action")
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Text("操作")
                            }
                        },
                    )
                }
            }
        }

        composeRule.onAllNodes(isHeading()).assertCountEquals(1)
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_TAB)
        val finalTextLayouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag("app_top_bar_title")
            .assertTextEquals(longTitle)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                action(finalTextLayouts)
            }
        assertEquals(1, finalTextLayouts.size)
        assertTrue(finalTextLayouts.single().lineCount > 2)
        assertFalse(finalTextLayouts.single().hasVisualOverflow)
        assertTrue(
            composeRule.onNodeWithTag("app_top_bar")
                .getUnclippedBoundsInRoot()
                .let { bounds -> bounds.bottom - bounds.top > 64.dp },
        )
        composeRule.onNodeWithTag("app_top_bar_back")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        composeRule.onNodeWithTag("test_top_bar_action")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .assertIsFocused()
        assertEquals(0, backCalls)
        assertEquals(0, actionCalls)

        composeRule.onNodeWithTag("app_top_bar_back").performClick()
        composeRule.onNodeWithTag("test_top_bar_action").performClick()
        assertEquals(1, backCalls)
        assertEquals(1, actionCalls)
    }

    @Test
    fun chatTitleStaysOnOneLineAndKeepsItsFullTextForTalkBack() {
        val longTitle = "把安卓和苹果两端的会话列表、消息和输入区一起整理一遍，并核对读屏顺序"
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MyCodexTheme(dynamicColor = false) { MyCodexTopBar(title = longTitle, onBack = {}) }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithTag("app_top_bar_title")
            .assertTextEquals(longTitle)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        composeRule.onNodeWithTag("app_top_bar_back").assert(androidx.compose.ui.test.hasContentDescription("返回"))
    }

    @Test
    fun tabsUseSelectionAndSettingsAndAccountShareOneWindowTitleNode() {
        composeRule.setContent { MyCodexTheme(dynamicColor = false) { MyCodexApp(ThemeMode.System, { true }) } }
        composeRule.openMainTabs()
        for (tab in listOf("office", "coding", "profile")) {
            composeRule.onNodeWithTag("tab_$tab").performClick().assertIsSelected()
            composeRule.onNodeWithTag("app_top_bar").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.PaneTitle))
            composeRule.runOnIdle { assertEquals("MyCodex", composeRule.activity.title.toString()) }
        }
        var titleNode = -1
        fun verifyPage(title: String) {
            val node = composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title))
                .fetchSemanticsNode()
            if (titleNode < 0) titleNode = node.id else assertEquals(titleNode, node.id)
            composeRule.runOnIdle { assertEquals(title, composeRule.activity.title.toString()) }
        }
        repeat(2) {
            composeRule.onNodeWithTag("profile_local_settings_row", useUnmergedTree = true).performClick()
            verifyPage("设置")
            composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
            composeRule.onNodeWithTag("profile_cloud_account", useUnmergedTree = true).performClick()
            verifyPage("账号与安全")
            composeRule.onNodeWithText("管理邮箱和手机号").performClick()
            verifyPage("管理邮箱和手机号")
            composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
            verifyPage("账号与安全")
            composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        }
    }

    @Test
    fun androidReportsTheActualWorkspaceAndSessionTitlesOnNavigationAndBack() {
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        composeRule.setContent { MyCodexTheme(dynamicColor = false) { MyCodexApp(ThemeMode.System, { true }) } }
        composeRule.openMainTabs()
        val root = checkNotNull(composeRule.onNodeWithTag("app_top_bar").fetchSemanticsNode().root)
        val navigation = composeRule.runOnIdle {
            // UiAutomation suppresses installed services. Enable Compose's platform event bridge for this activity.
            root.forceAccessibilityForTesting(true)
            ViewModelProvider(composeRule.activity)["app_navigation", AppNavigationViewModel::class.java]
        }
        fun expectTitle(title: String, navigate: () -> Unit) {
            automation.executeAndWaitForEvent({
                composeRule.runOnUiThread(navigate)
                composeRule.waitForIdle()
            }, { event ->
                val paneChanges = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED or AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE
                event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                    event.contentChangeTypes and paneChanges != 0 && event.text.any { it.toString() == title }
            }, 5_000)
            composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title)).assertExists()
            composeRule.runOnIdle { assertEquals(title, composeRule.activity.title) }
        }
        expectTitle("会话 · 阅读器") {
            navigation.codingWorkspaceId = "project-a"
            navigation.codingWorkspaceTitle = "阅读器"
            navigation.activeScreen = AppScreen.CodingSessions.name
        }
        expectTitle("修复书签") {
            navigation.codingSessionId = "session-b"
            navigation.codingSessionTitle = "修复书签"
            navigation.activeScreen = AppScreen.CodingChat.name
        }
        expectTitle("会话 · 阅读器") { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.runOnIdle { assertNull(navigation.codingRestoreFocusTarget) }
        composeRule.runOnIdle { navigation.codingWorkspaceId = "another-project-with-the-same-name" }
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "会话 · 阅读器")).assertExists()
        expectTitle("会话 · 朗读助手") { navigation.codingWorkspaceTitle = "朗读助手" }
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithTag("tab_coding").assertIsSelected()
        composeRule.runOnIdle { assertNull(navigation.codingRestoreFocusTarget) }

        expectTitle("会议记录") {
            navigation.officeSessionId = "office-session"
            navigation.officeSessionTitle = "会议记录"
            navigation.activeScreen = AppScreen.OfficeChat.name
        }
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.onNodeWithTag("tab_office").assertIsSelected()
        composeRule.runOnIdle { assertNull(navigation.officeRestoreFocusTarget) }
    }

    @Test
    fun attachmentSheetUsesTheVisibleTitleWhenOpeningAndReturningFromEachCatalog() {
        val repository = com.mycodex.mobile.coding.CodingRemoteRepository(null)
        composeRule.setContent {
            com.mycodex.mobile.coding.CodingAttachmentSheet("session", repository, emptyList(), {}, {})
        }
        fun assertTitle(title: String) {
            composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title)).assertExists()
            composeRule.onNode(isHeading() and hasText(title)).assertExists()
        }
        assertTitle("插入插件或技能")
        for (catalog in listOf("插件", "技能")) {
            composeRule.onNode(androidx.compose.ui.test.hasContentDescription("插入$catalog")).performClick()
            assertTitle(catalog)
            composeRule.onNodeWithText("返回").performClick()
            assertTitle("插入插件或技能")
        }
    }

    @Test
    fun systemBackReturnsOneLevelAndRestoresFocus() {
        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                MyCodexApp(
                    themeMode = ThemeMode.System,
                    onThemeModeSelected = { true },
                )
            }
        }

        composeRule.runOnUiThread {
            (composeRule.activity.application as MyCodexApplication).cloudDirectory.sessions.clearIfCurrent("local-ui-fixture")
        }
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "登录 MyCodex 账号")).assertExists()
        composeRule.onNodeWithText("登录 MyCodex 账号").assertExists()
        composeRule.onNodeWithTag("app_top_bar_back").assertDoesNotExist()
        composeRule.onNodeWithText("获取验证码").assertDoesNotExist()
        composeRule.onNodeWithText("注册").assertDoesNotExist()
        for (back in listOf<() -> Unit>(
            { composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() } },
            { composeRule.onNodeWithTag("app_top_bar_back").performClick() },
        )) {
            composeRule.onNodeWithText("找回密码").performClick()
            composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "找回密码")).assertExists()
            composeRule.onNodeWithText("获取验证码").assertIsNotEnabled()
            composeRule.onNodeWithTag("pairing_import_clipboard").assertDoesNotExist()
            back()
            composeRule.onNodeWithText("登录 MyCodex 账号").assertExists()
        }

        composeRule.onNodeWithText("登录 MyCodex 账号").assertExists()
    }

    @Test
    fun profileShowsOnlyRealEntriesInNonInteractiveContainers() {
        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                MyCodexApp(
                    themeMode = ThemeMode.System,
                    onThemeModeSelected = { true },
                )
            }
        }

        composeRule.openMainTabs()
        composeRule.onNodeWithTag("tab_profile").performClick()
        composeRule.onNodeWithTag("profile_device_card").assertDoesNotExist()
        composeRule.runOnIdle {
            listOf("profile_cloud_account", "profile_local_settings_row", "profile_about_row").forEach { tag ->
                assertTrue(composeRule.activity.findViewByTag(tag)?.isClickable == true)
            }
            assertEquals("MyCodex 账号，a***@example.invalid", composeRule.activity.findViewByTag("profile_cloud_account")?.contentDescription)
            assertEquals("设置", composeRule.activity.findViewByTag("profile_local_settings_row")?.contentDescription)
            assertEquals("关于与帮助", composeRule.activity.findViewByTag("profile_about_row")?.contentDescription)
        }
        composeRule.onNodeWithTag("profile_diagnostics_row").assertDoesNotExist()
    }

    @Test
    fun drawerNamesOnlyRecentSessionsThatBelongToAnotherTarget() {
        val current = RecentSession("a", "Windows", "coding", null, null, "1", "本机会话")
        val other = current.copy(target = "b", title = "另一台电脑的会话")
        composeRule.setContent {
            WorkDrawer(rememberDrawerState(DrawerValue.Open), true, remember { FocusRequester() }, 0, current.target,
                listOf(current, other), onPage = {}, onRecent = {}) {}
        }
        fun assertRow(vararg text: String) {
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text.first()))
            composeRule.onNode(hasText(text.first()) and hasClickAction()).assertTextEquals(*text)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        }
        assertRow("我的电脑")
        assertRow("当前目标设置")
        assertRow("模型账号与用量")
        assertRow("本机会话")
        assertRow("另一台电脑的会话", "Windows")
    }

    @Test
    fun drawerIsolatesTheAndroidAccessibilityTreeAndConsumesOnlyTheFirstBack() {
        val activity = composeRule.activity
        var rootBacks = 0
        composeRule.runOnUiThread {
            activity.onBackPressedDispatcher.addCallback(activity, object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { rootBacks++ }
            })
        }
        composeRule.setContent { MyCodexTheme(dynamicColor = false) { MyCodexApp(ThemeMode.System, { true }) } }
        composeRule.openMainTabs()
        composeRule.onNodeWithTag("tab_profile").performClick()
        val instrument = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        fun spokenLabels(node: android.view.accessibility.AccessibilityNodeInfo?): List<String> = buildList {
            if (node != null) {
                if (node.isVisibleToUser) {
                    node.text?.let { add(it.toString()) }
                    node.contentDescription?.let { add(it.toString()) }
                }
                for (i in 0 until node.childCount) addAll(spokenLabels(node.getChild(i)))
            }
        }
        fun visible(label: String) = spokenLabels(instrument.uiAutomation.rootInActiveWindow).any { it.startsWith(label) }
        composeRule.waitUntil(5000) { visible("设置") && visible("打开工作导航") }
        composeRule.onNodeWithTag("app_top_bar_menu").performClick()
        composeRule.waitUntil(5000) { visible("任务提醒") && !visible("设置") && !visible("打开工作导航") && !visible("编程") }
        val drawerTitle = activity.getString(R.string.navigation_menu)
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, drawerTitle)).assertExists()
        composeRule.onNode(isHeading() and hasText(drawerTitle)).assertExists()
        instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        composeRule.waitUntil(5000) { visible("设置") && visible("打开工作导航") && !visible("任务提醒") }
        composeRule.waitUntil(5000) { composeRule.onNodeWithTag("app_top_bar_menu").fetchSemanticsNode().config[SemanticsProperties.Focused] }
        composeRule.runOnIdle { assertEquals(0, rootBacks) }
        instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle { assertEquals(1, rootBacks) }
    }

    @Test
    fun workTitleOpensTargetSheetAndProfileHasAnOrdinaryTitle() {
        composeRule.setContent { MyCodexTheme(dynamicColor = false) { MyCodexApp(ThemeMode.System, { true }) } }
        composeRule.openMainTabs()
        composeRule.onNode(hasClickAction() and androidx.compose.ui.test.hasContentDescription("选择目标")).performClick()
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "切换目标")).assertExists()
        composeRule.onNodeWithText("切换目标").assertExists()
        composeRule.onNodeWithText("管理电脑").assertHasClickAction()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        composeRule.runOnIdle { assertEquals("MyCodex", composeRule.activity.title) }
        composeRule.onNodeWithTag("tab_profile").performClick()
        composeRule.onAllNodes(hasClickAction() and androidx.compose.ui.test.hasContentDescription("选择目标")).assertCountEquals(0)
        composeRule.onNodeWithTag("profile_about_row").performClick()
        composeRule.onNodeWithText("检查更新").assertExists()
        composeRule.onNodeWithText("分享诊断日志").assertExists()
        composeRule.onNodeWithTag("app_top_bar_back").performClick()
        composeRule.onNodeWithTag("app_top_bar_menu").performClick()
        composeRule.onNodeWithText("任务提醒").performClick()
        composeRule.onNodeWithText("待处理").assertExists()
        composeRule.onNodeWithTag("app_top_bar_back").performClick()
        composeRule.onNodeWithTag("tab_profile").assertIsSelected()
    }

    @Test
    fun localThemeSettingsUsesThreeExplicitSingleActionRows() {
        var mode by mutableStateOf(ThemeMode.System)
        var selections = 0
        composeRule.setContent {
            MyCodexTheme(darkTheme = mode == ThemeMode.Dark, dynamicColor = false) {
                MyCodexApp(
                    themeMode = mode,
                    onThemeModeSelected = {
                        selections += 1
                        mode = it
                        true
                    },
                )
            }
        }

        composeRule.openMainTabs()
        composeRule.onNodeWithTag("tab_profile").performClick()
        composeRule.onNodeWithTag("profile_local_settings_row").performScrollTo().performClick()
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "设置")).assertExists()
        composeRule.onNodeWithTag("local_theme_group")
            .assertExists()
            .assertHasNoClickAction()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
        composeRule.runOnIdle {
            assertEquals("跟随系统", composeRule.activity.findViewByTag("local_theme_system")?.contentDescription)
            assertThemeChoice("local_theme_system", selected = true)
            assertThemeChoice("local_theme_light", selected = false)
            listOf("local_theme_system", "local_theme_light", "local_theme_dark").forEach { tag ->
                assertTrue(composeRule.activity.findViewByTag(tag)?.isClickable == true)
            }
        }
        composeRule.onNodeWithTag("local_theme_light").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertThemeChoice("local_theme_light", selected = true)
            assertThemeChoice("local_theme_system", selected = false)
        }
        assertEquals(1, selections)
        composeRule.onNodeWithTag("local_theme_light").performClick()
        assertEquals(1, selections)

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("profile_local_settings_row").assertExists()
        composeRule.waitUntil(5_000) {
            composeRule.activity.findViewByTag("profile_local_settings_row")?.hasFocus() == true
        }
    }

    @Test
    fun failedThemeSaveKeepsSelectionAndShowsVisibleError() {
        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                MyCodexApp(
                    themeMode = ThemeMode.System,
                    onThemeModeSelected = { false },
                )
            }
        }

        composeRule.openMainTabs()
        composeRule.onNodeWithTag("tab_profile").performClick()
        composeRule.onNodeWithTag("profile_local_settings_row").performScrollTo().performClick()
        composeRule.onNodeWithTag("local_theme_dark").performClick()
        composeRule.runOnIdle {
            assertThemeChoice("local_theme_system", selected = true)
            assertThemeChoice("local_theme_dark", selected = false)
        }
        composeRule.onNodeWithText("无法保存主题设置，请重试。").assertExists()
    }

    /** The choice is a radio button that reports its state; its text does not spell the state out. */
    private fun assertThemeChoice(tag: String, selected: Boolean) {
        val node = checkNotNull(composeRule.activity.findViewByTag(tag)).createAccessibilityNodeInfo()
        assertEquals("android.widget.RadioButton", node.className)
        assertTrue(node.isCheckable)
        assertEquals(selected, node.isChecked)
    }

    private fun NativeControlsTestActivity.findViewByTag(tag: String): View? {
        return window.decorView.findViewWithTag(tag)
    }
}

internal fun <A : ComponentActivity> AndroidComposeTestRule<*, A>.openMainTabs() {
    runOnUiThread {
        val app = activity.application as MyCodexApplication
        app.cloudDirectory.sessions.save(com.mycodex.mobile.cloud.CloudSession(
            "local-account", "local-test-phone", "local-ui-fixture", "android@example.invalid"))
    }
    val startupTitle = hasTestTag("app_top_bar_title") and (hasText("MyCodex 账号") or hasText("我的电脑"))
    waitUntil(10_000) {
        onAllNodes(startupTitle).fetchSemanticsNodes().isNotEmpty()
    }
    runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
    waitUntil(5_000) {
        onAllNodesWithTag("tab_coding").fetchSemanticsNodes().isNotEmpty()
    }
    onNodeWithTag("tab_coding").performClick()
}
