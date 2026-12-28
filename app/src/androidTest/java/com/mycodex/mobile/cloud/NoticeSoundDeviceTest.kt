package com.mycodex.mobile.cloud

import android.app.Notification
import android.app.NotificationManager
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.mycodex.mobile.MyCodexApplication
import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.relay.RemoteEventPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class NoticeSoundDeviceTest {
    @Test fun completionMergesWithPreviewBeforeTheFirstAlert() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<MyCodexApplication>()
        val manager = app.getSystemService(NotificationManager::class.java)
        assumeTrue(app.packageName.endsWith(".dev") && manager.areNotificationsEnabled())
        val prefix = "qa_sound_${UUID.randomUUID()}_"
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
        }
        val session = CloudSessionStore(object : CloudSessionVault {
            override fun read() = CloudSession("account", "phone", "fixture")
            override fun write(session: CloudSession) = error("unexpected save")
            override fun delete() = error("unexpected sign-out")
        })
        val replies = LinkedBlockingQueue<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body((replies.poll(10, TimeUnit.SECONDS) ?: "{}").toResponseBody()).build()
        }.build()
        val directory = CloudDirectory("https://example.test", "production", session, context.getSharedPreferences("pins", 0), app.deviceIdentityStore, http)
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val notices = CloudNotices(context, directory, scope)
        assumeTrue(notices.channelEnabled())
        val binding = DeviceBinding("", "", "", null, "account", "target", null, "phone", "", "", "", "", 1, 1, 3)
        val event = RemoteEventPayload(null, UUID.randomUUID().toString(), "coding.message.completed", JSONObject().put("sessionId", "session"))
        val links = context.getSharedPreferences("v2_notice_links", 0)
        fun current() = manager.activeNotifications.filter { it.id == 1 && it.tag in links.all }.map { it.notification }
        fun snapshot(events: String) = """{"cursor":"ok","snapshot":{"bindings":{"target":3},"invites":[],"events":[$events]}}"""
        try {
            withContext(Dispatchers.Main) {
                replies.add(snapshot(""))
                notices.setMonitoring(true)
                withTimeout(5000) { notices.revision.first { it > 0 } }
                val interactive = app.getSystemService(android.os.PowerManager::class.java).isInteractive &&
                    !app.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
                // A preview arrived 13 ms after the original alert on the affected phone.
                assertFalse(notices.onRelay(binding, event))
                delay(13)
                val id = event.notice("target", 3)!!.eventId
                replies.add(snapshot("""{"eventId":"$id","targetId":"target","sessionId":"session","mode":"coding","kind":"completed","occurredAt":"${Instant.now()}","text":"preview"}"""))
                withTimeout(5000) { notices.revision.first { it > 1 } }
                withTimeout(5000) { while (current().isEmpty()) delay(50) }
                delay(600) // Let the relay fallback run if the preview failed to cancel it.
                val alert = current().single()
                assertEquals(CloudNotices.CHANNEL, alert.channelId)
                assertEquals(0, alert.flags and Notification.FLAG_ONLY_ALERT_ONCE)
                assertEquals(interactive, alert.extras.getString(Notification.EXTRA_TEXT) == "preview")
                val handled = !app.notificationSounds.currentSettings().turnCompletedEnabled ||
                    app.notificationSounds.usesAppSound(CloudNotices.CHANNEL)
                assertEquals(if (handled) Notification.GROUP_ALERT_SUMMARY else Notification.GROUP_ALERT_CHILDREN, alert.groupAlertBehavior)
            }
        } finally {
            scope.cancel()
            replies.offer("{}")
            for (key in links.all.keys) manager.cancel(key, 1)
            for (name in listOf("v2_notice_state", "v2_notice_links", "pins")) app.deleteSharedPreferences(prefix + name)
        }
        Unit
    }
}
