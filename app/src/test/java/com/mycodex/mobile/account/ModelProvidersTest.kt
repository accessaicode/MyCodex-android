package com.mycodex.mobile.account

import com.mycodex.mobile.relay.PendingRemoteWrites
import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModelProvidersTest {
    private val sent = mutableListOf<RemoteCommandPayload>()

    @Test fun listParsesOptionalFieldsAndWhichRowsCanSwitch() = runTest {
        val payload = JSONObject().put("aggregating", false).put("reconnectRequired", false).put("providers", JSONArray()
            .put(row("a", current = true))
            .put(row("b").put("accountLabel", "me@example.com"))
            .put(row("c").put("unavailableReason", "api_key_missing"))
            .put(row("d", current = true).put("changed", true)))
        val snapshot = repository { reply(it, "host.providers.list.result", payload) }.load().snapshot!!

        assertEquals(listOf(false, true, false, true), snapshot.providers.map { it.canSwitch })
        assertEquals("a", snapshot.current?.id)
        assertNull(snapshot.providers[0].accountLabel)
        assertEquals("当前，第三方 API，m", snapshot.providers[0].detailText())
        assertEquals("第三方 API，m，me@example.com", snapshot.providers[1].detailText())
        assertEquals("缺少 API Key，请在电脑上填写，第三方 API，m", snapshot.providers[2].detailText())
        assertEquals("上次读取时为当前，第三方 API，m", snapshot.providers[0].detailText(outdated = true))
        assertEquals("当前提供商：a", providersStatusText(snapshot, null))
        assertTrue(providersStatusText(snapshot.copy(providers = listOf(provider("b"))), null).startsWith("暂时无法确认"))
    }

    @Test fun malformedListIsAnErrorInsteadOfAnEmptyList() = runTest {
        assertEquals("providers_not_loaded",
            repository { reply(it, "host.providers.list.result", JSONObject()) }.load().errorCode)
        assertEquals("connection_unavailable", ModelProvidersRepository(null).load().errorCode)
    }

    @Test fun aListRequestTheComputerIsStillAnsweringIsAskedAgain() = runTest {
        var busy = 2
        val list = JSONObject().put("aggregating", false).put("reconnectRequired", false).put("providers", JSONArray().put(row("a")))
        val result = repository { if (busy-- > 0) error(it, "account_busy") else reply(it, "host.providers.list.result", list) }.load()
        assertEquals("a", result.snapshot?.providers?.single()?.id)
        assertEquals(3, sent.size)
        assertEquals("account_busy", repository { error(it, "account_busy") }.load().errorCode)
    }

    @Test fun supportComesFromTheComputersCapabilities() = runTest {
        fun with(vararg names: String) =
            repository { reply(it, "host.capabilities.result", JSONObject().put("capabilities", JSONArray(names.toList()))) }
        assertEquals(true, with("conversation.goals.v1", "authentication.providers.v1").supported())
        assertEquals(false, with("conversation.goals.v1").supported())
        assertEquals(false, repository { error(it, "unsupported_command") }.supported())
        assertNull(repository { error(it, "request_timeout") }.supported())
        assertNull(repository { null }.supported())
    }

    @Test fun everyTapIsANewOperationForTheVersionOnScreen() = runTest {
        val repository = repository { reply(it, "host.provider.apply.result", JSONObject().put("reconnected", true)) }
        assertEquals(ProviderSwitchReply.Applied(true), repository.switchTo(provider("b")))
        repository.switchTo(provider("b"))

        assertEquals("b", sent[0].payload.getString("providerId"))
        assertEquals("v1", sent[0].payload.getString("expectedVersion"))
        assertTrue(sent[0].keepConnectionOnTimeout)
        assertNotNull(PendingRemoteWrites.operationCreatedAtMillis(sent[0].operationId!!))
        assertNotEquals(sent[0].operationId, sent[1].operationId)
    }

    @Test fun onlyALostReplyLeavesTheOutcomeOpen() = runTest {
        assertEquals(ProviderSwitchReply.Unknown, repository { null }.switchTo(provider("b")))
        assertEquals(ProviderSwitchReply.Unknown, repository { error(it, "request_timeout") }.switchTo(provider("b")))
        assertEquals(ProviderSwitchReply.Unknown, repository { error(it, "operation_outcome_unknown") }.switchTo(provider("b")))
        assertEquals(ProviderSwitchReply.Refused("runtime_busy"), repository { error(it, "runtime_busy") }.switchTo(provider("b")))
        assertEquals(ProviderSwitchReply.Refused("connection_unavailable"), ModelProvidersRepository(null).switchTo(provider("b")))
    }

    @Test fun statusNeverClaimsASwitchTheListContradicts() {
        val target = provider("b")
        fun after(current: String, reconnect: Boolean = false) =
            ModelProvidersSnapshot(reconnect, listOf(provider("a", current == "a"), provider("b", current == "b")))

        assertEquals("已切换到「b」。", switchStatusText(target, ProviderSwitchReply.Applied(true), after("b")))
        assertEquals("已切换到「b」。", switchStatusText(target, ProviderSwitchReply.Unknown, after("b")))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Applied(false), after("b", true)).contains("没有重新连接"))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Applied(true), after("a")).contains("仍是「a」"))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Unknown, after("a")).contains("仍是「a」"))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Applied(true), null).contains("列表没有刷新成功"))
        val renamed = ModelProvidersSnapshot(false, listOf(provider("b", current = true).copy(name = "新名字", version = "v2")))
        assertEquals("已切换到「新名字」。", switchStatusText(target, ProviderSwitchReply.Unknown, renamed))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Unknown, null).startsWith("没有确认切换结果。列表没有刷新成功"))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Refused("runtime_busy"), null).contains("列表没有刷新成功"))
        assertEquals("已切换到「b」。", switchStatusText(target, ProviderSwitchReply.Applied(false), after("b")))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Refused("runtime_busy"), after("a")).startsWith("没有切换："))
        assertFalse(switchStatusText(target, ProviderSwitchReply.Refused("operation_unknown"), null).contains("没有切换"))
    }

    @Test fun recoveryAdviceFollowsTheNewerList() {
        val target = provider("b")
        fun after(reconnect: Boolean) = ModelProvidersSnapshot(reconnect, listOf(provider("a", current = true)))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Refused("settings_window_open"), after(true)).contains("重试连接"))
        assertTrue(switchStatusText(target, ProviderSwitchReply.Refused("reconnect_required"), after(false)).contains("现在已恢复"))
    }

    @Test fun overlappingRefreshesNeverOverlapOnTheComputer() = runTest {
        var active = 0
        var most = 0
        val controller = controller { command ->
            most = maxOf(most, ++active)
            delay(5_000)
            active--
            list(command, if (sent.size == 1) "a" else "b")
        }
        controller.refresh()
        advanceTimeBy(1_000)
        controller.refresh()
        controller.refresh()
        advanceUntilIdle()
        assertEquals(1, most)
        assertEquals(2, sent.size)
        assertEquals("b", controller.snapshot?.current?.id)
        assertFalse(controller.loading)
    }

    @Test fun aPageOpenedDuringASwitchWaitsForItsResult() = runTest {
        var current = "a"
        val controller = controller { command ->
            if (command.commandType == "host.provider.apply") {
                delay(5_000)
                current = "b"
                reply(command, "host.provider.apply.result", JSONObject().put("reconnected", true))
            } else list(command, current)
        }
        controller.switchTo(provider("b"))
        advanceTimeBy(1_000)
        controller.refresh()
        controller.switchTo(provider("a"))
        assertEquals("b", controller.switchingTo?.id)
        advanceUntilIdle()
        assertEquals(listOf("host.provider.apply", "host.providers.list"), sent.map { it.commandType })
        assertEquals("b", controller.snapshot?.current?.id)
        assertEquals("已切换到「b」。", controller.switchStatus)
        assertNull(controller.switchingTo)
    }

    private fun list(command: RemoteCommandPayload, current: String) = reply(command, "host.providers.list.result",
        JSONObject().put("aggregating", false).put("reconnectRequired", false)
            .put("providers", JSONArray(listOf("a", "b").map { row(it, current == it) })))

    private fun TestScope.controller(answer: suspend (RemoteCommandPayload) -> RemoteEventPayload?) =
        ModelProvidersController(this, repository(answer))

    private fun provider(id: String, current: Boolean = false) =
        ModelProvider(id, "v1", id, "responses", "m", null, current, false, null)

    private fun row(id: String, current: Boolean = false) = JSONObject().put("id", id).put("version", "v1").put("name", id)
        .put("kind", "responses").put("model", "m").put("accountLabel", JSONObject.NULL).put("current", current)
        .put("changed", false).put("unavailableReason", JSONObject.NULL)

    private fun reply(command: RemoteCommandPayload, type: String, payload: JSONObject) =
        RemoteEventPayload(command.requestId, command.operationId, type, payload)

    private fun error(command: RemoteCommandPayload, code: String) =
        RemoteEventPayload(command.requestId, command.operationId, "remote.error", errorCode = code)

    private fun repository(answer: suspend (RemoteCommandPayload) -> RemoteEventPayload?) =
        ModelProvidersRepository(object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload? {
                sent += command
                return answer(command)
            }
        })
}
