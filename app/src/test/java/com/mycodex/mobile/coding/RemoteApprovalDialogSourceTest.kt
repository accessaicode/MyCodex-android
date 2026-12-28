package com.mycodex.mobile.coding

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RemoteApprovalDialogSourceTest {
    @Test
    fun dialogShowsWhatIsBeingApprovedBelowTheQuestion() {
        val source = readSource("app", "src", "main", "java", "com", "mycodex", "mobile", "coding", "RemoteApprovalDialog.kt")
        val body = source.substringAfter("text = {").substringBefore("confirmButton = {")

        assertTrue(source.contains("Text(request.questionText)"))
        assertTrue(source.contains("verticalScroll(rememberScrollState())"))
        assertTrue(source.contains("enabled = option.enabled && !state.submitting"))
        // Hosts often ask only "Run build?"; the command, folder, reason and permissions are in summary and details.
        val question = body.indexOf("Text(request.questionText)")
        val summary = body.indexOf("request.distinctSummaryText")
        val details = body.indexOf("request.detailsText")
        assertTrue(question in 0 until summary)
        assertTrue(summary < details)
        assertTrue(source.contains("SelectionContainer"))
        assertTrue(source.contains("semantics { heading() }"))
        // A request without choices explains why only "稍后处理" is left.
        assertTrue(body.contains("if (request.decisions.isEmpty())"))
        assertTrue(body.contains("Text(RemoteNoActionsText)"))
        assertFalse(source.contains("按钮"))
    }

    @Test
    fun planDialogExplainsMissingActions() {
        val source = readSource("app", "src", "main", "java", "com", "mycodex", "mobile", "coding", "RemotePlanExecutionDialog.kt")

        assertTrue(source.contains("if (request.actions.isEmpty())"))
        assertTrue(source.contains("Text(RemoteNoActionsText)"))
    }

    private fun readSource(vararg parts: String): String {
        var directory: File? = File(System.getProperty("user.dir") ?: ".")
        while (directory != null) {
            val root = directory
            val candidate = parts.fold(root) { current, part -> File(current, part) }
            if (candidate.exists()) {
                return candidate.readText()
            }

            directory = root.parentFile
        }

        throw AssertionError("Could not locate source file: ${parts.joinToString(File.separator)}")
    }
}
