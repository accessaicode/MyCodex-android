package com.mycodex.mobile.account

import com.mycodex.mobile.relay.RemoteCommandGateway
import com.mycodex.mobile.relay.RemoteCommandPayload
import com.mycodex.mobile.relay.RemoteEventPayload
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProviderUsageTest {
    @Test
    fun apiProviderShowsExactAmountsWithoutOfficialAccountPlaceholders() = runTest {
        val result = load(ready(JSONArray().put(JSONObject()
            .put("planName", "按量套餐").put("remaining", "0").put("used", "12.34567890123456789")
            .put("total", "12.34567890123456789").put("unit", "USD"))))
        assertNull(result.errorCode)
        assertEquals(listOf(
            "提供商：大肥鱼", "方案：按量套餐", "剩余额度：0 USD", "已用额度：12.34567890123456789 USD",
            "总额度：12.34567890123456789 USD", "更新时间：2026-12-07 20:30:00",
        ), result.snapshot!!.detailLines(zoneId = ZoneId.of("Asia/Shanghai")))
        assertEquals("刷新完成", result.snapshot.statusText())
    }

    @Test
    fun absentAmountsStayAbsentAndInvalidPlansDoNotShowTheirAmounts() = runTest {
        val snapshot = load(ready(JSONArray()
            .put(JSONObject().put("planName", "余额").put("remaining", "-1.25").put("unit", "CNY"))
            .put(JSONObject().put("planName", "过期套餐").put("isValid", false).put("remaining", "999"))
            .put(JSONObject().put("planName", "未提供数值")))).snapshot!!
        val lines = snapshot.detailLines()
        assertTrue(lines.contains("剩余额度：-1.25 CNY"))
        assertTrue(lines.contains("额度状态：不可用"))
        assertTrue(lines.contains("未提供额度数值。"))
        assertFalse(lines.any { it.contains("999") || it.startsWith("总额度") || it.startsWith("已用额度") })
    }

    @Test
    fun oldWindowsExplainsThatAnUpdateIsRequired() = runTest {
        val lines = load(null).snapshot!!.detailLines()
        assertEquals(listOf("Windows 端尚未支持三方额度，请先更新 Windows 版 MyCodex。"), lines)
    }

    @Test
    fun everyFailureHasAnActionableStatusInsteadOfSuccessfulRefresh() = runTest {
        for (status in listOf("backend_unsupported", "no_provider", "not_configured", "disabled",
            "provider_changed", "query_timeout", "query_failed")) {
            val snapshot = load(JSONObject().put("status", status)).snapshot!!
            assertNotEquals("刷新完成", snapshot.statusText())
            assertEquals(listOf(snapshot.statusText()), snapshot.detailLines())
        }
    }

    @Test
    fun malformedOrUnboundedResponsesAreRejected() = runTest {
        for (bad in listOf("NaN", "1E999999", "123456789012345678901234567890", "not-a-number")) {
            assertEquals("account_not_loaded", load(ready(JSONArray().put(JSONObject().put("remaining", bad)))).errorCode)
        }
        assertEquals("account_not_loaded", load(ready(JSONArray()).put("queriedAtUtc", "invalid")).errorCode)
        assertEquals("account_not_loaded", load(JSONObject().put("status", "unknown")).errorCode)
        assertEquals("account_not_loaded", load(ready(JSONArray(List(65) { JSONObject() }))).errorCode)
    }

    private fun ready(items: JSONArray) = JSONObject().put("status", "ready").put("providerName", "大肥鱼")
        .put("queriedAtUtc", "2026-12-07T12:30:00Z").put("items", items)

    private suspend fun load(provider: JSONObject?): UserCenterLoadResult {
        val gateway = object : RemoteCommandGateway {
            override suspend fun sendCommand(command: RemoteCommandPayload): RemoteEventPayload {
                assertEquals("host.account.get", command.commandType)
                assertTrue(command.payload.getBoolean("includeProviderUsage"))
                assertEquals(60_000L, command.timeoutMillis)
                assertTrue(command.keepConnectionOnTimeout)
                val payload = JSONObject().put("available", false).put("buckets", JSONArray())
                provider?.let { payload.put("providerUsage", it) }
                return RemoteEventPayload(command.requestId, null, "host.account.result", payload)
            }
        }
        return UserCenterRepository(gateway).load()
    }
}
