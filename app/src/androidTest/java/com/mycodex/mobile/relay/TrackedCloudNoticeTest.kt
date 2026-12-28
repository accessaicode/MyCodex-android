package com.mycodex.mobile.relay

import android.app.NotificationManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.mycodex.mobile.MainActivity
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.coding.CodingRemoteMode
import com.mycodex.mobile.devices.ManagedDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TrackedCloudNoticeTest {
    @Test
    fun lockedPhoneReceivesCompletionFromApprovedWindowsHost() {
        val args = InstrumentationRegistry.getArguments()
        val session = args.getString("trackedSession").orEmpty()
        assumeTrue(session.matches(Regex("qa-locked-[0-9]+")))
        val target = requireNotNull(args.getString("trackedTarget"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MyCodexApplication
        check(app.packageName.endsWith(".dev"))
        ActivityScenario.launch(MainActivity::class.java).use {
            runBlocking {
                val listed = app.cloudDirectory.targets().single { it.id == target }
                check(listed.grant == "approved") { "The Windows target needs to approve this QA phone" }
                val binding = requireNotNull(app.cloudDirectory.select(listed))
                app.cloudDirectory.socketRequest(binding)
                val saved = ManagedDevice(binding, System.currentTimeMillis(), null)
                val connected = withTimeout(20_000) {
                    withContext(Dispatchers.Main) {
                        val ready = app.deviceSelection.state.first { !it.switching }
                        (ready.currentHostId == target && ready.connected) || app.selectDevice(saved) { }
                    }
                }
                assertTrue(app.deviceSelection.state.value.statusText, connected)
            }
            val generation = app.deviceSelection.state.value.generation
            RemoteTaskForegroundService.start(app, session, CodingRemoteMode.Coding, null, target, generation)
            try {
                val notifications = app.getSystemService(NotificationManager::class.java)
                val deadline = SystemClock.elapsedRealtime() + 90_000
                while (SystemClock.elapsedRealtime() < deadline) {
                    val notice = notifications.activeNotifications.firstOrNull { notification ->
                        notification.notification.channelId == "cloud_task_events_v2" &&
                            app.getSharedPreferences("v2_notice_links", 0).getString(notification.tag, null)
                                ?.let { org.json.JSONObject(it).getString("sessionId") == session } == true
                    }
                    if (notice != null) {
                        val screen = app.getSystemService(android.os.PowerManager::class.java)
                        assertTrue("The display must be asleep when the notification arrives", !screen.isInteractive)
                        return
                    }
                    SystemClock.sleep(200)
                }
                throw AssertionError("The connected Windows host did not deliver the tracked completion")
            } finally {
                RemoteTaskForegroundService.updateTracking(app, session, CodingRemoteMode.Coding, target, generation, stopped = true)
            }
        }
    }
}
