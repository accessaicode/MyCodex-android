package com.mycodex.mobile.coding

import com.mycodex.mobile.NativeControlsTestActivity
import android.widget.EditText
import android.widget.Button
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.mycodex.mobile.ui.theme.MyCodexTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CodingComposerTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<NativeControlsTestActivity>()


    @Test
    fun sendButtonEnablesOnlyWhenDraftHasTextAndSubmitsTrimmedText() {
        var text by mutableStateOf("")
        var submittedText: String? = null

        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                CodingComposer(
                    state = CodingComposerState(text = text),
                    onTextChange = { text = it },
                    onSend = { submitted, _ -> submittedText = submitted },
                    onStop = {},
                    onAttachmentClick = {},
                    onRemoveAttachment = {},
                )
            }
        }

        composeRule.runOnIdle {
            assertEquals("发送", sendButton().text.toString())
            assertEquals("发送", sendButton().contentDescription.toString())
            assertEquals(false, sendButton().isEnabled)
        }

        composeRule.runOnIdle {
            composeRule.activity.window.decorView
                .findViewWithTag<EditText>("coding_composer_input")
                .setText("继续推进")
        }

        composeRule.runOnIdle {
            assertEquals(true, sendButton().isEnabled)
            sendButton().performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        }

        assertEquals("继续推进", submittedText)
    }

    @Test
    fun sendingDisablesEditorAttachmentAndChipRemoval() {
        val attachment = CodingInputAttachment(
            kind = CodingAttachmentKind.Skill,
            type = "skill",
            name = "test-skill",
            displayName = "测试技能",
            path = "skills/test-skill",
        )

        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                CodingComposer(
                    state = CodingComposerState(text = "发送中", attachmentCount = 1, sending = true),
                    attachments = listOf(attachment),
                    onTextChange = {},
                    onSend = { _, _ -> },
                    onStop = {},
                    onAttachmentClick = {},
                    onRemoveAttachment = {},
                )
            }
        }

        composeRule.runOnIdle {
            assertEquals("发送中", sendButton().text.toString())
            assertEquals("发送中", sendButton().contentDescription.toString())
            assertEquals(false, sendButton().isEnabled)
            assertEquals(false, sendButton().isClickable)
            assertEquals(
                false,
                composeRule.activity.window.decorView
                    .findViewWithTag<EditText>("coding_composer_input")
                    .isEnabled,
            )
        }
        composeRule.onNodeWithTag("coding_composer_attachment").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("移除技能 测试技能").assertIsNotEnabled()
    }

    @Test
    fun disconnectedEditorKeepsDraftAndDisablesRemoteControls() {
        var connected by mutableStateOf(false)
        composeRule.setContent {
            CodingComposer(
                state = CodingComposerState(text = "草稿", generating = true, connected = connected),
                onTextChange = {}, onSend = { _, _ -> }, onStop = {},
                onAttachmentClick = {}, onRemoveAttachment = {},
            )
        }
        composeRule.onNodeWithTag("coding_composer_attachment").assertIsNotEnabled()
        composeRule.runOnIdle { assertEquals(false, sendButton().isEnabled) }
        composeRule.onNodeWithTag("coding_composer_stop").assertIsNotEnabled()
        composeRule.runOnIdle {
            val input = composeRule.activity.window.decorView.findViewWithTag<EditText>("coding_composer_input")
            assertEquals(true, input.isEnabled)
            assertEquals("草稿", input.text.toString())
            connected = true
        }
        composeRule.runOnIdle { assertEquals(true, sendButton().isEnabled) }
        composeRule.onNodeWithTag("coding_composer_attachment").assertIsEnabled()
        composeRule.onNodeWithTag("coding_composer_stop").assertIsEnabled()
    }

    @Test
    fun generatingShowsIndependentSendAndStopActions() {
        var sendCount = 0
        var stopCount = 0

        composeRule.setContent {
            MyCodexTheme(dynamicColor = false) {
                CodingComposer(
                    state = CodingComposerState(text = "继续", generating = true),
                    onTextChange = {},
                    onSend = { _, _ -> sendCount += 1 },
                    onStop = { stopCount += 1 },
                    onAttachmentClick = {},
                    onRemoveAttachment = {},
                )
            }
        }

        composeRule.runOnIdle {
            assertEquals(true, sendButton().isEnabled)
            sendButton().performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        }
        composeRule.onNodeWithTag("coding_composer_stop").assertIsEnabled().performClick()

        assertEquals(1, sendCount)
        assertEquals(1, stopCount)
    }

    private fun sendButton(): Button = composeRule.activity.window.decorView.findViewWithTag("coding_composer_send")
}
