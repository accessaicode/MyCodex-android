package com.mycodex.mobile.account

import java.io.File
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserCenterFormattingTest {
    private val now = Instant.parse("2026-08-04T06:00:00Z")
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun passedResetAndExpiryTimesAreWordedOnce() {
        val lines = snapshot(
            buckets = listOf(UserCenterBucket("codex", "Codex", UserCenterWindow(40.0, 300, "2026-08-04T05:00:00Z"), null, null)),
            resetCredits = listOf(
                UserCenterResetCredit("available", "2026-08-01T02:00:00Z"),
                UserCenterResetCredit("available", "2026-08-05T02:30:00Z"),
            ),
        ).detailLines(now, zone)

        assertTrue(lines.contains("5小时剩余60%，8月4日13点，已到重置时间"))
        assertTrue(lines.contains("重置次数1：8月1日10点，已过期"))
        assertTrue(lines.contains("重置次数2：8月5日10点30分，20小时30分钟后过期"))
        assertFalse(lines.any { it.contains("已过期过期") || it.contains("已过期重置") })
    }

    @Test
    fun unreadableTimesStillNameTheEvent() {
        val lines = snapshot(
            buckets = listOf(UserCenterBucket("codex", "Codex", UserCenterWindow(0.0, 10_080, "not a time"), null, null)),
            resetCredits = listOf(UserCenterResetCredit("available", "later")),
        ).detailLines(now, zone)

        assertTrue(lines.contains("每周剩余100%，未知时间重置"))
        assertTrue(lines.contains("重置次数1：未知时间过期"))
    }

    @Test
    fun tokenCountsNeverRoundUpToTenThousandWan() {
        fun lifetime(tokens: Long) = snapshot(tokenUsage = UserCenterTokenUsage(tokens, null, null, null, emptyList()))
            .detailLines(now, zone)
            .single { it.startsWith("累计 token：") }
            .removePrefix("累计 token：")

        assertEquals("9,999", lifetime(9_999L))
        assertEquals("1万", lifetime(10_000L))
        assertEquals("9999.5万", lifetime(99_995_000L))
        assertEquals("9999.99万", lifetime(99_999_949L))
        // 9999.995万 rounds to 10000万; it is shown in the next unit instead.
        assertEquals("1亿", lifetime(99_999_950L))
        assertEquals("1亿", lifetime(99_999_999L))
        assertEquals("1亿", lifetime(100_000_000L))
        assertEquals("39.93亿", lifetime(3_993_200_000L))
    }

    @Test
    fun pageStartsLoadingSoItDoesNotAnnounceACompletedRefreshFirst() {
        val source = listOf(File("src/main/java/com/mycodex/mobile/account/UserCenter.kt"), File("app/src/main/java/com/mycodex/mobile/account/UserCenter.kt"))
            .first { it.isFile }
            .readText()

        assertTrue(source.contains("var loading by remember(deviceId) { mutableStateOf(true) }"))
    }

    private fun snapshot(
        buckets: List<UserCenterBucket> = emptyList(),
        resetCredits: List<UserCenterResetCredit> = emptyList(),
        tokenUsage: UserCenterTokenUsage? = null,
    ) = UserCenterSnapshot(
        available = true,
        email = "user@example.com",
        planType = "plus",
        resetCreditsAvailableCount = resetCredits.size,
        resetCredits = resetCredits,
        buckets = buckets,
        tokenUsage = tokenUsage,
    )
}
