package com.mycodex.mobile.relay

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteCommandSingleFlightTest {
    @Test
    fun cancelledOldPageDoesNotCancelTheNewPagesSharedLoad() = runTest {
        val singleFlight = RemoteCommandSingleFlight<String>()
        val oldPage = async { singleFlight.run("coding:session_a") { awaitCancellation() } }
        runCurrent()
        var retries = 0
        val newPage = async {
            singleFlight.run("coding:session_a") { retries++; "messages" }
        }
        runCurrent()
        oldPage.cancelAndJoin()

        assertEquals("messages", newPage.await())
        assertEquals(1, retries)
    }

    @Test
    fun cancellingAWaitingPageDoesNotRetryOrCancelTheOriginalLoad() = runTest {
        val singleFlight = RemoteCommandSingleFlight<String>()
        val release = CompletableDeferred<String>()
        val owner = async { singleFlight.run("coding:session_a") { release.await() } }
        runCurrent()
        var retries = 0
        val waiter = async { singleFlight.run("coding:session_a") { retries++; "retry" } }
        runCurrent()
        waiter.cancelAndJoin()
        release.complete("messages")

        assertEquals("messages", owner.await())
        assertTrue(waiter.isCancelled)
        assertEquals(0, retries)
    }

    @Test
    fun concurrentRequestsWithSameKeyShareOneOperation() = runTest {
        val singleFlight = RemoteCommandSingleFlight<String>()
        val release = CompletableDeferred<Unit>()
        var operationCount = 0

        val first = async {
            singleFlight.run("coding:session_a") {
                operationCount += 1
                release.await()
                "result"
            }
        }
        runCurrent()
        val second = async {
            singleFlight.run("coding:session_a") {
                operationCount += 1
                "duplicate"
            }
        }
        runCurrent()

        assertEquals(1, operationCount)
        release.complete(Unit)
        assertEquals("result", first.await())
        assertEquals("result", second.await())
    }
}
