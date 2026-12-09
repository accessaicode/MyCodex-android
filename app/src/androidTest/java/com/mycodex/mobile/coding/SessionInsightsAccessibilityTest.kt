package com.mycodex.mobile.coding

import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.R
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.ui.theme.MyCodexTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SessionInsightsAccessibilityTest {
    @get:Rule val composeRule = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test fun codingRowActionsReadStatisticsRestoreFocusAndStartChosenGoal() = checkRow(CodingRemoteMode.Coding)
    @Test fun officeRowActionsReadStatisticsRestoreFocusAndStartChosenGoal() = checkRow(CodingRemoteMode.Office)

    private fun checkRow(mode: CodingRemoteMode) {
        val gateway = Gateway(mode)
        val repository = CodingRemoteRepository(gateway, mode = mode)
        var opened: String? = null
        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                CodingSessionListPage("w", "测试工作区", repository, rememberLazyListState(), null,
                    onFocusRestored = {}, onCreateSession = {}, onOpenSession = { opened = it.id }, contentPadding = PaddingValues())
            }
        }
        composeRule.waitUntil(10_000) { gateway.calls.isNotEmpty() }
        composeRule.waitForIdle()
        lateinit var original: View
        composeRule.runOnIdle {
            original = composeRule.activity.window.decorView.findViewWithTag("coding_session_chosen")
            val actions = original.createAccessibilityNodeInfo().actionList
            assertEquals("统计", actions.single { it.id == R.id.accessibility_action_session_statistics }.label)
            assertEquals("目标", actions.single { it.id == R.id.accessibility_action_session_goal }.label)
            original.requestFocus()
        }
        composeRule.waitForIdle()
        assertEquals(1, gateway.calls.size)
        composeRule.runOnIdle { assertTrue(original.performAccessibilityAction(R.id.accessibility_action_session_statistics, null)) }
        composeRule.onNodeWithText("上下文窗口：200,000").assertExists()
        composeRule.onNodeWithTag("session_insights_close").performTouchInput { click() }
        composeRule.waitUntil(5_000) { original.isFocused }
        composeRule.runOnIdle {
            assertSame(original, composeRule.activity.window.decorView.findViewWithTag("coding_session_chosen"))
            assertTrue(original.isFocused)
            assertTrue(original.performAccessibilityAction(R.id.accessibility_action_session_goal, null))
        }
        composeRule.onNodeWithText("目标内容").performScrollTo().performTextInput("完成这个测试会话的目标")
        composeRule.onNodeWithText("Token 预算（万，可选）").performScrollTo().performTextInput("0.5")
        composeRule.onNodeWithTag("session_goal_set").performScrollTo().performTouchInput { click() }
        composeRule.waitUntil(10_000) { opened == "chosen" }
        val mutation = gateway.calls.single { it.commandType.endsWith("goal.set") }
        assertEquals(mode.command("session.goal.set"), mutation.commandType)
        assertEquals("chosen", mutation.payload.getString("sessionId"))
        assertEquals(5000L, mutation.payload.getLong("tokenBudget"))
        assertNotNull(mutation.operationId)
    }

    private class Gateway(private val mode: CodingRemoteMode) : RemoteCommandGateway {
        val calls = mutableListOf<RemoteCommandPayload>()
        override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
            calls += command
            if (command.commandType == mode.command("sessions.list")) return RemoteEventPayload(command.requestId, null,
                mode.event("sessions.list.result"), JSONObject().put("sessions", JSONArray().put(JSONObject()
                    .put("id", "chosen").put("workspaceId", "w").put("title", "测试会话"))))
            return RemoteEventPayload(command.requestId, command.operationId, command.commandType + ".result",
                JSONObject().put("sessionId", "chosen").put("title", "测试会话").put("goalVersion", "none")
                    .put("contextWindow", 200000).put("goalSupported", true).put("canManageGoal", true)
                    .put("goalSaved", command.commandType.endsWith("goal.set")).put("started", command.commandType.endsWith("goal.set")))
        }
    }
}
