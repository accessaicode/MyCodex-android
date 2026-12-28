package com.mycodex.mobile.coding

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CompleteMessageReaderTest {
    @Test
    fun completeReader_usesExplicitChunksAndSafStreaming() {
        val source = File("src/main/java/com/mycodex/mobile/coding/CodingCompleteMessagePage.kt").readText()
        assertTrue(source.contains("ActivityResultContracts.CreateDocument(\"text/plain\")"))
        assertTrue(source.contains("repository.readMessageContent"))
        assertTrue(source.contains("OutputStreamWriter(stream, Charsets.UTF_8)"))
        assertTrue(source.contains("while (!complete)"))
        assertTrue(!source.contains("createTempFile"))
    }

    @Test
    fun completeReader_savesOffTheMainThreadAndNeverLeavesAPartialFile() {
        val source = File("src/main/java/com/mycodex/mobile/coding/CodingCompleteMessagePage.kt").readText()
        val save = source.substringAfter("private suspend fun saveCompleteMessage(").substringBefore("private fun discard(")

        assertTrue(save.contains("withContext(Dispatchers.IO)"))
        assertTrue(save.contains("catch (cancelled: CancellationException)"))
        assertTrue(save.contains("throw cancelled"))
        assertTrue(save.contains("discard(context, uri, failure)"))
        assertTrue(source.contains("DocumentsContract.deleteDocument"))
        // Progress and the outcome are announced; host codes are not shown raw.
        assertTrue(source.contains("\"正在保存完整消息…\""))
        assertTrue(source.contains("\"已保存完整消息。\""))
        assertTrue(source.contains("remoteErrorText(code)"))
        assertTrue(!source.contains("操作失败：\$it"))
    }

    @Test
    fun completeReader_followsContentChangesAndReturnsFocusToTheMessage() {
        val page = File("src/main/java/com/mycodex/mobile/coding/CodingCompleteMessagePage.kt").readText()
        val screens = File("src/main/java/com/mycodex/mobile/coding/CodingScreens.kt").readText()
        val opened = screens.substringAfter("completeMessage?.let { opened ->").substringBefore("return\n")

        assertTrue(page.contains("code == \"message_content_changed\""))
        assertTrue(page.contains("onContentChanged()"))
        assertTrue(opened.contains("state.messages.firstOrNull { it.id == opened.id } ?: opened"))
        assertTrue(opened.contains("onContentChanged = controller::reload"))
        assertTrue(opened.contains("returnFocusMessageId = opened.id"))
    }
}
