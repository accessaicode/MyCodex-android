package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteToolInputControllerTest {
    @Test
    fun requestedEvent_becomesActiveRequest() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        val controller = testController(events)

        controller.start()
        events.emit(toolInputRequested("input-1"))
        advanceUntilIdle()

        assertEquals("input-1", controller.state.value.activeRequest?.requestId)
        controller.stop()
    }

    @Test
    fun submit_sendsAnswersAndClearsOnSuccess() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        var capturedAnswers: Map<String, List<String>>? = null
        val controller = RemoteToolInputController(
            scope = this,
            remoteEvents = events,
            responder = { _, answers ->
                capturedAnswers = answers
                RemoteToolInputResponseResult(RemoteToolInputResponseState.Completed, completed = true)
            },
            canceler = { RemoteToolInputResponseResult(RemoteToolInputResponseState.Canceled, completed = true, canceled = true) },
        )

        controller.start()
        events.emit(toolInputRequested("input-1"))
        advanceUntilIdle()
        controller.updateAnswer("choice", listOf("continue"))
        controller.submit()
        advanceUntilIdle()

        assertEquals(listOf("continue"), capturedAnswers?.get("choice"))
        assertNull(controller.state.value.activeRequest)
        controller.stop()
    }

    @Test
    fun cancelAsyncQuestion_reportsIgnoreFailureAndKeepsRequest() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        var canceledRequestId: String? = null
        val controller = RemoteToolInputController(
            scope = this,
            remoteEvents = events,
            responder = { _, _ -> RemoteToolInputResponseResult(RemoteToolInputResponseState.Completed, completed = true) },
            canceler = { requestId ->
                canceledRequestId = requestId
                RemoteToolInputResponseResult(RemoteToolInputResponseState.Error, errorCode = "operation_failed")
            },
        )

        controller.start()
        events.emit(toolInputRequested("async:thread-1:item-1", kind = "async"))
        advanceUntilIdle()
        controller.cancel()
        advanceUntilIdle()

        assertEquals("async:thread-1:item-1", canceledRequestId)
        assertEquals("async:thread-1:item-1", controller.state.value.activeRequest?.requestId)
        assertEquals("忽略失败：电脑执行失败，请稍后重试。", controller.state.value.statusText)
        controller.stop()
    }

    @Test
    fun retainPendingKeepsAnswersForStillPendingRequestAndDropsStaleOnes() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        val controller = testController(events)
        controller.start()
        events.emit(toolInputRequested("input-1"))
        events.emit(toolInputRequested("input-2"))
        advanceUntilIdle()
        controller.updateAnswer("choice", listOf("A"))
        controller.select("input-2")
        assertNull(controller.state.value.answers["choice"])
        controller.updateAnswer("choice", listOf("B"))
        controller.select("input-1")
        assertEquals(listOf("A"), controller.state.value.answers["choice"])

        val known = controller.knownRequestIds()
        controller.retainPending(known, setOf("input-1"))
        assertEquals("input-1", controller.state.value.activeRequest?.requestId)
        assertEquals(listOf("A"), controller.state.value.answers["choice"])
        assertEquals(setOf("input-1"), controller.knownRequestIds())

        controller.retainPending(controller.knownRequestIds(), emptySet())
        assertNull(controller.state.value.activeRequest)
        controller.stop()
    }

    @Test fun preservesFreeTextMarkerAndSecretWhitespaceWithEnvelopeRequestId() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        var answers: Map<String, List<String>>? = null
        val c = RemoteToolInputController(this, events,
            responder = { _, value -> answers = value; RemoteToolInputResponseResult(RemoteToolInputResponseState.Completed, completed = true) },
            canceler = { error("unexpected cancel") })
        c.start()
        val event = toolInputRequested("envelope")
        event.payload.remove("requestId")
        event.payload.getJSONArray("questions").put(JSONObject().put("id", "secret").put("question", "测试").put("isSecret", true))
        events.emit(event)
        advanceUntilIdle()
        c.updateAnswer("choice", listOf("__other__"))
        c.updateAnswer("secret", listOf("  example  "))
        c.submit()
        advanceUntilIdle()
        assertEquals(listOf("__other__"), answers?.get("choice"))
        assertEquals(listOf("  example  "), answers?.get("secret"))
        c.stop()
    }

    private fun TestScope.testController(events: MutableSharedFlow<RemoteEventPayload>): RemoteToolInputController {
        return RemoteToolInputController(
            scope = this,
            remoteEvents = events,
            responder = { _, _ -> RemoteToolInputResponseResult(RemoteToolInputResponseState.Completed, completed = true) },
            canceler = { RemoteToolInputResponseResult(RemoteToolInputResponseState.Canceled, completed = true, canceled = true) },
        )
    }

    private fun toolInputRequested(requestId: String, kind: String? = null): RemoteEventPayload {
        return RemoteEventPayload(
            requestId = requestId,
            operationId = null,
            eventType = "tool.input.requested",
            payload = JSONObject()
                .put("requestId", requestId)
                .apply { if (kind != null) put("kind", kind) }
                .put("questions", JSONArray().put(JSONObject().put("id", "choice").put("question", "请选择"))),
        )
    }
}
