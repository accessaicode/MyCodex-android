package com.mycodex.mobile.cloud

import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.devices.DeviceIdentityException
import com.mycodex.mobile.devices.DeviceIdentitySource
import com.mycodex.mobile.devices.LocalDeviceIdentity
import com.mycodex.mobile.relay.MemorySharedPreferences
import com.mycodex.mobile.security.SecureRemoteCrypto
import com.mycodex.mobile.security.SecureRemoteProtocol
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.mycodex.mobile.NoticeFeed
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

@OptIn(ExperimentalCoroutinesApi::class)
class CloudDirectoryNetworkTest {
    @Test
    fun alipayPaymentAcceptsDirectAndWrappedLinksOnlyFromAlipay() {
        val link = "https://qr.alipay.com/test123?key=abc%2B123"
        assertEquals(link, alipayPaymentUrl(link))
        assertEquals(link, alipayPaymentUrl(JSONObject().put("code", link).put("redirectUrl", "").toString()))
        for (value in listOf(
            "", "{}", "{", """{"code":null}""", """{"code":"intent://other"}""",
            "http://qr.alipay.com/code", "https://qr.alipay.com/",
            "https://qr.alipay.com.other.test/pay", "https://qr.alipay.com@other.test/pay",
            "https://other.test@qr.alipay.com/pay", "javascript:alert(1)"
        )) assertNull(alipayPaymentUrl(value))
    }

    private val json = "application/json".toMediaType()
    private val phone = LocalDeviceIdentity("local-id", "Pixel", 1, publicKey(), publicKey())
    private val identity = FakeIdentity(phone)
    private val vault = MemoryVault(CloudSession("account", "phone-device", "token", "a@example.test",
        phone.signingPublicKey, phone.agreementPublicKey))
    private val sessions = CloudSessionStore(vault)
    private val calls = mutableListOf<String>()
    private var handler: (Request) -> Response = { error("unexpected ${it.method} ${it.url.encodedPath}") }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        calls += request.method + " " + request.url.encodedPath
        handler(request)
    }.build()
    private val pins = MemorySharedPreferences()
    private var now = 0L
    private var ready = true
    private var online = true
    private val directory = CloudDirectory("https://api.example.test", "production", sessions, pins,
        identity, http, pause = { now += it }, clock = { now })

    private val targetId = "11111111-2222-4333-8444-555555555555"
    private val computerId = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
    private var hostSigning = publicKey()
    private var hostAgreement = publicKey()
    private var bindingVersion = 1
    private var grant = "approved"
    private var listed = true

    private fun target() = JSONObject().put("id", targetId).put("hostDeviceId", computerId).put("computerName", "Office")
        .put("name", "Windows").put("grant", grant).put("signingKey", hostSigning).put("agreementKey", hostAgreement)
        .put("protocolVersion", 2).put("bindingVersion", bindingVersion)

    private fun targetsAndTickets(request: Request): Response = when (request.method + " " + request.url.encodedPath) {
        "GET /v2/targets" -> ok(JSONObject().put("targets", JSONArray().apply { if (listed) put(target()) }))
        "GET /v2/peers" -> ok(JSONObject().put("peers", JSONArray().put(JSONObject().put("state", "approved").put("requestId", "").put("online", online)
            .put("device", JSONObject().put("id", computerId).put("name", "Office").put("signingKey", hostSigning).put("agreementKey", hostAgreement)))))
        "POST /v2/targets/$targetId/open" -> ok(JSONObject().put("ready", ready))
        "POST /v2/relay/tickets" -> ok(JSONObject().put("relayUrl", "wss://relay.example.test/v2/ws").put("ticket", "single-use"))
        else -> error("unexpected ${request.url}")
    }

    @Test fun aUsedTrialIsNotOffered() = runTest {
        fun plans(trial: Boolean) = ok("""{"plans":[
            {"code":"trial","name":"体验卡","priceFen":100,"priceYuan":"1.00","durationDays":3,"oncePerUser":true,"eligible":$trial},
            {"code":"month","name":"月卡","priceFen":990,"priceYuan":"9.90","durationDays":30}],"paymentEnabled":true}""")
        handler = { plans(true) }
        assertEquals(listOf("trial", "month"), directory.billingPlans().available.map { it.code })
        handler = { plans(false) }
        assertEquals(listOf("month"), directory.billingPlans().available.map { it.code })
    }

    private fun noticePage(events: IntRange, nextBefore: Int) = ok(JSONObject().put("nextBefore", nextBefore)
        .put("events", JSONArray(events.reversed().map { JSONObject().put("eventId", "e$it").put("targetId", targetId)
            .put("sessionId", "s").put("mode", "coding").put("kind", "completed") })))

    private fun reminders(newest: () -> Response): (Request) -> Response = { request ->
        if (request.url.encodedPath == "/v2/targets") targetsAndTickets(request)
        else when (request.url.queryParameter("before")) {
            null -> newest()
            "3" -> noticePage(1..2, 0)
            else -> error("unexpected ${request.url}")
        }
    }

    @Test fun aNewReminderKeepsTheOlderOnesAlreadyOnThePage() = runTest {
        val feed = NoticeFeed(directory)
        handler = reminders { noticePage(3..4, 3) }
        feed.refresh()
        assertEquals(3L, feed.next)
        feed.loadOlder()
        assertEquals(listOf("e4", "e3", "e2", "e1"), feed.notices.map { it.eventId })
        handler = reminders { noticePage(4..5, 4) }
        feed.refresh()
        assertEquals(listOf("e5", "e4", "e3", "e2", "e1"), feed.notices.map { it.eventId })
        assertEquals(0L, feed.next)
        // Cloud leaves out a target that is no longer shared, so its older reminders go as well.
        grant = "revoked"
        handler = reminders { noticePage(5..6, 5) }
        feed.refresh()
        assertEquals(listOf("e6", "e5"), feed.notices.map { it.eventId })
        assertEquals(5L, feed.next)
        grant = "approved"
        // So many are new that the two parts no longer meet: the list starts over instead of hiding the gap.
        handler = reminders { noticePage(8..9, 8) }
        feed.refresh()
        assertEquals(listOf("e9", "e8"), feed.notices.map { it.eventId })
        assertEquals(8L, feed.next)
        handler = { throw IOException("offline") }
        feed.refresh()
        assertTrue(feed.error.isNotEmpty())
        assertEquals(2, feed.notices.size)
    }

    @Test fun aCancelledReadOfTheRemindersDoesNotSwallowTheNext() = runTest {
        val feed = NoticeFeed(directory)
        val started = CompletableDeferred<Unit>()
        val answer = CountDownLatch(1)
        handler = reminders { started.complete(Unit); answer.await(); noticePage(1..1, 0) }
        val first = launch { feed.refresh() }
        started.await()
        first.cancel()
        handler = reminders { noticePage(1..2, 0) }
        val second = launch { feed.refresh() }
        runCurrent()
        answer.countDown()
        second.join()
        assertEquals(listOf("e2", "e1"), feed.notices.map { it.eventId })
        assertFalse(feed.loading)
    }

    @Test fun aPaymentIsAskedForUntilItIsSettledAndOnceMoreAtTheEnd() = runTest {
        val end = 15 * 60_000L
        val asked = mutableListOf<Long>()
        suspend fun await(status: () -> String): String? {
            asked.clear()
            return awaitPayment(end, { testScheduler.currentTime }) { asked += testScheduler.currentTime; status() }
        }
        assertEquals("paid", await { if (asked.size < 3) "pending" else "paid" })
        assertEquals(listOf(5_000L, 8_000L, 11_000L), asked)
        assertNull(await { throw IOException("offline") })
        assertEquals(end, asked.last())
        assertEquals(setOf(3_000L), asked.filter { it < 120_000 }.zipWithNext { a, b -> b - a }.toSet())
        assertEquals(setOf(5_000L), asked.filter { it in 125_000 until end }.zipWithNext { a, b -> b - a }.toSet())
        // Back in the app long after the order expired.
        testScheduler.advanceTimeBy(end)
        assertEquals("paid", await { "paid" })
        assertNull(await { "pending" })
        assertEquals(1, asked.size)
    }

    private suspend fun selected(): DeviceBinding {
        handler = ::targetsAndTickets
        val binding = requireNotNull(directory.select(directory.targets().single()))
        calls.clear()
        directory.allowWake(targetId)
        return binding
    }

    @Test fun membershipDenialIsSpecificAndNewerPlanStateClearsIt() = runTest {
        val peer = CloudPeer(computerId, "PC", "incoming", "request", hostSigning, hostAgreement, true, false)
        handler = { ok("""{"email":"a@example.test","membership":{"active":false,"expiresAt":null,"enforcementEnabled":true}}""") }
        directory.accountInfo()
        assertTrue(sessions.membershipNotice.value!!.contains("未开通"))
        handler = { ok("""{"email":"a@example.test","membership":{"active":false,"expiresAt":"2026-01-01T00:00:00Z","enforcementEnabled":true}}""") }
        directory.accountInfo()
        handler = { ok("""{"error":"membership_required"}""").newBuilder().code(403).build() }
        try {
            directory.pair(peer, "accept")
            fail("membership denial expected")
        } catch (error: CloudError) {
            assertTrue(error.userMessage().contains("已到期"))
            assertEquals(sessions.membershipNotice.value, error.userMessage())
        }
        val old = sessions.membership.value
        handler = { ok("""{"membership":{"active":true,"enforcementEnabled":true}}""") }
        directory.billingPlans()
        sessions.updateMembership("token", 2, old)
        assertNull(sessions.membershipNotice.value)
        assertTrue(sessions.membership.value!!.active)
        sessions.clear()
        sessions.updateMembership("token", 5, old)
        assertNull(sessions.membership.value)
        assertNull(sessions.membershipNotice.value)
    }

    @Test fun lateAccountInfoCanExplainButCannotUndoMembershipDenial() {
        val expired = CloudMembership("free", false, "2026-01-01T00:00:00Z", false, true)
        sessions.updateMembership("token", 3, null)
        sessions.updateMembership("token", 2, expired.copy(active = true))
        assertTrue(sessions.membershipNotice.value!!.contains("云端会员"))
        sessions.updateMembership("token", 1, expired)
        assertTrue(sessions.membershipNotice.value!!.contains("已到期"))
        sessions.updateMembership("token", 4, expired.copy(active = true))
        sessions.updateMembership("token", 3, null)
        assertNull(sessions.membershipNotice.value)
    }

    @Test fun onlyMembershipDenialPausesReconnectAndDisabledEnforcementReleasesIt() = runTest {
        val saved = selected()
        handler = { ok("""{"error":"forbidden"}""").newBuilder().code(403).build() }
        assertCloudError(403, "forbidden") { directory.socketRequest(saved) }
        assertNull(sessions.membershipNotice.value)
        handler = { ok("""{"error":"membership_required"}""").newBuilder().code(403).build() }
        assertCloudError(403, "membership_required") { directory.socketRequest(saved) }
        assertTrue(sessions.membershipNotice.value!!.contains("云端会员"))
        handler = { ok("""{"email":"a@example.test","membership":{"active":false,"enforcementEnabled":false}}""") }
        directory.accountInfo()
        assertNull(sessions.membershipNotice.value)
    }

    @Test fun socketRequestCarriesTheBindingVersionCloudReportsNow() = runTest {
        val saved = selected()
        assertEquals(1, saved.bindingVersion)
        bindingVersion = 3 // The computer approved this phone again after a revocation.

        val socket = directory.socketRequest(saved)

        assertEquals(saved.copy(bindingVersion = 3), socket.binding)
        assertEquals(listOf("GET /v2/targets", "POST /v2/targets/$targetId/open", "POST /v2/relay/tickets"), calls)
        assertEquals("relay.example.test", socket.request.url.host)
        assertEquals("Bearer single-use", socket.request.header("Authorization"))
    }

    @Test fun onlyAUserActionOpensMyCodexUntilTheConnectionExists() = runTest {
        val saved = selected()
        val open = "POST /v2/targets/$targetId/open"
        // Cloud may still call a target ready that has just closed, so a failed connection may ask again.
        repeat(2) {
            calls.clear()
            directory.socketRequest(saved)
            assertTrue(open in calls)
        }

        // The computer was reached, so a later retry must not open it again after the user closed it there.
        directory.connected(targetId)
        calls.clear()
        directory.socketRequest(saved)
        assertEquals(listOf("GET /v2/targets", "GET /v2/peers", "POST /v2/relay/tickets"), calls)

        directory.allowWake(targetId)
        directory.connected("another-target")
        assertTrue(directory.mayWake(targetId))
        now += 60_000
        calls.clear()
        directory.socketRequest(saved)
        assertFalse(open in calls)

        online = false
        calls.clear()
        assertCloudError(409, "host_offline") { directory.socketRequest(saved) }
        assertEquals(listOf("GET /v2/targets", "GET /v2/peers"), calls)
    }

    @Test fun choosingOneTargetDoesNotOpenAnother() = runTest {
        val saved = selected()
        directory.allowWake("another-target")
        directory.socketRequest(saved)
        assertFalse("POST /v2/targets/$targetId/open" in calls)

        // The user turns to another target while this one is still starting.
        ready = false
        directory.allowWake(targetId)
        val respond = handler
        handler = { request -> if (now == 5_000L) directory.allowWake("another-target"); respond(request) }
        assertCloudError(409, "host_starting") { directory.socketRequest(saved) }
        assertTrue(now <= 6_000)
        assertTrue(directory.mayWake("another-target"))
    }

    @Test fun choosingTheSameTargetAgainEndsTheEarlierWait() = runTest {
        val saved = selected()
        ready = false
        val respond = handler
        handler = { request -> if (now == 5_000L) directory.allowWake(targetId); respond(request) }
        assertCloudError(409, "host_starting") { directory.socketRequest(saved) }
        assertTrue(now <= 6_000)
        assertTrue("the newer choice keeps its own minute", directory.mayWake(targetId))

        // The same while the earlier connection still waits for its first answer.
        calls.clear()
        handler = { request -> if (request.url.encodedPath == "/v2/targets") directory.allowWake(targetId); respond(request) }
        assertCloudError(409, "host_starting") { directory.socketRequest(saved) }
        assertEquals(listOf("GET /v2/targets"), calls)
    }

    @Test fun wakingWaitsAMinuteAndShowsIt() = runTest {
        val saved = selected()
        ready = false
        val shown = mutableSetOf<String?>()
        val opened = mutableListOf<Long>()
        val respond = handler
        handler = { request ->
            shown += directory.waking.value
            if (request.url.encodedPath.endsWith("/open")) opened += now
            if (now == 40_000L) ready = true
            respond(request)
        }
        directory.socketRequest(saved)
        assertEquals(40_000L, now)
        assertTrue(targetId in shown)
        assertNull(directory.waking.value)

        ready = false
        now = 100_000
        opened.clear()
        directory.allowWake(targetId)
        assertCloudError(409, "host_starting") { directory.socketRequest(saved) }
        assertEquals(160_000L, now)
        assertEquals("no request may be sent once the minute is over", 159_000L, opened.last())
        assertNull(directory.waking.value)
        calls.clear()
        directory.socketRequest(saved)
        assertEquals(listOf("GET /v2/targets", "GET /v2/peers", "POST /v2/relay/tickets"), calls)
    }

    @Test fun socketRequestKeepsAnUnchangedBinding() = runTest {
        val saved = selected()
        assertSame(saved, directory.socketRequest(saved).binding)
    }

    @Test fun socketRequestStopsBeforeOpeningWhenTheGrantIsGone() = runTest {
        val saved = selected()
        listed = false
        assertCloudError(403, "target_unavailable") { directory.socketRequest(saved) }
        listed = true
        grant = "revoked"
        assertCloudError(403, "target_unavailable") { directory.socketRequest(saved) }
        assertEquals(listOf("GET /v2/targets", "GET /v2/targets"), calls)
    }

    @Test fun socketRequestRefusesRotatedHostKeys() = runTest {
        val saved = selected()
        hostAgreement = publicKey()
        assertCloudError(409, "target_key_changed") { directory.socketRequest(saved) }
        assertCloudError(409, "target_key_changed") { directory.socketRequest(saved.copy(hostSigningPublicKey = publicKey())) }
        assertEquals(listOf("GET /v2/targets"), calls)
    }

    @Test fun selectRejectsATargetWhoseSigningAndAgreementKeysAreTheSame() = runTest {
        handler = ::targetsAndTickets
        hostAgreement = hostSigning
        assertCloudError(0, "invalid_response") { directory.select(directory.targets().single()) }
    }

    @Test fun lostDeviceKeysEndTheSessionInsteadOfMixingIdentities() = runTest {
        val saved = selected()
        identity.current = null
        assertCloudError(401, "device_identity_reset") { directory.socketRequest(saved) }
        assertNull(vault.session)
        assertFalse(sessions.signedIn.value)
        // A reconnect only logs the error, so the sign-in page explains the sign-out.
        assertEquals("本机安全密钥已重置，请重新登录。", sessions.endedReason.value)
        sessions.consumeEndedReason("本机安全密钥已重置，请重新登录。")
        assertNull(sessions.endedReason.value)
        assertEquals(0, identity.created)
        assertTrue(calls.isEmpty())
    }

    @Test fun replacedDeviceKeysEndTheSession() = runTest {
        handler = ::targetsAndTickets
        identity.current = phone.copy(signingPublicKey = publicKey())
        assertCloudError(401, "device_identity_reset") { directory.select(directory.targets().single()) }
        assertNull(vault.session)
        assertEquals("本机安全密钥已重置，请重新登录。", CloudError(401, "device_identity_reset").userMessage())
    }

    @Test fun loginRegistersACleanNameAndRemembersTheRegisteredKeys() = runTest {
        identity.current = phone.copy(displayName = "a".repeat(63) + " phone")
        var sent: JSONObject? = null
        handler = { request ->
            sent = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            ok(JSONObject().put("accountId", "account-2").put("deviceId", "device-2").put("accessToken", "token-2"))
        }
        directory.login("challenge", "123456", "password", "b@example.test")
        assertEquals("a".repeat(63), sent!!.getString("name"))
        val session = requireNotNull(vault.session)
        assertEquals(phone.signingPublicKey, session.signingKey)
        assertEquals(phone.agreementPublicKey, session.agreementKey)
    }

    @Test fun deletingTheAccountForgetsItsPinsAndKeepsOtherAccounts() = runTest {
        selected()
        directory.rememberConnected("account", targetId)
        pins.edit().putString("production/other/phone-device/$targetId", "keys").putString("computer/other/$targetId", computerId).commit()
        assertTrue(pins.all.keys.any { it.contains("/account/") })
        handler = { request -> if (request.method == "DELETE" && request.url.encodedPath == "/v2/account") ok(JSONObject()) else error("unexpected") }

        directory.deleteAccount()

        assertEquals(setOf("production/other/phone-device/$targetId", "computer/other/$targetId"), pins.all.keys)
        assertNull(vault.session)
    }

    @Test fun logoutEndsTheLocalSessionWhenCloudIsUnreachable() = runTest {
        handler = { throw IOException("offline") }
        directory.logout()
        assertNull(vault.session)
        assertFalse(sessions.signedIn.value)
        assertEquals(listOf("POST /v2/auth/logout"), calls)
    }

    @Test fun logoutEndsTheLocalSessionWhenCloudFails() = runTest {
        handler = { status(it, 503) }
        directory.logout()
        assertNull(vault.session)
    }

    @Test fun logoutEndsAnUnreadableLocalSession() = runTest {
        vault.unreadable = true
        directory.logout()
        assertNull(vault.session)
        assertTrue(calls.isEmpty())
    }

    @Test fun oversizedOrInvalidReplyIsRefused() = runTest {
        handler = { ok("{\"targets\":[],\"padding\":\"" + "x".repeat(MaxCloudResponseBytes.toInt()) + "\"}") }
        assertCloudError(200, "invalid_response") { directory.targets() }
        handler = { ok("<html>") }
        assertCloudError(200, "invalid_response") { directory.targets() }
    }

    @Test fun boundedReaderChecksDeclaredAndActualSize() {
        val small = "{\"ok\":true}"
        assertTrue(readCloudJson(small.toResponseBody(json), 200, limit = 64).getBoolean("ok"))
        // A declared length over the limit is refused before reading.
        assertCloudErrorNow("invalid_response") { readCloudJson(Buffer().writeUtf8(small).asResponseBody(json, 1_000), 200, limit = 64) }
        // An unknown length is read only up to the limit.
        val large = Buffer().writeUtf8("{\"x\":\"" + "y".repeat(100) + "\"}")
        assertCloudErrorNow("invalid_response") { readCloudJson(large.asResponseBody(json, -1), 200, limit = 64) }
        assertEquals("云服务返回了无法识别的数据，请稍后重试。", CloudError(200, "invalid_response").userMessage())
    }

    private fun ok(body: JSONObject) = ok(body.toString())

    private fun ok(body: String) = Response.Builder().request(Request.Builder().url("https://api.example.test/").build())
        .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody(json)).build()

    private fun status(request: Request, code: Int) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(code).message("error").body("{\"error\":\"unavailable\"}".toResponseBody(json)).build()

    private suspend fun assertCloudError(status: Int, code: String, action: suspend () -> Unit) {
        try {
            action()
            fail("expected $code")
        } catch (error: CloudError) {
            assertEquals(code, error.code)
            assertEquals(status, error.status)
        }
    }

    private fun assertCloudErrorNow(code: String, action: () -> Unit) {
        try {
            action()
            fail("expected $code")
        } catch (error: CloudError) {
            assertEquals(code, error.code)
        }
    }

    private fun publicKey(): String = SecureRemoteProtocol.encodeBase64Url(SecureRemoteCrypto.encodeP256PublicKey(
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public,
    ))

    private class FakeIdentity(var current: LocalDeviceIdentity?) : DeviceIdentitySource {
        var created = 0
        override fun load(allowCreation: Boolean): LocalDeviceIdentity {
            current?.let { return it }
            if (!allowCreation) throw DeviceIdentityException(DeviceIdentityException.IDENTITY_MISSING)
            created++
            error("not needed")
        }
        override fun sign(transcript: ByteArray) = ByteArray(64)
    }

    private class MemoryVault(var session: CloudSession?) : CloudSessionVault {
        var unreadable = false
        override fun read(): CloudSession? = if (unreadable) throw IllegalStateException("locked") else session
        override fun write(session: CloudSession) { this.session = session }
        override fun delete() { session = null; unreadable = false }
    }
}
