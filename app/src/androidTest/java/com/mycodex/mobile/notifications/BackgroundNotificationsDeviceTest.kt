package com.mycodex.mobile.notifications

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.app.UiAutomation
import android.view.accessibility.AccessibilityEvent
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.mycodex.mobile.relay.RemoteEventPayload
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class BackgroundNotificationsDeviceTest {
    private lateinit var context: Context
    private lateinit var notifications: BackgroundNotifications
    private lateinit var manager: NotificationManager

    @Before fun prepare() {
        val application = ApplicationProvider.getApplicationContext<Context>()
        context = object : ContextWrapper(application) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("notification_device_test_$name", mode)
        }
        check(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            "Device checks require a debug build"
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val descriptor = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                .executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }
        context.getSharedPreferences("background_notifications", Context.MODE_PRIVATE).edit().clear().commit()
        notifications = BackgroundNotifications(context)
        manager = context.getSystemService(NotificationManager::class.java)
        clearTestNotifications()
        assertTrue(notifications.save(BackgroundNotificationSettings(enabled = true)))
        assertTrue(notifications.allowed())
    }

    @After fun clean() {
        clearTestNotifications()
        context.deleteSharedPreferences("notification_device_test_background_notifications")
    }

    private fun request() = RemoteEventPayload("request-test", "turn-test", "tool.input.requested", JSONObject()
        .put("sessionId", "session-test").put("requestId", "request-test")
        .put("title", "PRIVATE TITLE").put("questions", "PRIVATE QUESTION").put("detailsText", "PRIVATE CODE"))

    @Test fun fixedContentReplaySuppressionAndResolutionUseRealNotificationManager() {
        notifications.handle(request(), "test-host", foreground = false)
        val shown = awaitNotifications(1).single()
        assertEquals("需要你的回答", shown.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNull(shown.notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertFalse(shown.notification.extras.toString().contains("PRIVATE"))
        assertNotNull(shown.notification.contentIntent)

        manager.cancel(shown.tag, shown.id)
        awaitNotifications(0)
        notifications.handle(request(), "test-host", foreground = false)
        assertTrue(manager.activeNotifications.none { it.tag == shown.tag })

        val second = request().copy(payload = JSONObject().put("sessionId", "session-test").put("requestId", "second"))
        notifications.handle(second, "test-host", foreground = false)
        assertEquals(1, awaitNotifications(1).size)
        notifications.handle(second.copy(eventType = "tool.input.completed"), "test-host", foreground = false)
        assertTrue(awaitNotifications(0).isEmpty())
    }

    @Test fun foregroundAndSessionScopeDoNotProduceUnwantedNotifications() {
        notifications.handle(request(), "test-host", foreground = true)
        assertTrue(testNotifications().isEmpty())
        notifications.save(BackgroundNotificationSettings(enabled = true, allSessions = false))
        notifications.selectSessions("test-host", "different-session", null)
        notifications.handle(request().copy(requestId = "other", payload = JSONObject().put("sessionId", "session-test").put("requestId", "other")), "test-host", foreground = false)
        assertTrue(testNotifications().isEmpty())
    }

    @Test fun requestsAndCompletionsSupportHeadsUpVibrationAndSafeLockscreenLabels() {
        notifications.handle(request(), "test-host", foreground = false)
        notifications.handle(RemoteEventPayload(null, "complete-test", "coding.message.completed", JSONObject()
            .put("sessionId", "session-test").put("turnId", "complete-test").put("content", "PRIVATE RESULT")),
            "test-host", foreground = false)
        val shown = awaitNotifications(2)
        assertEquals(2, shown.size)
        assertEquals(setOf("需要你的回答", "任务已完成"), shown.map {
            it.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        }.toSet())
        shown.forEach {
            val channel = manager.getNotificationChannel(it.notification.channelId)
            assertTrue("${channel.id} needs heads-up importance", channel.importance >= NotificationManager.IMPORTANCE_HIGH)
            assertTrue("${channel.id} needs vibration", channel.shouldVibrate())
            assertEquals(Notification.VISIBILITY_PUBLIC, it.notification.visibility)
            assertFalse(it.notification.extras.toString().contains("PRIVATE"))
            assertNull(it.notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        }
    }

    @Test fun notificationEventProvidesReadableTextToAccessibilityServices() {
        val automation = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val event = automation.executeAndWaitForEvent(
            { notifications.handle(request(), "test-host", foreground = false) },
            { it.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED &&
                it.packageName?.toString() == context.packageName },
            5_000,
        )
        assertEquals(listOf("需要你的回答"), event.text.map(CharSequence::toString))
        assertEquals("需要你的回答", awaitNotifications(1).single().notification.tickerText.toString())
    }

    @Test fun goalTrackingSurvivesRecreationAndOnlyTerminalStatePostsOnce() {
        val active = RemoteEventPayload(null, "goal-active", "office.goal.updated", JSONObject()
            .put("sessionId", "session-test").put("goalStatus", "active").put("goalEventId", "goal-active"))
        notifications.handle(active, "test-host", foreground = false)
        assertEquals(1, BackgroundNotifications(context).pendingGoals("test-host").size)
        notifications.handle(RemoteEventPayload(null, "round", "office.message.completed", JSONObject()
            .put("sessionId", "session-test").put("turnId", "round").put("goalManaged", true)), "test-host", false)
        assertTrue(testNotifications().isEmpty())
        val terminal = RemoteEventPayload(null, "goal-terminal", "office.goal.updated", JSONObject()
            .put("sessionId", "session-test").put("goalStatus", "budgetlimited").put("goalEventId", "goal-terminal")
            .put("objective", "PRIVATE GOAL"))
        notifications.handle(terminal, "test-host", foreground = false)
        val shown = awaitNotifications(1).single()
        assertEquals("目标预算已用尽", shown.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertFalse(shown.notification.extras.toString().contains("PRIVATE"))
        assertNotNull(shown.notification.contentIntent)
        assertTrue(notifications.pendingGoals("test-host").isEmpty())
        manager.cancel(shown.tag, shown.id)
        awaitNotifications(0)
        BackgroundNotifications(context).handle(terminal, "test-host", foreground = false)
        assertTrue(testNotifications().isEmpty())
    }

    private fun testNotifications() = manager.activeNotifications.filter {
        it.notification.extras.getString("host_id") == "test-host"
    }

    private fun clearTestNotifications() {
        testNotifications().forEach { manager.cancel(it.tag, it.id) }
        awaitNotifications(0)
    }

    private fun awaitNotifications(count: Int): List<android.service.notification.StatusBarNotification> {
        val deadline = SystemClock.uptimeMillis() + 5_000
        var shown = testNotifications()
        while (shown.size != count && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(25)
            shown = testNotifications()
        }
        assertEquals("System notification publication did not settle", count, shown.size)
        return shown
    }
}
