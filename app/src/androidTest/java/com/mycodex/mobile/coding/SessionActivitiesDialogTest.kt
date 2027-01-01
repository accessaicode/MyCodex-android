package com.mycodex.mobile.coding

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.ui.theme.MyCodexTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SessionActivitiesDialogTest {
    @get:Rule val compose = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test fun commandDetailPreservesCursorAcrossOfflineAndNextPageTimeout() {
        val id = "1234567890abcdef1234567890abcdef"
        val connected = mutableStateOf(true)
        val visible = mutableStateOf(true)
        var polls = 0
        var pages = 0
        val repository = CodingRemoteRepository(object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
                val type = command.commandType
                if (type == "host.capabilities.get") return RemoteEventPayload(command.requestId, null,
                    "host.capabilities.result", JSONObject().put("capabilities", JSONArray().put("conversation.activities.v1")))
                assertEquals("s", command.payload.getString("sessionId"))
                val payload = JSONObject().put("sessionId", "s")
                val row = JSONObject().put("id", id).put("kind", "command").put("label", "build").put("status", "running")
                if (type == "office.session.activities.list") {
                    payload.put("activities", JSONArray().put(row)).put("limited", false).put("historyUnavailable", false)
                } else {
                    assertEquals("office.session.activity.read", type)
                    assertEquals(id, command.payload.getString("activityId"))
                    val first = !command.payload.has("cursor")
                    val status = command.payload.optBoolean("statusOnly")
                    if (!first) assertEquals("one", command.payload.getString("cursor"))
                    if (status) polls++
                    if (!first && !status && ++pages == 1)
                        return RemoteEventPayload(command.requestId, null, "system.error", errorCode = "request_timeout")
                    if (!first && !status) row.put("status", "failed").put("exitCode", 1)
                    payload.put("activity", row.put("command", "build").put("directory", "/test")
                        .put("output", if (first) "第一行\n" else if (status) "" else "第二行")
                        .put("outputAvailable", true).put("truncated", false).put("reset", false)
                        .put("cursor", if (first || status) "one" else "two").put("more", first || status))
                }
                return RemoteEventPayload(command.requestId, null, "$type.result", payload)
            }
        }, mode = CodingRemoteMode.Office)
        compose.setContent {
            MyCodexTheme(dynamicColor = false) {
                if (visible.value) SessionActivitiesDialog(repository, "s", connected.value) { visible.value = false }
            }
        }
        compose.onNodeWithTag("activity_" + id).performTouchInput { click() }
        compose.onNodeWithText("命令详情").assertExists()
        compose.runOnIdle { connected.value = false }
        compose.onNodeWithText("目标尚未连接，重新连接后自动刷新。").assertExists()
        compose.runOnIdle { connected.value = true }
        compose.mainClock.advanceTimeBy(2100)
        compose.runOnIdle { assertTrue(polls > 0); assertEquals(0, pages) }
        compose.onNodeWithText("加载更多输出").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(5500)
        compose.waitForIdle()
        compose.onNodeWithText("第一行").performScrollTo().assertExists()
        compose.onNodeWithText("第二行").performScrollTo().assertExists()
        compose.runOnIdle { assertEquals(2, pages) }
        compose.onNodeWithText("返回").performClick()
        compose.onNodeWithTag("activity_" + id).assertExists()
        compose.onNodeWithText("返回").performClick()
        compose.runOnIdle { assertFalse(visible.value) }
    }
}
