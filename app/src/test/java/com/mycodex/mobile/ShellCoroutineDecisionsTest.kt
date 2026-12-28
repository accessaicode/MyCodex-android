package com.mycodex.mobile

import com.mycodex.mobile.devices.retryConnectionUntilDone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShellCoroutineDecisionsTest {
    /** Like MyCodexApplication.selectDevice: the attempt runs in its own withContext job, which a user switch cancels. */
    private suspend fun selection(jobs: MutableList<Job>, result: CompletableDeferred<Boolean>): Boolean =
        withContext(CoroutineName("selection")) {
            jobs += currentCoroutineContext()[Job]!!
            result.await()
        }

    @Test fun preemptedReconnectAttemptIsRetriedInsteadOfEndingTheLoop() = runTest {
        val jobs = mutableListOf<Job>()
        val results = mutableListOf<CompletableDeferred<Boolean>>()
        var finished = false
        val loop = launch {
            retryConnectionUntilDone {
                survivingPreemption { selection(jobs, CompletableDeferred<Boolean>().also { results += it }) }
            }
            finished = true
        }
        runCurrent()
        jobs.single().cancel() // A user switch preempts the background attempt.
        runCurrent()
        assertFalse("the loop keeps retrying", loop.isCompleted)
        advanceUntilIdle()
        assertEquals("retried after the backoff", 2, jobs.size)
        results.last().complete(true)
        advanceUntilIdle()
        assertTrue(finished)
        assertFalse(loop.isCancelled)
    }

    @Test fun cancellingTheLoopItselfStillStopsIt() = runTest {
        var attempts = 0
        val loop = launch {
            retryConnectionUntilDone { survivingPreemption { attempts++; awaitCancellation() } }
        }
        runCurrent()
        loop.cancel()
        advanceUntilIdle()
        assertTrue(loop.isCancelled)
        assertEquals(1, attempts)
    }

    @Test fun anOpenedNoticeIsClearedWhenBackCancelsItsSwitch() = runTest {
        val open = MutableStateFlow<String?>("notice")
        val jobs = mutableListOf<Job>()
        val handler = launch {
            try { open.handleOpened("notice") { selection(jobs, CompletableDeferred()) } } catch (_: kotlinx.coroutines.CancellationException) {}
        }
        runCurrent()
        jobs.single().cancel() // Back: CancelAndStay cancels only the selection.
        advanceUntilIdle()
        assertTrue(handler.isCompleted)
        assertNull("later switches must not keep waiting for this notice", open.value)
    }

    @Test fun anOpenedNoticeStaysForTheNextHandlerWhenItsHandlerIsCancelled() = runTest {
        val open = MutableStateFlow<String?>("notice")
        val handler = launch { open.handleOpened("notice") { awaitCancellation() } }
        runCurrent()
        handler.cancel() // Recreation or a key change: the new composition handles it.
        advanceUntilIdle()
        assertEquals("notice", open.value)
    }

    @Test fun handledNoticeIsClearedOnlyIfStillTheOpenOne() = runTest {
        val open = MutableStateFlow<String?>("first")
        open.handleOpened("first") { open.value = "second" }
        assertEquals("second", open.value)
        open.handleOpened("second") {}
        assertNull(open.value)
        open.value = "third"
        try { open.handleOpened("third") { error("cloud error") } } catch (_: IllegalStateException) {}
        assertNull(open.value)
    }

    @Test fun backFromANoticeChatReturnsOnlyWithItsDraftBackup() {
        val origin = JSONObject().put("activeScreen", AppScreen.Main.name).put("noticeAccount", "me").toString()
        val backup = JSONObject().put("coding", JSONObject())
        assertEquals(NoticeBack.ReturnToOrigin, noticeBack(origin, "me", onChat = true) { backup })
        // A switch that ended the context finished after the state was saved: the backup is gone after process death.
        assertEquals(NoticeBack.ForgetThenNormal, noticeBack(origin, "me", onChat = true) { null })
        assertEquals(NoticeBack.ForgetThenNormal, noticeBack(origin, "me", onChat = true) { error("unreadable") })
        assertEquals(NoticeBack.ForgetThenNormal, noticeBack(origin, "someone else", onChat = true) { backup })
        assertEquals(NoticeBack.ForgetThenNormal, noticeBack("{broken", "me", onChat = true) { backup })
        assertEquals(NoticeBack.Normal, noticeBack(origin, "me", onChat = false) { backup })
        assertEquals(NoticeBack.Normal, noticeBack(null, "me", onChat = true) { backup })
        var read = false
        noticeBack(origin, "me", onChat = false) { read = true; backup }
        assertFalse("pages other than chats never touch the backup", read)
    }
}
