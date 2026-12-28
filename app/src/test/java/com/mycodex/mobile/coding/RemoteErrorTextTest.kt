package com.mycodex.mobile.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteErrorTextTest {
    @Test
    fun commonHostAndConnectionCodesReadAsChinese() {
        val expected = mapOf(
            "session_busy" to "会话正在处理其他请求，请稍后重试。",
            "write_lock_denied" to "另一台设备正在操作这台电脑，请稍后重试。",
            "request_timeout" to "电脑没有及时响应，请稍后重试。",
            "unavailable" to "目标尚未连接，请连接后重试。",
            "connection_unavailable" to "目标尚未连接，请连接后重试。",
            "connection_closed" to "与电脑的连接中断，请检查网络后重试。",
            "unsupported_command" to "Windows 端不支持此操作，请先更新 Windows 版 MyCodex。",
            "operation_not_available" to "Windows 端当前无法执行此操作。",
            "operation_failed" to "电脑执行失败，请稍后重试。",
            "session_not_found" to "找不到这个会话，可能已在电脑上删除。请刷新列表。",
            "message_content_changed" to "消息内容已更新，请重新加载。",
            "history_changed" to "会话记录已变化，请刷新会话。",
            "response_too_large" to "内容太多，手机无法一次加载。",
            "operation_outcome_unknown" to "电脑可能已经执行。请先刷新会话或待审批列表，确认结果。",
            "approval_not_completed" to "电脑没有完成此操作，请刷新后核对。",
            "messages_not_loaded" to "无法识别电脑返回的内容，请更新 MyCodex 后重试。",
        )
        for ((code, text) in expected) {
            assertEquals(code, text, remoteErrorText(code))
        }
    }

    @Test
    fun missingCodesAreUnknownAndUnknownCodesStayReportable() {
        assertEquals("未知错误。", remoteErrorText(null))
        assertEquals("未知错误。", remoteErrorText("unknown"))
        assertEquals("host_specific_code", remoteErrorText(" host_specific_code "))
    }

    @Test
    fun writeAndThreadFailuresUseTheSameText() {
        assertEquals("会话正在处理其他请求，请稍后重试。", remoteWriteErrorText("session_busy"))
        assertEquals("分叉失败：另一台设备正在操作这台电脑，请稍后重试。", threadOperationFailureText("分叉", "write_lock_denied"))
    }

    @Test
    fun copiedTruncatedMessagesSayTheyAreIncomplete() {
        val whole = CodingMessage("1", CodingMessageRole.User, "hello", null)
        val preview = CodingMessage("2", CodingMessageRole.Assistant, "long start", null, contentTruncated = true, contentVersion = "c1.x")

        assertEquals("hello", whole.copyText())
        assertEquals("long start\n$TruncatedMessageCopyNoticeText", preview.copyText())
        assertEquals("我: hello\n\ncodex: long start\n$TruncatedMessageCopyNoticeText", copyAllMessagesText(listOf(whole, preview)))
        assertTrue(preview.accessibilityText().endsWith(TruncatedMessageNoticeText))
        assertFalse(whole.accessibilityText().contains(TruncatedMessageNoticeText))
    }
}
