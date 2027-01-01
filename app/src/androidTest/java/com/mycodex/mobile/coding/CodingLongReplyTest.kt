package com.mycodex.mobile.coding

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.mycodex.mobile.LocalSettingsPage
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.notifications.NotificationSoundSettings
import com.mycodex.mobile.ui.theme.ThemeMode
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.relay.RemoteEventSource
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The newest reply opens unfolded and can be taller than the screen, so "the bottom" is its end and not its top. */
class CodingLongReplyTest {
    @get:Rule val compose = createAndroidComposeRule<NativeControlsTestActivity>()

    private val replies = linkedMapOf("first" to lines(200))
    private val notices = linkedMapOf<String, String>()
    private var peeks = 0
    private val remote = object : RemoteCommandGateway, RemoteEventSource {
        override val remoteEvents = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 8)
        override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
            if (command.commandType == "host.capabilities.get") {
                return RemoteEventPayload(command.requestId, null, "host.capabilities.result",
                    JSONObject().put("capabilities", JSONArray().put("conversation.messages.pagination.v1")))
            }
            check(command.commandType == "coding.messages.list")
            val messages = JSONArray()
            notices.forEach { (id, text) -> messages.put(JSONObject().put("id", id).put("role", "system").put("content", text)) }
            if (replies.isNotEmpty()) messages.put(JSONObject().put("id", "question").put("role", "user").put("content", "问题"))
            replies.forEach { (id, text) -> messages.put(JSONObject().put("id", id).put("role", "assistant").put("content", text)) }
            val page = if (command.payload.optInt("limit") == 1) {
                peeks++
                JSONArray().apply { messages.optJSONObject(messages.length() - 1)?.let { put(it) } }
            } else messages
            return RemoteEventPayload(command.requestId, null, "coding.messages.list.result",
                JSONObject().put("messages", page).put("tailConnected", true).put("generating", false))
        }
    }

    @Test fun localMarkdownSwitchPersistsBothChoices() {
        val prefs = (compose.activity.application as com.mycodex.mobile.MyCodexApplication).composerPreferences
        val original = prefs.simplifyMarkdown.value
        try {
            prefs.setSimplifyMarkdown(true)
            compose.setContent {
                LocalSettingsPage(ThemeMode.System, null, {}, { true }, NotificationSoundSettings(), { _, _ -> true }, PaddingValues())
            }
            val toggle = compose.onNodeWithTag("local_simplify_markdown")
            toggle.assertIsOn().performClick()
            toggle.assertIsOff()
            assertTrue(!ComposerPreferences(compose.activity).simplifyMarkdown.value)
            toggle.performClick().assertIsOn()
            assertTrue(ComposerPreferences(compose.activity).simplifyMarkdown.value)
        } finally { prefs.setSimplifyMarkdown(original) }
    }

    @Test fun markdownSwitchChangesVisibleAndAccessibleTextWithoutReopeningChat() {
        val prefs = (compose.activity.application as com.mycodex.mobile.MyCodexApplication).composerPreferences
        val original = prefs.simplifyMarkdown.value
        val raw = "# **你好**"
        replies["first"] = raw
        try {
            assertTrue(prefs.setSimplifyMarkdown(true))
            open()
            compose.runOnIdle {
                assertEquals("你好", body("first").text.toString())
                assertTrue(row("first").contentDescription.endsWith("你好"))
                assertTrue(prefs.setSimplifyMarkdown(false))
            }
            compose.runOnIdle {
                assertEquals(raw, body("first").text.toString())
                assertTrue(row("first").contentDescription.endsWith(raw))
                assertTrue(!ComposerPreferences(compose.activity).simplifyMarkdown.value)
            }
        } finally { prefs.setSimplifyMarkdown(original) }
    }

    @Test fun anOpenConversationCatchesUpWhenTheReplyArrivesWithoutAnotherEvent() {
        replies["first"] = "之前的回复"
        open()
        // A change event can arrive before the host's history includes the reply.
        announceChange()
        compose.runOnIdle { replies["second"] = "刚收到的回复" }
        compose.mainClock.advanceTimeBy(16_000)
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("The open conversation still shows only the previous reply",
                compose.activity.window.decorView.findViewWithTag<View>("coding_message_second")?.isShown == true)
            assertEquals("刚收到的回复", body("second").text.toString())
        }
        assertAtEnd()
    }

    @Test fun checksStopInBackgroundAndOfflineAndAnEditedReplyKeepsTheReadersPlace() {
        open()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.mainClock.advanceTimeBy(16_000)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.runOnIdle { canOperate = false }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(16_000)
        compose.runOnIdle {
            assertEquals(0, peeks)
            canOperate = true
        }
        compose.waitForIdle()
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -3000f) }
        compose.waitForIdle()
        val position = scrollPosition()
        compose.runOnIdle { replies["first"] = lines(270) }
        compose.mainClock.advanceTimeBy(16_000)
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(peeks > 0)
            assertEquals(lines(270), body("first").text.toString())
        }
        assertEquals(position, scrollPosition(), 0f)
    }

    @Test fun reconnectFollowsANewReplyWhenTheReaderWasAtTheBottom() {
        open()
        assertAtEnd()
        compose.runOnIdle {
            replies["second"] = lines(240)
            foregroundRefreshToken++
        }
        compose.waitForIdle()
        assertAtEnd()
        compose.runOnIdle { assertTrue(row("second").isShown) }
    }

    @Test fun liveQuotaAlertHandsOffToOneReadableHistoryMessage() {
        replies.clear()
        notices["session"] = "已切换到会话：主线：测试发送"
        open("session")
        val quota = "模型额度已用完，请等待额度恢复或切换账号。"
        val alert = hasText(quota) and SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.runOnIdle {
            assertTrue(remote.remoteEvents.tryEmit(RemoteEventPayload(null, null, "coding.message.failed",
                JSONObject().put("sessionId", "session").put("turnId", "turn")
                    .put("noticeId", "failure").put("noticeKind", "quota").put("noticeText", "private details"))))
        }
        compose.onNode(alert).assertExists()
        notices["failure"] = quota
        announceChange()
        compose.waitUntil(5_000) { compose.activity.window.decorView.findViewWithTag<View>("coding_message_failure") != null }
        compose.onNode(alert).assertDoesNotExist()
        compose.runOnIdle { assertEquals("系统：$quota", row("failure").contentDescription.toString()) }
    }

    @Test fun systemMessagesAreVisibleAndHaveAccessibleNamesBeforeAnyReply() {
        replies.clear()
        notices["session"] = "已切换到会话：主线：测试发送"
        notices["branch"] = "当前分支：主线"
        notices["failure"] = "额度已用完，请稍后再试或切换账号。"
        open("failure")
        compose.runOnIdle {
            notices.forEach { (id, text) ->
                assertTrue(row(id).isShown)
                assertEquals(text, body(id).text.toString())
                assertEquals("系统：$text", row(id).contentDescription.toString())
            }
        }
    }

    @Test fun opensFollowsAndReturnsToTheEndButLeavesAReaderWhoScrolledUpAlone() {
        open()
        assertAtEnd()
        assertUnfolded("first")

        // The reply grows while the reader is at its end.
        replies["first"] = lines(260)
        announceChange()
        assertAtEnd()

        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -3000f) }
        compose.waitForIdle()
        val readingPosition = scrollPosition()
        replies["first"] = lines(300)
        announceChange()
        assertEquals(readingPosition, scrollPosition())

        compose.onNodeWithTag("coding_message_list_bottom").performClick()
        assertAtEnd()
    }

    @Test fun aReplyStaysUnfoldedWhenANewerOneArrivesAndTheReadersOwnChoiceWins() {
        open()
        replies["second"] = lines(200)
        announceChange()
        assertUnfolded("second")
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
        assertUnfolded("first")

        compose.runOnIdle { assertTrue(row("first").performClick()) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(12, body("first").maxLines) }
        announceChange()
        compose.runOnIdle { assertEquals(12, body("first").maxLines) }
    }

    @Test fun leavingInTheMiddleOfAReplyAndReturningAfterANewerOneKeepsThePlaceAndTheFolds() {
        replies["log"] = lines(100)
        replies["other"] = lines(100)
        open()
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
        compose.runOnIdle { assertTrue(row("first").performClick()) }
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 4000f) }
        compose.waitForIdle()
        val reading = draft.readingMessageId to draft.readingOffset
        assertEquals("first", reading.first)
        assertTrue(reading.second > 0)

        leaveAndReturn { replies["second"] = lines(200) }
        assertEquals(reading, draft.readingMessageId to draft.readingOffset)
        assertUnfolded("first")

        // A folded message at the top stays folded, so what is read below it stays on screen.
        compose.runOnIdle { assertTrue(row("first").performClick()) }
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 300f) }
        compose.waitForIdle()
        val foldedReading = draft.readingMessageId to draft.readingOffset
        leaveAndReturn { replies["third"] = lines(200) }
        assertEquals(foldedReading, draft.readingMessageId to draft.readingOffset)
        compose.runOnIdle { assertEquals(12, body("first").maxLines) }
    }

    @Test fun aTapThatStopsTheListWhileItFollowsKeepsItWhereItStopped() {
        replies.clear()
        repeat(30) { replies["m$it"] = "短消息 $it" }
        open("m29")
        assertAtEnd()

        compose.mainClock.autoAdvance = false
        repeat(20) { replies["n$it"] = "新消息 $it" }
        val start = scrollPosition()
        compose.runOnUiThread { emitChange() }
        repeat(120) {
            if (scrollPosition() <= start + 300f) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                compose.mainClock.advanceTimeByFrame()
            }
        }
        list().performTouchInput { down(center) }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        list().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val stopped = scrollPosition()
        assertTrue(stopped > start)
        assertTrue(stopped < scrollEnd())

        replies["last"] = "最后"
        announceChange()
        assertEquals(stopped, scrollPosition())
    }

    @Test fun theKeyboardKeepsAReaderAtTheEndThereAndDoesNotMoveAnotherOne() {
        open()
        compose.runOnIdle { keyboardHeight = 300 }
        assertAtEnd()
        replies["first"] = lines(260)
        announceChange()
        assertAtEnd()

        compose.runOnIdle { keyboardHeight = 0 }
        assertAtEnd()
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -3000f) }
        compose.waitForIdle()
        val reading = draft.readingMessageId to draft.readingOffset
        compose.runOnIdle { keyboardHeight = 300 }
        compose.waitForIdle()
        assertEquals(reading, draft.readingMessageId to draft.readingOffset)
    }

    private val draft = CodingDraftViewModel()
    private var keyboardHeight by mutableStateOf(0)
    private var shown by mutableStateOf(true)
    private var foregroundRefreshToken by mutableStateOf(0)
    private var canOperate by mutableStateOf(true)

    private fun leaveAndReturn(meanwhile: () -> Unit) {
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        meanwhile()
        compose.runOnIdle { shown = true }
        compose.waitUntil(5_000) { compose.activity.window.decorView.findViewWithTag<View>("coding_message_first") != null }
        compose.waitForIdle()
    }

    private fun open(expected: String = replies.keys.last()) {
        val repository = CodingRemoteRepository(remote)
        compose.setContent {
            if (shown) CodingMessageListPage("session", "device", "标题", repository = repository,
                contentPadding = PaddingValues(bottom = keyboardHeight.dp), retainedDraft = draft,
                foregroundRefreshToken = foregroundRefreshToken, canOperate = canOperate)
        }
        compose.waitUntil(5_000) { compose.activity.window.decorView.findViewWithTag<View>("coding_message_$expected") != null }
        compose.waitForIdle()
    }

    private fun emitChange() = assertTrue(remote.remoteEvents.tryEmit(
        RemoteEventPayload(null, null, "coding.session.updated", JSONObject().put("sessionId", "session"))))

    private fun announceChange() {
        compose.runOnIdle { emitChange() }
        compose.waitForIdle()
    }

    private fun lines(count: Int) = (1..count).joinToString("\n") { "第 $it 行" }

    private fun list(): SemanticsNodeInteraction = compose.onNode(
        androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))

    private fun scrollPosition(): Float =
        list().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun scrollEnd(): Float =
        list().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    /** A lazy list reports a maximum beyond its position for as long as it can scroll on. */
    private fun assertAtEnd() {
        compose.waitForIdle()
        val range = list().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(range.maxValue(), range.value(), 0f)
        compose.onNode(hasContentDescription("转到底部")).assertDoesNotExist()
    }

    private fun row(id: String): ViewGroup = compose.activity.window.decorView.findViewWithTag("coding_message_$id")
    private fun body(id: String) = row(id).getChildAt(1) as TextView
    private fun assertUnfolded(id: String) = compose.runOnIdle { assertEquals(Int.MAX_VALUE, body(id).maxLines) }
}
