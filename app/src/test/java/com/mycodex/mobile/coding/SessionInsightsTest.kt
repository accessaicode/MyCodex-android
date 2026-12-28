package com.mycodex.mobile.coding

import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionInsightsTest {
    @Test fun statisticsPreserveMissingValuesAndLargeExactCounts() {
        assertTrue(parseSessionInsights(payload().put("title", "a".repeat(5000))).lines.first().length < 4200)
        val data = parseSessionInsights(payload().put("totalTokens", 9007199254740993L).put("cachedInputTokens", 0))
        assertTrue(data.lines.any { it.contains("9,007,199,254,740,993") || it.filter(Char::isDigit) == "9007199254740993" })
        assertTrue(data.lines.contains("缓存输入 Token：0"))
        assertTrue(data.lines.contains("上下文窗口：暂无数据"))
        assertNull(data.goal)
    }

    @Test fun budgetsMatchDesktopUnitsWithoutFloatingPointRounding() {
        assertNull(parseGoalBudget(" "))
        assertEquals(5000L, parseGoalBudget("0.5"))
        assertEquals(2L, parseGoalBudget("0.00011"))
        assertEquals(10000000L, parseGoalBudget("1000"))
        assertEquals("0.5", formatGoalBudget(5000))
        listOf("-1", "0", "1000.1", "NaN", "Infinity", "1e-999999999", "12345678901234567890123456789012345").forEach {
            assertThrows(IllegalArgumentException::class.java) { parseGoalBudget(it) }
        }
    }

    @Test fun codingAndOfficeUseDurableWritesAndVerificationIsReadOnly() = runTest {
        for (mode in CodingRemoteMode.entries) {
            val commands = mutableListOf<RemoteCommandPayload>()
            val repository = SessionInsightsRepository(object : RemoteCommandGateway {
                override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
                    commands += command
                    return RemoteEventPayload(command.requestId, command.operationId, command.commandType + ".result", payload().put("goalSaved", true).put("started", false))
                }
            }, mode)
            val operation = repository.mutation("session-1", "none", false, "完成这个测试目标", 5000)
            val result = repository.execute(operation)
            repository.load("session-1", true)
            assertTrue(result.goalSaved)
            assertFalse(result.started)
            assertEquals("${mode.commandPrefix}.session.goal.set", commands.singleOrNull()?.commandType ?: commands[0].commandType)
            assertNull(commands[0].operationId)
            assertEquals(mode.command("session.goal.get"), commands[1].commandType)
            assertFalse(commands[1].payload.has("objective"))
            assertEquals(5000L, commands[0].payload.getLong("tokenBudget"))
        }
    }

    @Test fun legacyHostAndMismatchedSessionNeverReportSuccess() = runTest {
        val gateway = object : RemoteCommandGateway {
            var legacy = true
            override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload =
                if (legacy) RemoteEventPayload(null, null, "error", errorCode = "unsupported_command")
                else RemoteEventPayload(null, null, command.commandType + ".result", payload().put("sessionId", "different"))
        }
        val repository = SessionInsightsRepository(gateway, CodingRemoteMode.Office)
        assertEquals("unsupported_command", repository.load("session-1", true).error)
        gateway.legacy = false
        assertEquals("invalid_response", repository.load("session-1", false).error)
    }

    @Test fun invalidNumbersAndOversizedObjectivesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { parseSessionInsights(payload().put("totalTokens", -1)) }
        assertThrows(IllegalArgumentException::class.java) { parseSessionInsights(payload().put("goal", JSONObject().put("objective", "x".repeat(4001)))) }
    }

    private fun payload() = JSONObject().put("sessionId", "session-1").put("title", "测试会话").put("goalVersion", "none")
}
