package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteApprovalControllerTest {
    @Test fun inFlightDecisionCannotSelectOrReportFailureOnAnotherRequest() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>()
        val response = CompletableDeferred<RemoteApprovalResponseResult>()
        val controller = RemoteApprovalController(this, events) { _, _ -> response.await() }
        controller.start()
        for (id in listOf("first", "second")) {
            events.emit(RemoteEventPayload(id, null, "approval.requested", JSONObject().put("requestId", id)))
        }
        advanceUntilIdle()
        controller.respond(RemoteApprovalDecision.Decline)
        assertFalse(controller.select("second"))
        events.emit(RemoteEventPayload("first", null, "approval.completed"))
        advanceUntilIdle()
        response.complete(RemoteApprovalResponseResult(RemoteApprovalResponseState.Error, errorCode = "offline"))
        advanceUntilIdle()
        assertEquals(listOf("second"), controller.requests.value.map { it.requestId })
        assertNull(controller.state.value.statusText)
        controller.respond(RemoteApprovalDecision.AllowOnce, "first")
        assertFalse(controller.state.value.submitting)
        controller.stop()
    }

    @Test fun selectingAQueuedRequestDoesNotDecideEitherRequest() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        val controller = RemoteApprovalController(this, events) { _, _ -> error("unexpected decision") }
        controller.start()
        for (id in listOf("first", "second")) {
            events.tryEmit(RemoteEventPayload(requestId = id, operationId = null, eventType = "approval.requested",
                payload = JSONObject().put("requestId", id).put("sessionId", id)))
        }
        advanceUntilIdle()
        assertEquals(2, controller.requests.value.size)
        controller.select("second")
        assertEquals("second", controller.state.value.activeRequest?.requestId)
        controller.retainPending(controller.knownRequestIds(), setOf("first"))
        assertEquals("first", controller.state.value.activeRequest?.requestId)
        assertEquals(1, controller.requests.value.size)
        controller.stop()
    }

    @Test
    fun approvalRequestedBecomesActiveRequestAndCompletionClearsIt() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        val controller = RemoteApprovalController(
            scope = this,
            remoteEvents = events,
            responder = { _, _ -> RemoteApprovalResponseResult(RemoteApprovalResponseState.Completed, completed = true) },
        )

        controller.start()
        events.tryEmit(
            RemoteEventPayload(
                requestId = "approval-1",
                operationId = null,
                eventType = "approval.requested",
                payload = JSONObject()
                    .put("requestId", "approval-1")
                    .put("title", "命令请求")
                    .put("questionText", "运行构建？"),
            ),
        )
        advanceUntilIdle()

        assertEquals("approval-1", controller.state.value.activeRequest?.requestId)

        events.tryEmit(
            RemoteEventPayload(
                requestId = "approval-1",
                operationId = null,
                eventType = "approval.completed",
                payload = JSONObject().put("requestId", "approval-1"),
            ),
        )
        advanceUntilIdle()

        assertNull(controller.state.value.activeRequest)
        controller.stop()
    }

    @Test
    fun requestNotFoundResponseClearsActiveRequest() = runTest {
        val events = MutableSharedFlow<RemoteEventPayload>(extraBufferCapacity = 4)
        val controller = RemoteApprovalController(
            scope = this,
            remoteEvents = events,
            responder = { _, _ ->
                RemoteApprovalResponseResult(
                    RemoteApprovalResponseState.Error,
                    errorCode = "request_not_found",
                )
            },
        )

        controller.start()
        events.tryEmit(
            RemoteEventPayload(
                requestId = "approval-1",
                operationId = null,
                eventType = "approval.requested",
                payload = JSONObject()
                    .put("requestId", "approval-1")
                    .put("title", "命令请求")
                    .put("questionText", "运行构建？"),
            ),
        )
        advanceUntilIdle()

        controller.respond(RemoteApprovalDecision.Decline)
        advanceUntilIdle()

        assertNull(controller.state.value.activeRequest)
        controller.stop()
    }
}
