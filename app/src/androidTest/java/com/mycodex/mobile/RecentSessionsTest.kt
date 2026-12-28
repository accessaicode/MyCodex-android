package com.mycodex.mobile

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentSessionsTest {
    @Test fun drawerIsLimitedToThreeWhileEachTargetsLastCodingAndOfficeSessionsRemainAvailable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("recent_sessions_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val recent = RecentSessions(prefs, "account")
            val coding = RecentSession("pc", "PC", "coding", "work", "Work", "same-id", "Code")
            val office = coding.copy(mode = "office", title = "Office")
            recent.record(coding)
            recent.record(office)
            for (i in 1..3) recent.record(coding.copy(target = "pc-$i", session = "session-$i"))
            assertEquals(listOf("pc-3", "pc-2", "pc-1"), recent.list().map { it.target })
            assertEquals(coding, recent.lastForTarget("pc", "coding"))
            assertEquals(office, recent.lastForTarget("pc"))
            assertEquals(office, recent.lastForTarget("pc", "office"))
            assertNull(RecentSessions(prefs, "other-account").lastForTarget("pc"))
            recent.record(coding)
            assertEquals(listOf(office, coding), recent.record(office).take(2))
            val rows = org.json.JSONArray(prefs.getString("account", "[]"))
            rows.put(org.json.JSONObject().put("target", "broken"))
            prefs.edit().putString("account", rows.toString()).putString("account/pc/office", "broken").commit()
            assertEquals(listOf(office, coding), recent.list().take(2))
            assertEquals(office, recent.lastForTarget("pc", "office"))
        } finally {
            context.deleteSharedPreferences("recent_sessions_test")
        }
    }

    @Test fun purgeForgetsOnlyTheDeletedAccount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("recent_sessions_purge_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val entry = RecentSession("pc", "PC", "coding", "work", "Work", "s1", "Code")
            val gone = RecentSessions(prefs, "gone")
            val kept = RecentSessions(prefs, "kept")
            gone.record(entry)
            kept.record(entry)
            gone.purge()
            assertEquals(emptyList<RecentSession>(), gone.list())
            assertNull(gone.lastForTarget("pc"))
            assertEquals(listOf(entry), kept.list())
            assertEquals(entry, kept.lastForTarget("pc", "coding"))
        } finally {
            context.deleteSharedPreferences("recent_sessions_purge_test")
        }
    }
}
