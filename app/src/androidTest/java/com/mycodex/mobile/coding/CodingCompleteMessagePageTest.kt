package com.mycodex.mobile.coding

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.longClick
import androidx.test.espresso.matcher.ViewMatchers.withTagValue
import org.hamcrest.CoreMatchers.equalTo
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.R
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CodingCompleteMessagePageTest {
    @get:Rule val compose = createAndroidComposeRule<NativeControlsTestActivity>()

    @Test fun menuOpensFullMessageAndBackReturnsToTheConversationWithoutReloading() {
        val commands = mutableListOf<String>()
        val repository = CodingRemoteRepository(object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
                commands += command.commandType
                val response = when (command.commandType) {
                    "host.capabilities.get" -> JSONObject().put("capabilities", JSONArray().put("conversation.messages.pagination.v1").put("conversation.message.contentChunks.v1"))
                    "coding.messages.list" -> JSONObject().put("messages", JSONArray().put(JSONObject()
                        .put("id", "source").put("role", "assistant").put("content", "预览")
                        .put("contentTruncated", true).put("contentVersion", "v")))
                    "coding.message.content.read" -> JSONObject().put("text", "完整正文").put("complete", true)
                    else -> error("Unexpected command ${command.commandType}")
                }
                val event = when (command.commandType) {
                    "host.capabilities.get" -> "host.capabilities.result"
                    "coding.messages.list" -> "coding.messages.list.result"
                    else -> "coding.message.content.result"
                }
                return RemoteEventPayload(command.requestId, null, event, response)
            }
        })
        compose.setContent {
            CodingMessageListPage("session", "device", "标题", repository = repository, contentPadding = WindowInsets.safeDrawing.asPaddingValues())
        }
        compose.onNodeWithText("更多操作").assertDoesNotExist()
        compose.onNodeWithTag("coding_message_source").assertExists()
        onView(withTagValue(equalTo<Any>("coding_message_source"))).perform(longClick())
        compose.onNodeWithText("查看完整消息").performClick()
        compose.onAllNodesWithText("完整正文").assertCountEquals(1)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("coding_message_source").assertExists()
        compose.runOnIdle {
            val source = compose.activity.window.decorView.findViewWithTag<android.view.View>("coding_message_source")
            assertEquals(1, commands.count { it == "coding.messages.list" })
            assertEquals(true, source.performAccessibilityAction(R.id.accessibility_action_read_full_message, null))
        }
        compose.onAllNodesWithText("完整正文").assertCountEquals(1)
    }

    @Test fun loadsFirstChunkOnceAndKeepsIdenticalChunksWhenContinuingAfterReconnect() {
        val cursors = mutableListOf<String?>()
        val repository = object : CodingConversationRepository by CodingRemoteRepository(null) {
            override suspend fun readMessageContent(
                sessionId: String, messageId: String, contentVersion: String?, cursor: String?,
            ): CodingMessageContentResult {
                cursors += cursor
                return CodingMessageContentResult(
                    CodingLoadState.Loaded, text = "同一段正文", nextCursor = if (cursor == null) "page2" else null,
                    complete = cursor != null,
                )
            }
        }
        var connected by mutableStateOf(true)
        var back = false
        compose.setContent {
            CodingCompleteMessagePage("session", CodingMessage("id", CodingMessageRole.Assistant, "", null),
                repository, PaddingValues(0.dp), connected) { back = true }
        }
        compose.onAllNodesWithText("同一段正文").assertCountEquals(1)
        compose.runOnIdle { connected = false }
        compose.onNodeWithText("加载下一部分").assertIsNotEnabled()
        compose.runOnIdle { connected = true }
        compose.onNodeWithText("加载下一部分").performClick()
        compose.onAllNodesWithText("同一段正文").assertCountEquals(2)
        compose.runOnIdle {
            assertEquals(listOf(null, "page2"), cursors)
            compose.activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(true, back)
        }
    }
}
