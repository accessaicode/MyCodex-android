package com.mycodex.mobile.cloud

import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.mycodex.mobile.MyCodexApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Test

class NoticePreferencesDeviceTest {
    @Test fun settingsDefaultOnAndExplicitChoicesSurviveLogoutAndRestart() {
        val app = ApplicationProvider.getApplicationContext<MyCodexApplication>()
        app.cloudDirectory.sessions.clearIfCurrent("local-ui-fixture")
        assumeFalse(app.cloudDirectory.signedIn.value)
        val prefix = "qa_notice_${java.util.UUID.randomUUID()}_"
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(prefix + name, mode)
        }
        val scope = CoroutineScope(Dispatchers.Main)
        fun load() = CloudNotices(context, app.cloudDirectory, scope)
        try {
            val first = load()
            assertTrue(first.background.value)
            assertTrue(first.previews.value)
            assertFalse(first.listening.value)
            first.setBackground(false)
            assertTrue(first.previews.value)
            first.setPreview(false)
            first.logout()
            val second = load()
            assertFalse(second.background.value)
            assertFalse(second.previews.value)
            second.setBackground(true)
            assertTrue(second.background.value)
            assertFalse(second.previews.value)
            assertFalse(second.listening.value)
        } finally {
            scope.cancel()
            for (name in listOf("v2_notice_state", "v2_notice_links")) {
                // Drain queued apply() writes before removing the test's preferences.
                context.getSharedPreferences(name, 0).edit(commit = true) { clear() }
                app.deleteSharedPreferences(prefix + name)
            }
        }
    }
}
