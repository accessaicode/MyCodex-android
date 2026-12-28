package com.mycodex.mobile.coding

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class CodingSessionDisplayTextTest {
    @Test
    fun displayTextMatchesWindowsStyleWithSubagentsAgeAndMainlineTitle() {
        val session = CodingSession(
            id = "session_a",
            workspaceId = "workspace_a",
            title = "MyCodex移动端远程模式开发",
            createdAt = "2026-06-07T08:00:00Z",
            updatedAt = "2026-06-07T10:00:00Z",
            branchKind = CodingSessionBranchKind.Mainline,
            subAgentCount = 2,
        )

        val text = session.displayText(
            nowEpochMillis = Instant.parse("2026-06-07T23:30:00Z").toEpochMilli(),
        )

        assertEquals("有 2 个子代理，15小时前，主线：MyCodex移动端远程模式开发", text)
    }

    @Test
    fun displayTextOmitsAgeWhenCreatedLessThanOneHourAgo() {
        val session = CodingSession(
            id = "session_a",
            workspaceId = "workspace_a",
            title = "Review changes",
            createdAt = "2026-06-07T23:00:00Z",
            updatedAt = "2026-06-07T23:10:00Z",
            branchKind = CodingSessionBranchKind.Review,
            subAgentCount = 0,
        )

        val text = session.displayText(
            nowEpochMillis = Instant.parse("2026-06-07T23:30:00Z").toEpochMilli(),
        )

        assertEquals("审核：Review changes", text)
    }

    @Test
    fun metadataTextUsesUpdateTimeAndKeepsTitleSeparate() {
        val session = CodingSession(
            id = "session_a",
            workspaceId = "workspace_a",
            title = "Long title",
            createdAt = "2026-06-07T08:00:00Z",
            updatedAt = "2026-06-07T22:00:00Z",
            branchKind = CodingSessionBranchKind.Fork,
            subAgentCount = 2,
        )

        assertEquals(
            "1小时前，分叉，2 个子代理",
            session.metadataText(Instant.parse("2026-06-07T23:30:00Z").toEpochMilli()),
        )
    }

    @Test
    fun metadataTextLeavesOutTheMainLineAndSaysHowRecentASessionIs() {
        val now = Instant.parse("2026-06-07T12:00:00Z")
        fun metadata(updatedAt: String?, createdAt: String? = null) = CodingSession(
            id = "s", workspaceId = "w", title = "t", createdAt = createdAt, updatedAt = updatedAt,
            branchKind = CodingSessionBranchKind.Mainline, subAgentCount = 0,
        ).metadataText(now.toEpochMilli())

        // A computer clock slightly ahead of the phone's is still "just now".
        assertEquals("刚刚", metadata("2026-06-07T12:03:00Z"))
        assertEquals("刚刚", metadata("2026-06-07T11:59:01Z"))
        assertEquals("1分钟前", metadata("2026-06-07T11:59:00Z"))
        assertEquals("59分钟前", metadata("2026-06-07T11:00:01Z"))
        assertEquals("1小时前", metadata("2026-06-07T11:00:00Z"))
        assertEquals("23小时前", metadata("2026-06-06T12:00:01Z"))
        assertEquals("1天前", metadata("2026-06-06T12:00:00Z"))
        assertEquals("2小时前", metadata(null, createdAt = "2026-06-07T10:00:00Z"))
        assertEquals("", metadata(null))
        assertEquals("", metadata("not a time"))
    }

    @Test
    fun rowsReadTheWaitingRequestRightAfterTheTitle() {
        val session = CodingSession("s", "w", "修复书签", null, null, CodingSessionBranchKind.Mainline)

        assertEquals("修复书签，待处理，刚刚", session.rowAccessibilityText("刚刚", pending = true))
        assertEquals("修复书签，刚刚", session.rowAccessibilityText("刚刚", pending = false))
        assertEquals("修复书签", session.rowAccessibilityText("", pending = false))
    }

    @Test
    fun sessionsAreGroupedByLocalCalendarDayInTheComputersOrder() {
        // 00:30 in Shanghai: yesterday evening is a different day although it is less than an hour ago.
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 6, 8, 0, 30, 0, 0, zone)
        fun session(id: String, time: ZonedDateTime?) =
            CodingSession(id, "w", id, null, time?.toInstant()?.toString(), CodingSessionBranchKind.Mainline)
        val sessions = listOf(
            session("none", null),
            session("yesterday", now.minusMinutes(31)),
            session("today-b", now.minusMinutes(20)),
            session("six-days", now.minusDays(6)),
            session("today-a", now.minusMinutes(5)),
            session("seven-days", now.minusDays(7)),
            session("ahead", now.plusDays(1)),
            session("two-days", now.minusDays(2)),
        )

        val groups = groupSessionsByDate(sessions, now.toInstant().toEpochMilli(), zone)

        assertEquals(listOf("今天", "昨天", "最近 7 天", "更早"), groups.map { it.first.title })
        assertEquals(
            listOf(listOf("today-b", "today-a", "ahead"), listOf("yesterday"), listOf("six-days", "two-days"), listOf("none", "seven-days")),
            groups.map { group -> group.second.map { it.id } },
        )
        assertEquals(emptyList<Any>(), groupSessionsByDate(emptyList(), now.toInstant().toEpochMilli(), zone))
    }

    @Test
    fun searchMatchesTitlesIgnoringCaseAndSurroundingSpace() {
        val sessions = listOf("Fix Login", "修复登录", "login 页面")
            .map { CodingSession(it, "w", it, null, null, CodingSessionBranchKind.Mainline) }

        assertEquals(listOf("Fix Login", "login 页面"), sessions.matchingTitle("  LOGIN ").map { it.title })
        assertEquals(sessions, sessions.matchingTitle("   "))
        assertEquals(emptyList<CodingSession>(), sessions.matchingTitle("没有"))
    }

    @Test
    fun subAgentDisplayTextPrefersSubAgentNameAndRole() {
        val session = CodingSession(
            id = "subagent_a",
            workspaceId = "workspace_a",
            title = "History session",
            createdAt = "2026-06-07T08:00:00Z",
            updatedAt = "2026-06-07T09:00:00Z",
            branchKind = CodingSessionBranchKind.Mainline,
            subAgentName = "Ampere",
            subAgentRole = "reviewer",
        )

        assertEquals("Ampere，reviewer，主线：History session", session.subAgentDisplayText())
    }

    @Test
    fun reasoningEffortDisplayNameUsesSuperHighForXHigh() {
        assertEquals("超高", reasoningEffortDisplayName("xhigh"))
    }
}
