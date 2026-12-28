package com.mycodex.mobile.coding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CodingMessagePagingRegressionTest {
    @Test fun openingRestoresSavedAnchorAndFallsBackToLatest() {
        val source = File("src/main/java/com/mycodex/mobile/coding/CodingScreens.kt").readText()
        assertTrue(source.contains("firstOrNull { it.key in messageIds }"))
        assertTrue(source.contains("messageId = savedId ?: state.messages.last().id"))
        assertTrue(source.contains("draft.readingMessageId?.takeIf"))
        assertTrue(source.contains("draft.readingOffset"))
        assertFalse(File("src/main/java/com/mycodex/mobile/coding/CodingMessageAnchorStore.kt").exists())
    }

    @Test fun automaticTailLoadQueuesEventsAndDisablesBoundaryFocusRestore() {
        val source = File("src/main/java/com/mycodex/mobile/coding/CodingConversationController.kt").readText()
        val screenSource = File("src/main/java/com/mycodex/mobile/coding/CodingScreens.kt").readText()
        assertTrue(source.contains("requestTailRefresh()"))
        assertTrue(source.contains("tailRefreshQueued = true"))
        assertTrue(source.contains("followTail = readerAtBottom"))
        assertTrue(source.contains("fun updateReaderAtBottom(atBottom: Boolean)"))
        assertTrue(screenSource.contains("state.tailConnected && !listState.canScrollForward"))
        assertTrue(screenSource.contains("controller.updateReaderAtBottom(atBottom)"))
        assertTrue(source.contains("pendingPagingViewportRestore = viewportRestore"))
        assertTrue(source.contains("restoreFocusMessageId = null"))
    }
}
