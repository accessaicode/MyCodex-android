package com.mycodex.mobile.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodingMessagePresentationTest {
    @Test
    fun accessibilityTextIncludesFullLongMessageContent() {
        val longContent = (1..40).joinToString(separator = "") { "长消息第${it}段。" }
        val message = CodingMessage(
            id = "message-1",
            role = CodingMessageRole.Assistant,
            content = longContent,
            createdAt = null,
        )

        val text = message.accessibilityText()

        assertEquals("codex：$longContent", text)
        assertTrue(text.length > 120)
        assertTrue(text.endsWith("长消息第40段。"))
    }

    @Test
    fun conversationMessagesFoldLaterAndShowMoreThanToolAndSystemMessages() {
        fun message(role: CodingMessageRole, content: String) = CodingMessage("m", role, content, null)
        for (role in listOf(CodingMessageRole.User, CodingMessageRole.Assistant)) {
            assertFalse(message(role, "长".repeat(600)).isCollapsible())
            assertTrue(message(role, "长".repeat(601)).isCollapsible())
            assertFalse(message(role, "\n".repeat(15)).isCollapsible())
            assertTrue(message(role, "\n".repeat(16)).isCollapsible())
            assertEquals(12, message(role, "").collapsedMaxLines())
        }
        for (role in listOf(CodingMessageRole.System, CodingMessageRole.Tool, CodingMessageRole.Unknown)) {
            assertFalse(message(role, "长".repeat(120)).isCollapsible())
            assertTrue(message(role, "长".repeat(121)).isCollapsible())
            assertFalse(message(role, "\n".repeat(5)).isCollapsible())
            assertTrue(message(role, "\n".repeat(6)).isCollapsible())
            assertEquals(6, message(role, "").collapsedMaxLines())
        }
    }

    @Test
    fun visualToggleLabelReflectsExpandedState() {
        assertEquals("展开全文", messageExpansionLabel(expanded = false))
        assertEquals("收起", messageExpansionLabel(expanded = true))
    }

    @Test
    fun officeModeFeatureFlagsHideCodingOnlyActions() {
        assertFalse(CodingRemoteMode.Office.supportsWorkspaceOperations)
        assertFalse(CodingRemoteMode.Office.supportsThreadOperations)
        assertFalse(CodingRemoteMode.Office.supportsSubAgents)
        assertFalse(CodingRemoteMode.Office.supportsCompact)
    }
}
