package com.mycodex.mobile.coding

import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.longClick
import androidx.test.espresso.matcher.ViewMatchers.withTagValue
import org.hamcrest.CoreMatchers.equalTo
import com.mycodex.mobile.AppFocusTarget
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.R
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SessionRowActionsTest {
    @get:Rule val ui = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test fun officeSessionOpensItsMenuByLongPressAndOffersDeleteOnTheSameRow() {
        val repository = CodingRemoteRepository(object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
                check(command.commandType == "office.sessions.list")
                val sessions = JSONArray().put(JSONObject().put("id", "notes").put("title", "会议记录"))
                return RemoteEventPayload(command.requestId, null, "office.sessions.list.result", JSONObject().put("sessions", sessions))
            }
        }, mode = CodingRemoteMode.Office)
        ui.setContent {
            CodingSessionListPage("office", "办公工作区", repository, rememberLazyListState(),
                restoreFocusTarget = null, onFocusRestored = {}, onOpenSession = {}, contentPadding = WindowInsets.safeDrawing.asPaddingValues())
        }
        ui.onNodeWithText("更多").assertDoesNotExist()
        ui.onNodeWithText("办公工作区").assertDoesNotExist()
        ui.onNodeWithTag("coding_session_notes").assertExists()
        onView(withTagValue(equalTo<Any>("coding_session_notes"))).perform(longClick())
        ui.onNode(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.PaneTitle, "会话操作")).assertExists()
        ui.onNodeWithText("重命名").assertExists()
        ui.onNodeWithText("取消").performClick()
        ui.runOnIdle {
            val row = ui.activity.window.decorView.findViewWithTag<View>("coding_session_notes")
            assertTrue(row.performAccessibilityAction(R.id.accessibility_action_delete_session, null))
        }
        ui.onNodeWithText("删除会话").assertExists()
    }

    @Test fun sessionsAreGroupedSearchableAndMarkedWhenARequestWaits() {
        val now = java.time.Instant.now().toString()
        val sessions = JSONArray()
            .put(JSONObject().put("id", "a").put("title", "Fix login").put("updatedAt", now))
            .put(JSONObject().put("id", "b").put("title", "整理会话列表").put("updatedAt", "2020-01-01T00:00:00Z"))
        val repository = CodingRemoteRepository(object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload) =
                RemoteEventPayload(command.requestId, null, "coding.sessions.list.result", JSONObject().put("sessions", sessions))
        }, mode = CodingRemoteMode.Coding)
        var opened = 0
        ui.setContent {
            CodingSessionListPage("w", "阅读器", repository, rememberLazyListState(), restoreFocusTarget = null, onFocusRestored = {},
                onOpenSession = { opened++ }, contentPadding = WindowInsets.safeDrawing.asPaddingValues(), pendingSessionIds = setOf("a"))
        }
        fun row(id: String) = ui.activity.window.decorView.findViewWithTag<View>("coding_session_$id")
        ui.waitUntil(5_000) { ui.runOnIdle { row("a") != null } }
        ui.onNode(isHeading() and hasText("今天")).assertExists()
        ui.onNode(isHeading() and hasText("更早")).assertExists()
        ui.runOnIdle {
            assertEquals("Fix login，待处理，刚刚", row("a").contentDescription)
            assertTrue(row("b").contentDescription.startsWith("整理会话列表，"))
        }

        ui.onNodeWithTag("coding_session_search").performTextInput(" LOGIN ")
        ui.onNode(isHeading() and hasText("更早")).assertDoesNotExist()
        ui.onNodeWithTag("coding_session_a").assertExists()
        ui.onNodeWithTag("coding_session_b").assertDoesNotExist()
        ui.onNodeWithTag("coding_session_search").performTextInput("x")
        ui.onNodeWithText("没有匹配的会话").assertExists()
        ui.onNodeWithContentDescription("清空搜索").performClick()
        ui.onNodeWithTag("coding_session_b").assertExists()
        assertEquals(0, opened)
    }

    @Test fun aRowHiddenByTheSearchStillGetsItsFocusBack() {
        val sessions = JSONArray()
            .put(JSONObject().put("id", "a").put("title", "Fix login"))
            .put(JSONObject().put("id", "b").put("title", "整理会话列表"))
        val repository = CodingRemoteRepository(object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload) =
                RemoteEventPayload(command.requestId, null, "coding.sessions.list.result", JSONObject().put("sessions", sessions))
        }, mode = CodingRemoteMode.Coding)
        var target by mutableStateOf<String?>(null)
        ui.setContent {
            CodingSessionListPage("w", "阅读器", repository, rememberLazyListState(), restoreFocusTarget = target,
                onFocusRestored = { target = null }, onOpenSession = {}, contentPadding = WindowInsets.safeDrawing.asPaddingValues())
        }
        ui.waitUntil(5_000) { ui.runOnIdle { ui.activity.window.decorView.findViewWithTag<View>("coding_session_b") != null } }
        ui.onNodeWithTag("coding_session_search").performTextInput("login")
        ui.onNodeWithTag("coding_session_b").assertDoesNotExist()
        ui.runOnIdle { target = AppFocusTarget.codingSession("b") }
        ui.waitUntil(5_000) { target == null }
        ui.onNodeWithTag("coding_session_b").assertExists()
    }
}
