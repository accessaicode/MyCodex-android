package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionActivitiesTest {
    @Test fun formattedRepliesKeepCodeAndRawCopy() {
        val raw = "# **标题**\n> - [文档](https://example.org/a(b)) 和 `x_y`\n```sh\necho **x** | cat\n```\n|列|状态|\n|:---|---:|\n|a|*完成*|"
        val message = CodingMessage("m", CodingMessageRole.Assistant, raw, null)
        val visible = message.copy(content = ReadableMarkdown.display(message.content, true, true))
        assertEquals("标题\n文档 和 x_y\necho **x** | cat\n列，状态\na，完成", visible.content)
        assertTrue(visible.accessibilityText().endsWith(visible.content))
        assertEquals(raw, message.copyText())
        assertEquals(raw, ReadableMarkdown.display(raw, true, false))
        assertEquals(raw, ReadableMarkdown.display(raw, false, true))
        assertEquals("a_b_c | x * y", ReadableMarkdown.display("a_b_c | x * y", true, true))
        val code = "示例\n\n    # 注释\n    print(__name__)"
        assertEquals(code, ReadableMarkdown.display(code, true, true))
        val long = "**a ".repeat(16000)
        assertEquals(long, ReadableMarkdown.display(long, true, true))
        assertEquals("第二行", ReadableMarkdown.display("|---".repeat(4000) + "|\n第二行", true, true))
    }

    private fun command(id: String = "cmd") = JSONObject().put("id", id).put("kind", "command")
        .put("label", "build").put("status", "running").put("elapsedMs", 500L)
        .put("command", "build").put("directory", "/project").put("outputAvailable", true)
        .put("output", "中文🥇").put("cursor", "c1").put("reset", false).put("more", true).put("truncated", false)

    @Test fun pageCursorResetsAndStatusDoNotRepeatOutput() {
        val first = CommandActivity(command(), "cmd", null)
        val final = command().put("cursor", "c2").put("output", "error").put("more", false)
            .put("exitCode", 1).put("status", "failed")
        val statusOnly = command().put("output", "").put("status", "failed")
        val paused = CommandActivity(statusOnly, "cmd", first, loadMore = false)
        assertTrue(isTransientActivityError("request_timeout"))
        assertFalse(isTransientActivityError("invalid_command"))
        assertTrue(paused.more)
        assertFalse(paused.row.running)
        assertEquals("c1", paused.cursor)
        val complete = CommandActivity(final, "cmd", paused)
        assertEquals("中文🥇error", complete.chunks.joinToString(""))
        assertEquals(listOf("中文🥇error"), complete.readingBlocks())
        assertTrue(complete.row.progress.contains("退出码 1"))
        assertThrows(IllegalArgumentException::class.java) { CommandActivity(final, "cmd", complete) }
        val reset = CommandActivity(final.put("reset", true), "cmd", complete)
        assertEquals(listOf("error"), reset.chunks)
        assertThrows(IllegalArgumentException::class.java) { CommandActivity(command("other"), "cmd", null) }
        assertThrows(ActivityError::class.java) { CommandActivity(command().put("output", "x".repeat(4097)), "cmd", null) }
    }

    @Test fun readingBlockBoundaryDoesNotAddAnEmptyLine() {
        val part = "x".repeat(4096)
        val first = CommandActivity(command().put("output", part), "cmd", null)
        val second = CommandActivity(command().put("output", part).put("cursor", "c2"), "cmd", first)
        val last = CommandActivity(command().put("output", "\n下一行").put("cursor", "c3").put("more", false), "cmd", second)
        assertEquals(listOf(part + part, "下一行"), last.readingBlocks())
    }

    @Test fun activitiesUseModeSessionAndCapability() = runTest {
        for (mode in listOf(CodingRemoteMode.Coding, CodingRemoteMode.Office)) {
            var probe = 0
            var supported = true
            val payload = JSONObject().put("sessionId", "s").put("limited", false).put("historyUnavailable", false)
                .put("activities", JSONArray().put(command()))
            val gateway = object : RemoteCommandGateway {
                override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
                    if (command.commandType == "host.capabilities.get") {
                        probe++
                        val values = JSONArray()
                        if (supported) values.put("conversation.activities.v1")
                        return RemoteEventPayload(null, null, "host.capabilities.result", JSONObject().put("capabilities", values))
                    }
                    val detail = command.payload.has("activityId")
                    assertEquals(mode.command(if (detail) "session.activity.read" else "session.activities.list"), command.commandType)
                    assertEquals("s", command.payload.getString("sessionId"))
                    if (detail) assertEquals("c1", command.payload.getString("cursor"))
                    return RemoteEventPayload(null, null, command.commandType + ".result", payload)
                }
            }
            val repo = CodingRemoteRepository(gateway, mode = mode)
            assertEquals("cmd", SessionActivities(repo.activityResponse("s")).rows.single().id)
            repo.activityResponse("s", "cmd", "c1")
            assertEquals(1, probe)
            payload.getJSONArray("activities").put(command())
            assertThrows(IllegalArgumentException::class.java) { SessionActivities(payload) }
            payload.put("sessionId", "other")
            assertTrue(runCatching { repo.activityResponse("s") }.exceptionOrNull() is IllegalArgumentException)
            supported = false
            val error = runCatching { CodingRemoteRepository(gateway, mode = mode).activityResponse("s") }.exceptionOrNull()
            assertEquals("unsupported_command", (error as ActivityError).code)
        }
    }
}
