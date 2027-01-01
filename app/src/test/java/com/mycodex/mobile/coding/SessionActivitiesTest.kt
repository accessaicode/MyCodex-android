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

    @Test fun readableReplyKeepsEveryWord() {
        fun shown(source: String) = ReadableMarkdown.display(source, true, true)
        // Marks that are part of the text.
        for (text in listOf(
            "2**10 = 1024，2**20 = 1048576",
            "f(**kwargs) 改成 g(**kwargs)",
            "src/**/*.ts、**/*.js 和 lib/**/*.js",
            "*.swift、*.m，/tmp/*/a 和 /var/*/b",
            "__dirname、__filename，__init__.py 在 __pycache__/",
            "价格 ~~100~~ 80 元",
            "2*3*4，a * b，snake_case_name",
            "(x1-x2)**2 + (y1-y2)**2",
            "(a+b)**2 = a**2 + 2ab",
            "f(**opts) 和 {**a, 'x': 1}",
            "长*宽*高，变量_名_称",
        )) assertEquals(text, shown(text))
        // The first cell of a row is no heading, quote or list.
        assertEquals("# ， 耗时\n> 100 ms ， 慢\n- ， 无", shown("| # | 耗时 |\n|:-:|-:|\n| > 100 ms | 慢 |\n| - | 无 |"))
        assertEquals("**kwargs 和 见 src/**/*.ts：重要，文档，a`b",
            shown("- **`**kwargs`** 和 **见 `src/**/*.ts`**：***重要***，**[文档](https://example.org)**，``a`b``"))
        assertEquals("注意：用 iOS必须，Boldtext，使用 2**10 计算",
            shown("**注意：**用 iOS**必须**，**Bold**text，**使用 `2**10` 计算**"))
        assertEquals("2026 年 改了3个文件，1. 标题", shown("**2026 年** 改了**3**个文件，**1. 标题**"))
        assertEquals("名称\na|b ， c|d", shown("| 名称 |\n|---|\n| a\\|b | `c\\|d` |"))
        assertEquals("运行：\nnpm install\n然后重启", shown("运行：\n```npm install```\n然后重启"))
    }

    @Test fun readingBlocksSplitWindowsLines() {
        var page: CommandActivity? = null
        fun rows(vararg parts: String): List<String> {
            page = null
            parts.forEachIndexed { index, part ->
                page = CommandActivity(command().put("output", part).put("cursor", "c$index"), "cmd", page)
            }
            return page!!.readingBlocks()
        }
        assertEquals(listOf("一", "二"), rows("一\r\n", "二"))
        assertEquals(listOf("一", "二"), rows("一\r", "\n二"))
        assertEquals(listOf("一", "二"), rows("一\r\n", "\r\n", "二\r\n"))
        val part = "x".repeat(4096)
        assertEquals(listOf(part + part, "下一行"), rows(part, part, "\r\n下一行"))
        assertEquals(listOf(part + part, "下一行"), rows(part, part, "\n下一行"))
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
