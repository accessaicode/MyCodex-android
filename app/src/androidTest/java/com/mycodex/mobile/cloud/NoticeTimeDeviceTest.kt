package com.mycodex.mobile.cloud

import java.time.Instant
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeTimeDeviceTest {
    @Test fun liveAndHistoryTimestampsWorkOnAndroidEight() {
        val now = Instant.parse("2026-12-19T09:36:54Z")
        for (timestamp in listOf("2026-12-19T17:36:53.324+08:00", "2026-12-19T09:36:53.324Z")) {
            assertTrue(CloudNotice("id", "target", "session", "coding", "completed", timestamp).fresh(now))
        }
    }
}
