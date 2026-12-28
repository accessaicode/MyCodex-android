package com.mycodex.mobile.account

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mycodex.mobile.NativeControlsTestActivity
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import com.mycodex.mobile.ui.theme.MyCodexTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ModelProvidersPageTest {
    @get:Rule val composeRule = createAndroidComposeRule<NativeControlsTestActivity>()

    private val computer = Computer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = mutableStateOf(newController())
    private val connected = mutableStateOf(true)
    private val height = mutableStateOf(Dp.Unspecified)
    private val refreshes = mutableIntStateOf(0)

    @Test fun switchingAsksFirstAndThenShowsTheNewCurrentProvider() {
        showPage()
        status("当前提供商：提供商a")
        composeRule.runOnIdle { assertFalse(row("a").isClickable) }

        click("b")
        composeRule.onNodeWithText("取消").performClick()
        composeRule.runOnIdle { assertEquals(emptyList<String>(), computer.applied) }

        click("b")
        confirm()
        status("已切换到「提供商b」。")
        composeRule.runOnIdle {
            assertEquals(listOf("b"), computer.applied)
            assertEquals("提供商b，当前，第三方 API", row("b").contentDescription.toString())
        }
    }

    @Test fun aLaterRefreshReplacesTheOutcomeOfAnEarlierSwitch() {
        showPage()
        click("b")
        confirm()
        status("已切换到「提供商b」。")

        composeRule.runOnIdle { computer.current = "c"; refreshes.intValue++ }
        status("当前提供商：提供商c")
    }

    @Test fun anOutdatedListIsMarkedAndCannotSwitchUntilItIsRead() {
        showPage()
        click("b")
        composeRule.runOnIdle { computer.listFails = true }
        confirm()
        composeRule.onNodeWithTag("model_providers_status").assertTextContains("列表没有刷新成功", substring = true)
        composeRule.runOnIdle {
            assertEquals("提供商a，上次读取时为当前，第三方 API", row("a").contentDescription.toString())
            assertFalse(row("c").isClickable)
            computer.listFails = false
        }
        composeRule.onNodeWithTag("model_providers_refresh").performClick()
        status("当前提供商：提供商b")
        composeRule.runOnIdle { assertTrue(row("c").isClickable) }
    }

    @Test fun aQuestionAboutAnOldListIsNotSent() {
        showPage()
        click("b")
        composeRule.runOnIdle { computer.current = "b"; refreshes.intValue++ }
        composeRule.waitForIdle()
        confirm()
        composeRule.onNodeWithTag("model_providers_status").assertTextContains("没有切换", substring = true)
        composeRule.runOnIdle { assertEquals(emptyList<String>(), computer.applied) }
    }

    @Test fun aReplacedConnectionStartsThePageOver() {
        val pending = CompletableDeferred<Unit>()
        computer.beforeApply = { pending.await() }
        showPage()
        click("b")
        confirm()
        composeRule.onNodeWithTag("model_providers_status").assertTextContains("正在切换到", substring = true)

        composeRule.runOnIdle {
            pending.completeExceptionally(CancellationException("device_selection_revoked"))
            controller.value = newController()
        }
        status("当前提供商：提供商a")
        composeRule.runOnIdle { assertTrue(row("b").isClickable) }
    }

    @Test fun theOutcomeStaysOnScreenFarDownTheList() {
        computer.ids = (1..40).map { "p$it" }
        computer.current = "p1"
        showPage()
        composeRule.onNodeWithTag("model_providers_list").performScrollToIndex(39)
        click("p39")
        confirm()
        status("已切换到「提供商p39」。")
        composeRule.onNodeWithTag("model_providers_status").assertIsDisplayed()
    }

    @Test fun losingTheConnectionWithdrawsTheQuestion() {
        showPage()
        click("b")
        composeRule.onNodeWithTag("model_provider_confirm").assertIsDisplayed()
        composeRule.runOnIdle { connected.value = false }
        composeRule.onNodeWithTag("model_provider_confirm").assertDoesNotExist()
        composeRule.runOnIdle { assertFalse(row("b").isClickable); connected.value = true }
        composeRule.runOnIdle { assertTrue(row("b").isClickable) }
        composeRule.runOnIdle { assertEquals(emptyList<String>(), computer.applied) }
    }

    @Test fun aVeryLongNameKeepsTheAnswersInTheQuestion() {
        val long = "很长的名称".repeat(39)
        computer.ids = listOf("a", long)
        showPage(fontScale = 2f)
        composeRule.onNodeWithTag("model_providers_list").performScrollToIndex(1)
        click(long)
        composeRule.onNodeWithTag("model_provider_confirm").assertIsDisplayed()
        composeRule.onNodeWithText("取消").assertIsDisplayed()
    }

    @Test fun aVeryLongNameLeavesRoomForTheList() {
        height.value = 156.dp
        computer.current = "很长的名称".repeat(39)
        computer.ids = listOf(computer.current, "b")
        showPage(fontScale = 2f)
        composeRule.onNodeWithTag("model_providers_list").performScrollToIndex(2)
        composeRule.onNodeWithTag("model_providers_refresh").assertIsDisplayed()
    }

    @After fun stop() = scope.cancel()

    private fun newController() = ModelProvidersController(scope, ModelProvidersRepository(computer))

    private fun showPage(fontScale: Float = 1f) = composeRule.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            MyCodexTheme(dynamicColor = false) {
                Box(Modifier.height(height.value)) {
                    ModelProvidersPage(controller.value, connected.value, PaddingValues(), refreshes.intValue)
                }
            }
        }
    }

    private fun status(text: String) {
        composeRule.onNodeWithTag("model_providers_status").assertTextContains(text)
    }

    private fun click(id: String) = composeRule.runOnIdle { assertTrue(row(id).performClick()) }.let { }

    private fun confirm() {
        composeRule.onNodeWithTag("model_provider_confirm").performClick()
    }

    private fun row(id: String): View =
        composeRule.activity.window.decorView.findViewWithTag("model_provider_$id")

    private class Computer : RemoteCommandGateway {
        var ids = listOf("a", "b", "c")
        var current = "a"
        var listFails = false
        var beforeApply: suspend () -> Unit = {}
        val applied = mutableListOf<String>()

        override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
            if (command.commandType == "host.provider.apply") {
                beforeApply()
                current = command.payload.getString("providerId")
                applied += current
                return RemoteEventPayload(command.requestId, command.operationId, "host.provider.apply.result",
                    JSONObject().put("reconnected", true))
            }
            if (listFails) return RemoteEventPayload(command.requestId, null, "system.error", errorCode = "request_timeout")
            return RemoteEventPayload(command.requestId, null, "host.providers.list.result",
                JSONObject().put("aggregating", false).put("reconnectRequired", false).put("providers", JSONArray(ids.map { id ->
                    JSONObject().put("id", id).put("version", "v1").put("name", "提供商$id").put("kind", "responses")
                        .put("current", id == current).put("changed", false)
                })))
        }
    }
}
