package com.mycodex.mobile.cloud

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.mycodex.mobile.R
import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.devices.DeviceIdentityException
import com.mycodex.mobile.devices.DeviceIdentitySource
import com.mycodex.mobile.devices.LocalDeviceIdentity
import com.mycodex.mobile.diagnostics.MobileDiagnostics
import com.mycodex.mobile.relay.RelaySocketRequest
import com.mycodex.mobile.security.SecureRemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import com.mycodex.mobile.security.SecureRemoteCrypto
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class CloudTarget(val id: String, val computerId: String, val computer: String, val name: String, val grant: String,
                               val signingKey: String, val agreementKey: String, val protocolVersion: Int = 2, val bindingVersion: Int = 0,
                               val sameNameOnComputer: Boolean = false) {
    val displayName get() = if (sameNameOnComputer) "$name（${id.take(8)}）" else name
    val label get() = "$computer（${computerId.take(8)}） / $displayName"
}
internal fun List<CloudTarget>.distinguishNames(): List<CloudTarget> {
    val counts = groupingBy { it.computerId to it.name }.eachCount()
    return map { it.copy(sameNameOnComputer = counts.getValue(it.computerId to it.name) > 1) }
}

internal fun List<CloudTarget>.approvedFor(computerId: String) = filter { it.computerId == computerId && it.grant == "approved" }

internal fun List<CloudTarget>.preferred(lastTarget: String?) = singleOrNull() ?: find { it.id == lastTarget }

internal data class InvitationReview(val dismissed: ArrayList<String>, val active: CloudPeer?)

internal fun List<CloudPeer>.reviewInvitations(dismissed: List<String>, currentRequest: String?): InvitationReview {
    val incoming = filter { it.state == "incoming" && it.request.isNotEmpty() }.associateBy { it.request }
    val retained = dismissed.filterTo(arrayListOf(), incoming::containsKey)
    val available = incoming - retained.toSet()
    return InvitationReview(retained, currentRequest?.let(available::get) ?: available.values.firstOrNull())
}

internal data class CloudPeer(val id: String, val name: String, val state: String, val request: String,
                              val signingKey: String, val agreementKey: String, val online: Boolean, val hasLegacyAccess: Boolean) {
    val label get() = "$name（${id.take(8)}）"
    val limitedAccess get() = state == "legacy" || hasLegacyAccess
    val canRevoke get() = request.isNotEmpty() && state in setOf("approved", "incoming", "outgoing", "legacy")
    val revokeAction get() = when {
        state == "incoming" && limitedAccess -> "拒绝邀请并撤销原有目标权限"
        state == "outgoing" && limitedAccess -> "取消邀请并撤销原有目标权限"
        state == "incoming" -> "拒绝邀请"
        state == "outgoing" -> "取消邀请"
        state == "legacy" -> "撤销原有目标权限"
        else -> "解除配对"
    }
    companion object {
        fun read(row: JSONObject): CloudPeer {
            val device = row.getJSONObject("device")
            return CloudPeer(UUID.fromString(device.getString("id")).toString(), device.getString("name"),
                row.getString("state"), row.getString("requestId"), device.getString("signingKey"),
                device.getString("agreementKey"), row.getBoolean("online"), row.optBoolean("hasLegacyAccess"))
        }
    }
}
internal const val PhoneWakeHint = "如果希望以后从手机打开，请在电脑的“设备连接”中允许。"

private const val WakeTimeoutMillis = 60_000L

internal class CloudError(val status: Int, val code: String, private val notice: String? = null) : IllegalStateException(code) {
    fun userMessage(): String = when {
        code == "host_offline" -> "电脑已离线，请在电脑上打开 MyCodex。$PhoneWakeHint"
        code == "host_starting" -> "电脑没有在一分钟内打开这个目标。请稍后重试，或在电脑上查看 MyCodex 是否有窗口等待处理。"
        code == "target_key_changed" -> "电脑身份已变化。请在电脑上核对当前执行目标。"
        code == "device_identity_reset" -> "本机安全密钥已重置，请重新登录。"
        code == "invalid_response" -> "云服务返回了无法识别的数据，请稍后重试。"
        // Phone registration:
        // code == "account_exists" -> "该联系方式已注册，请登录。"
        code == "last_contact" -> "至少保留一种已绑定的联系方式。"
        code == "incorrect_password" -> "当前密码不正确。"
        code == "invalid_contact" -> "请输入有效的邮箱或中国大陆手机号。"
        code == "invalid_code" -> "验证码错误或已过期，请重新获取。"
        code == "contact_in_use" || code == "contact_already_bound" -> "该联系方式已被绑定，或当前账号已绑定同类联系方式。"
        code == "sms_unavailable" -> "短信服务暂不可用，请稍后重试。"
        code == "invalid_password" -> "请输入至少八个字符的密码。"
        code == "membership_required" -> notice ?: "配对或远程连接电脑需要有效的云端会员。请前往“我的 → MyCodex 账号”开通或续费。"
        code == "trial_payment_pending" -> "已有一笔待支付的体验卡订单，可能是在电脑上下的单。请在那里付款，或等 15 分钟订单过期后再试。"
        code == "trial_already_used" -> "该账号或已绑定联系方式已使用过 1 元体验资格。"
        code == "terms_required" -> "请先勾选同意虚拟服务不支持退款声明。"
        code == "payment_unavailable" -> "在线支付暂未就绪，请稍后再试。"
        code == "payment_method_unavailable" -> "该支付方式暂未开放，请稍后再试。"
        code == "payment_gateway_error" -> "下单失败，请稍后重试。"
        status == 401 -> "登录信息无效，请检查邮箱或手机号、密码及验证码后重试。"
        code == "recent_login_required" -> "请重新登录，在五分钟内再次确认注销账号。"
        status == 403 -> "当前操作未获授权。请在“我的电脑”查看配对状态，并确认电脑已开放这个目标。"
        status == 429 -> "请求过于频繁，请稍后再试。"
        code == "host_upgrade_required" -> "请先更新该电脑上的 MyCodex，再打开新版重试。"
        status == 426 -> "请先更新 MyCodex 手机版。"
        else -> "云服务请求失败（$status），请稍后重试。"
    }
}

internal data class SentEmailCode(val email: String, val challenge: String, val sentAt: Long, val account: String? = null) {
    fun resendSeconds(now: Long): Int = (60 - (now - sentAt).coerceAtLeast(0) / 1000L).coerceAtLeast(0).toInt()
    fun matches(address: String, owner: String?, now: Long): Boolean =
        account == owner && email.equals(address.trim(), ignoreCase = true) && now - sentAt in 0 until 600_000L
}

/** Cloud's `cleanName` accepts trimmed names without control characters of at most 96 code points. */
internal fun cleanDeviceName(value: String): String {
    val visible = value.filterNot(Char::isISOControl).trim()
    val limited = StringBuilder()
    var index = 0
    var codePoints = 0
    while (index < visible.length && codePoints < MaxDeviceNameCodePoints) {
        val codePoint = visible.codePointAt(index)
        val width = Character.charCount(codePoint)
        // A lone surrogate has no UTF-8 form; keep only complete code points.
        if (width == 2 || !Character.isSurrogate(visible[index])) {
            limited.appendCodePoint(codePoint)
            codePoints++
        }
        index += width
    }
    return limited.toString().trim().ifEmpty { "Android" }
}

private const val MaxDeviceNameCodePoints = 64

/** Cloud replies are small JSON objects; a larger or unreadable body is refused without buffering all of it. */
internal const val MaxCloudResponseBytes = 2L * 1024 * 1024

internal fun readCloudJson(body: ResponseBody, status: Int, limit: Long = MaxCloudResponseBytes): JSONObject {
    if (body.contentLength() > limit) throw CloudError(status, "invalid_response")
    val source = body.source()
    if (source.request(limit + 1)) throw CloudError(status, "invalid_response")
    val text = source.buffer.readUtf8()
    return try { JSONObject(text) } catch (_: org.json.JSONException) { throw CloudError(status, "invalid_response") }
}

internal class CloudDirectory(
    private val origin: String,
    private val environment: String,
    internal val sessions: CloudSessionStore,
    private val pins: SharedPreferences,
    private val identity: DeviceIdentitySource,
    httpClient: OkHttpClient = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build(),
    private val pause: suspend (Long) -> Unit = { delay(it) },
    // Counts deep sleep too, so that a minute stays a minute.
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
    constructor(context: Context, identity: DeviceIdentitySource) : this(
        context.getString(R.string.cloud_api_origin).trimEnd('/'),
        context.getString(R.string.cloud_environment),
        CloudSessionStore(context),
        context.getSharedPreferences("mycodex-cloud-target-pins", Context.MODE_PRIVATE),
        identity,
    )

    private class WakePermit(val host: String, val until: Long)

    @Volatile private var wakePermit: WakePermit? = null
    private val mutableWaking = MutableStateFlow<String?>(null)
    /** The target the computer is starting for this phone. */
    val waking = mutableWaking.asStateFlow()

    /**
     * Lets connections to [host] open MyCodex on the computer for a minute, until one succeeds. Call it only for
     * something the user did, such as opening the app or choosing a target: a later retry must not reopen what the user
     * has just closed at the computer, and restoring the previous target must not open that one.
     */
    @Synchronized fun allowWake(host: String) { wakePermit = WakePermit(host, clock() + WakeTimeoutMillis) }

    fun mayWake(host: String): Boolean = currentPermit(host) != null

    private fun currentPermit(host: String) = wakePermit?.takeIf { it.host == host && clock() < it.until }

    /** A secure connection exists. Cloud can report a target as ready for some seconds after it closed, so that is no proof. */
    @Synchronized fun connected(host: String) { if (wakePermit?.host == host) wakePermit = null }

    private val http = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private val liveHttp = http.newBuilder().readTimeout(22, TimeUnit.SECONDS)
        .callTimeout(24, TimeUnit.SECONDS).build()

    private fun checkUrl(value: String, socket: Boolean) {
        val uri = URI(value)
        val secure = if (socket) "wss" else "https"
        val local = if (socket) "ws" else "http"
        require(uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.fragment == null &&
            uri.rawPath.orEmpty() == (if (socket) "/v2/ws" else "") &&
            (uri.scheme == secure || environment == "development" && uri.scheme == local && uri.host == "127.0.0.1")) {
            "cloud_endpoint_unavailable"
        }
    }

    private val requestSequence = java.util.concurrent.atomic.AtomicLong()

    private fun call(path: String, body: JSONObject? = null, session: CloudSession? = null,
                     method: String = if (body == null) "GET" else "POST"): JSONObject {
        checkUrl(origin, false)
        val builder = Request.Builder().url(origin + path).header("MyCodex-Protocol", "2")
        builder.method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
        if (session != null) builder.header("Authorization", "Bearer " + session.token)
        val request = requestSequence.incrementAndGet()
        return http.newCall(builder.build()).execute().use {
            val result = readResponse(it, session, request)
            if (session != null && (path == "/v2/account" || path.startsWith("/v2/billing/"))) {
                CloudMembership.read(result.optJSONObject("membership"))?.let { membership ->
                    sessions.updateMembership(session.token, request, membership)
                }
            }
            result
        }
    }

    private fun readResponse(result: okhttp3.Response, session: CloudSession?, request: Long? = null): JSONObject {
        if (!result.isSuccessful) {
            val code = runCatching { JSONObject(result.peekBody(4096).string()).getString("error") }.getOrDefault("cloud_error")
            if (result.code == 401 && session != null) sessions.clearIfCurrent(session.token)
            if (code == "membership_required" && session != null && request != null) {
                throw CloudError(result.code, code, sessions.updateMembership(session.token, request, null))
            }
            throw CloudError(result.code, code)
        }
        if (result.code == 204) return JSONObject()
        return readCloudJson(result.body ?: throw CloudError(result.code, "invalid_response"), result.code)
    }

    suspend fun liveNotices(cursor: String, preview: Boolean): JSONObject = withContext(Dispatchers.IO) {
        val session = current()
        checkUrl(origin, false)
        val url = requireNotNull((origin + "/v2/notifications/live").toHttpUrlOrNull()).newBuilder()
            .addQueryParameter("cursor", cursor).apply { if (preview) addQueryParameter("preview", "1") }.build()
        val request = Request.Builder().url(url).header("MyCodex-Protocol", "2")
            .header("Authorization", "Bearer " + session.token).build()
        val call = liveHttp.newCall(request)
        kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = continuation.resumeWith(Result.failure(e))
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    continuation.resumeWith(runCatching { response.use { readResponse(it, session) } })
                }
            })
        }
    }

    val signedIn = sessions.signedIn
    private fun current() = sessions.read() ?: throw CloudError(401, "sign_in_required")

    private val sentCodes = mutableMapOf<String, SentEmailCode>()

    fun sentCode(email: String, purpose: String, account: String?): SentEmailCode? = synchronized(sentCodes) {
        val owner = if (purpose.startsWith("bind")) account else null
        sentCodes[purpose]?.takeIf { it.matches(email, owner, android.os.SystemClock.elapsedRealtime()) }
    }

    suspend fun requestCode(email: String, purpose: String): String = withContext(Dispatchers.IO) {
        val binding = purpose == "bindEmail" || purpose == "bindPhone"
        val session = if (binding) current() else null
        val data = JSONObject().put("identifier",email.trim())
        val response = if (binding) call("/v2/account/contacts/request",data,session)
                       else call("/v2/auth/request",data.put("purpose",purpose))
        val id = response.getString("challengeId")
        check(id.isNotBlank())
        if (purpose != "login") synchronized(sentCodes) {
            sentCodes[purpose] = SentEmailCode(email.trim(), id, android.os.SystemClock.elapsedRealtime(), session?.accountId)
        }
        id
    }

    suspend fun login(challenge: String, code: String, password: String, email: String) = withContext(Dispatchers.IO) {
        val local = identity.load()
        val name = cleanDeviceName(local.displayName)
        val proof = listOf("mycodex-cloud-v2", "login", environment, challenge, name, "controller", "android",
            local.signingPublicKey, local.agreementPublicKey).joinToString("\n").toByteArray()
        val response = call("/v2/auth/verify", JSONObject().put("challengeId", challenge).put("code", code).put("password",password)
            .put("name", name).put("role", "controller").put("platform", "android")
            .put("signingKey", local.signingPublicKey).put("agreementKey", local.agreementPublicKey)
            .put("signature", SecureRemoteProtocol.encodeBase64Url(identity.sign(proof))))
        sessions.save(CloudSession(response.getString("accountId"), response.getString("deviceId"), response.getString("accessToken"), email,
            local.signingPublicKey, local.agreementPublicKey))
        synchronized(sentCodes) { sentCodes.clear() }
    }

    suspend fun accountInfo(): JSONObject = withContext(Dispatchers.IO) {
        val session = current()
        val info = call("/v2/account", session = session)
        val email = info.getString("email")
        val phone = info.optString("phone")
        if (session.email.isBlank() || !session.email.equals(email, ignoreCase = true) && session.email != phone) {
            sessions.updateIdentifierIfCurrent(session.token, email.ifBlank { phone })
        }
        info
    }

    suspend fun billingPlans(): BillingPlansSnapshot = withContext(Dispatchers.IO) {
        val raw = call("/v2/billing/plans", session = current())
        val planRows = raw.optJSONArray("plans")
        val plans = if (planRows == null) emptyList() else List(planRows.length()) { i ->
            val p = planRows.getJSONObject(i)
            BillingPlan(
                code = p.getString("code"),
                name = p.getString("name"),
                priceFen = p.getLong("priceFen"),
                priceYuan = p.getString("priceYuan"),
                durationDays = p.getInt("durationDays"),
                oncePerUser = p.optBoolean("oncePerUser"),
                eligible = p.optBoolean("eligible", true),
            )
        }
        BillingPlansSnapshot(
            plans = plans,
            membership = CloudMembership.read(raw.optJSONObject("membership")),
            paymentEnabled = raw.optBoolean("paymentEnabled"),
            termsVersion = raw.optString("termsVersion", "2026-12-v1"),
            termsText = raw.optString("termsText"),
        )
    }

    suspend fun createBillingOrder(planCode: String, payMethod: String, termsVersion: String): BillingOrder = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("planCode", planCode)
            .put("clientPlatform", "android")
            .put("payMethod", payMethod)
            .put("termsAccepted", true)
            .put("termsVersion", termsVersion)
        BillingOrder.read(call("/v2/billing/orders", body, current()))
    }

    suspend fun pollBillingOrder(outTradeNo: String): BillingOrderPollResult = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(outTradeNo, "UTF-8")
        val raw = call("/v2/billing/orders/$encoded", session = current())
        BillingOrderPollResult(
            order = BillingOrder.read(raw.getJSONObject("order")),
            membership = CloudMembership.read(raw.optJSONObject("membership")),
        )
    }

    suspend fun changeContact(identifier: String, password: String, challengeId: String?, code: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("identifier",identifier.trim()).put("password",password)
        if (challengeId != null) body.put("challengeId",challengeId).put("code",code)
        call("/v2/account/contacts",body,current(),if (challengeId == null) "DELETE" else "PUT")
        synchronized(sentCodes) { sentCodes.entries.removeAll { it.value.challenge == challengeId } }
        Unit
    }
    fun lastLoginIdentifier(): String? = sessions.identifier
    fun accountId(): String? = sessions.accountId.value
    fun deviceLabel(): String? = sessions.deviceId?.take(8)
    fun owns(binding: DeviceBinding): Boolean = sessions.owns(binding.tenantId, binding.deviceId)

    suspend fun notices(before: Long = 0): Pair<List<CloudNotice>, Long> = withContext(Dispatchers.IO) {
        val response = call("/v2/notifications" + if (before > 0) "?before=$before" else "", session = current())
        val rows = response.getJSONArray("events")
        List(rows.length()) { CloudNotice.read(rows.getJSONObject(it)) } to response.getLong("nextBefore")
    }

    suspend fun peers(): List<CloudPeer> = withContext(Dispatchers.IO) { listPeers(current()) }

    private fun listPeers(session: CloudSession): List<CloudPeer> {
        val rows = call("/v2/peers",session=session).getJSONArray("peers")
        return List(rows.length()) { CloudPeer.read(rows.getJSONObject(it)) }
    }

    suspend fun pair(peer: CloudPeer, action: String) = withContext(Dispatchers.IO) {
        val session = current()
        registeredIdentity(session)
        val request = if (action == "invite") "" else peer.request
        val proof = listOf("mycodex-cloud-v2","pair",environment,session.accountId,session.deviceId,peer.id,
            peer.signingKey,peer.agreementKey,action,request.ifEmpty { "-" }).joinToString("\n").toByteArray()
        val signature = SecureRemoteProtocol.encodeBase64Url(identity.sign(proof))
        call("/v2/peers/" + peer.id,JSONObject().put("action",action).put("requestId",request).put("signature",signature),session)
        Unit
    }

    suspend fun targets(): List<CloudTarget> = withContext(Dispatchers.IO) { listTargets(current()) }

    private fun listTargets(session: CloudSession): List<CloudTarget> {
        val rows = call("/v2/targets", session = session).getJSONArray("targets")
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            CloudTarget(UUID.fromString(row.getString("id")).toString(), UUID.fromString(row.getString("hostDeviceId")).toString(),
                row.getString("computerName"), row.getString("name"),
                row.getString("grant"), row.getString("signingKey"), row.getString("agreementKey"), row.optInt("protocolVersion", 0), row.optInt("bindingVersion", 0))
        }.distinguishNames()
    }

    fun lastTarget(computer: String): String? = pins.getString("last/"+accountId()+"/"+computer, null)

    fun computerFor(account: String, target: String) = pins.getString("computer/$account/$target", null)

    fun rememberConnected(account: String, target: String) {
        computerFor(account, target)?.let { pins.edit().putString("last/$account/$it", target).apply() }
    }

    /**
     * The local identity Cloud registered for [session]. When those keys are gone or were replaced the session can
     * no longer sign anything Cloud or a computer accepts, so it is dropped and the user signs in again.
     */
    private fun registeredIdentity(session: CloudSession): LocalDeviceIdentity {
        val local = try {
            identity.load(allowCreation = false)
        } catch (error: DeviceIdentityException) {
            if (error.code != DeviceIdentityException.IDENTITY_MISSING) throw error
            null
        }
        if (local == null || session.signingKey.isNotEmpty() &&
            (session.signingKey != local.signingPublicKey || session.agreementKey != local.agreementPublicKey)
        ) {
            MobileDiagnostics.warn("Cloud", "device_identity_reset")
            val error = CloudError(401, "device_identity_reset")
            // Reconnects only log their errors, so the sign-in page has to say why the user was signed out.
            sessions.endBecause(session.token, error.userMessage())
            throw error
        }
        return local
    }

    private fun validTargetKeys(target: CloudTarget): Boolean =
        target.signingKey != target.agreementKey && listOf(target.signingKey, target.agreementKey).all { encoded ->
            runCatching { SecureRemoteCrypto.isValidP256PublicKey(SecureRemoteProtocol.decodeBase64Url(encoded)) }.getOrDefault(false)
        }

    suspend fun select(target: CloudTarget): DeviceBinding? = withContext(Dispatchers.IO) {
        val session = current()
        if (target.grant != "approved") return@withContext null
        if (target.protocolVersion != 2) throw CloudError(426, "host_upgrade_required")
        val pinName = listOf(environment, session.accountId, session.deviceId, target.id).joinToString("/")
        val pinValue = target.signingKey + "." + target.agreementKey
        if (target.bindingVersion <= 0 || !validTargetKeys(target)) throw CloudError(0, "invalid_response")
        synchronized(pins) {
            val pinned = pins.getString(pinName, null)
            if (pinned != null && pinned != pinValue) throw CloudError(409, "target_key_changed")
            if (pinned == null) check(pins.edit().putString(pinName, pinValue).commit())
        }
        val local = registeredIdentity(session)
        pins.edit().putString("computer/"+session.accountId+"/"+target.id,target.computerId).apply()
        DeviceBinding(origin, "", "", null, session.accountId, target.id, target.computer + " · " + target.displayName,
            session.deviceId, target.signingKey, target.agreementKey, local.signingPublicKey, local.agreementPublicKey,
            1, local.keyVersion, target.bindingVersion)
    }

    /**
     * Re-reads the target before every connection: Cloud raises its bindingVersion when this phone is approved again
     * (after a revocation or an upgrade to computer-wide access), and the handshake must present the current one.
     * The returned binding carries that version; a missing grant or changed host keys stop the connection instead.
     */
    suspend fun socketRequest(binding: DeviceBinding): RelaySocketRequest = withContext(Dispatchers.IO) {
        // Taken before the first request: a permit given later belongs to a newer connection.
        val permit = currentPermit(binding.hostId)
        val session = current()
        check(binding.tenantId == session.accountId && binding.deviceId == session.deviceId)
        val name = listOf(environment, session.accountId, session.deviceId, binding.hostId).joinToString("/")
        if (pins.getString(name, null) != binding.hostSigningPublicKey + "." + binding.hostAgreementPublicKey) {
            throw CloudError(409, "target_key_changed")
        }
        registeredIdentity(session)
        val target = listTargets(session).firstOrNull { it.id == binding.hostId }
        if (target == null || target.grant != "approved") throw CloudError(403, "target_unavailable")
        if (target.protocolVersion != 2) throw CloudError(426, "host_upgrade_required")
        if (target.signingKey != binding.hostSigningPublicKey || target.agreementKey != binding.hostAgreementPublicKey) {
            throw CloudError(409, "target_key_changed")
        }
        if (target.bindingVersion <= 0) throw CloudError(0, "invalid_response")
        val current = if (target.bindingVersion == binding.bindingVersion) binding else binding.copy(bindingVersion = target.bindingVersion)
        // Without permission to wake, only an offline computer is certain to fail; otherwise just try to connect.
        if (permit != null) openTarget(permit, session)
        else if (listPeers(session).any { it.id == target.computerId && !it.online }) throw CloudError(409, "host_offline")
        val ticket = call("/v2/relay/tickets", JSONObject().put("targetId", binding.hostId), session)
        val url = ticket.getString("relayUrl")
        checkUrl(url, true)
        RelaySocketRequest(Request.Builder().url(url).header("Authorization", "Bearer " + ticket.getString("ticket")).build(), current)
    }

    private suspend fun openTarget(permit: WakePermit, session: CloudSession) {
        val host = permit.host
        try {
            // A newer permit belongs to a newer connection, also when that is for the same target.
            while (currentPermit(host) === permit) {
                if (call("/v2/targets/$host/open", JSONObject(), session).getBoolean("ready")) return
                mutableWaking.value = host
                pause(1000)
            }
            throw CloudError(409, "host_starting")
        } finally {
            // An abandoned connection may still be waiting here while a newer one shows its own target.
            mutableWaking.compareAndSet(host, null)
        }
    }

    suspend fun deleteAccount() = withContext(Dispatchers.IO) {
        val session = current()
        call("/v2/account", JSONObject().put("confirmAccountId", session.accountId), session, "DELETE")
        forgetAccountPins(session.accountId)
        sessions.clearIfCurrent(session.token)
    }

    /** A deleted account's pinned target keys, computer links and last-used targets are of no further use. */
    private fun forgetAccountPins(account: String) = synchronized(pins) {
        val keys = pins.all.keys.filter {
            it.startsWith("$environment/$account/") || it.startsWith("computer/$account/") || it.startsWith("last/$account/")
        }
        if (keys.isEmpty()) return@synchronized
        val edit = pins.edit()
        keys.forEach(edit::remove)
        if (!edit.commit()) MobileDiagnostics.warn("Cloud", "account_pins_not_cleared", null)
    }

    /** Signing out always ends the local session; telling Cloud is best effort (offline, 5xx or already expired). */
    suspend fun logout() = withContext(Dispatchers.IO) {
        val session = try { sessions.read() } catch (error: Exception) {
            MobileDiagnostics.warn("Cloud", "logout_session_unreadable", error)
            sessions.clear()
            return@withContext
        }
        if (session != null) {
            try { call("/v2/auth/logout", JSONObject(), session) }
            catch (error: Exception) { MobileDiagnostics.warn("Cloud", "logout_remote_failed", error) }
            finally {
                try { sessions.clearIfCurrent(session.token) } catch (_: Exception) { sessions.clear() }
            }
        }
    }
}

internal data class CloudMembership(
    val tier: String,
    val active: Boolean,
    val expiresAt: String?,
    val trialEligible: Boolean,
    val enforcementEnabled: Boolean,
) {
    val restrictionText: String
        get() = if (expiresAt.isNullOrBlank()) {
            "当前账号未开通云端会员，无法配对或远程连接电脑。请前往“我的 → MyCodex 账号”开通。"
        } else {
            "云端会员已到期，无法配对或远程连接电脑。请前往“我的 → MyCodex 账号”续费。"
        }

    fun summaryText(): String {
        val exp = expiresAt?.takeIf { it.isNotBlank() }?.let(::formatIsoLocal)
        return when {
            active && exp != null -> "云端会员有效，到期时间：$exp"
            active -> "云端会员有效"
            exp != null -> "云端会员已于 $exp 到期"
            enforcementEnabled -> "当前为免费版（手机远程连接需开通云端会员）"
            else -> "当前账号未开通云端会员"
        }
    }

    companion object {
        fun read(obj: JSONObject?): CloudMembership? {
            if (obj == null) return null
            return CloudMembership(
                tier = obj.optString("tier", "free"),
                active = obj.optBoolean("active", false),
                expiresAt = obj.optString("expiresAt").takeIf { !obj.isNull("expiresAt") && it.isNotBlank() },
                trialEligible = obj.optBoolean("trialEligible", false),
                enforcementEnabled = obj.optBoolean("enforcementEnabled", false),
            )
        }

        private fun formatIsoLocal(iso: String): String = runCatching {
            val instant = java.time.Instant.parse(iso)
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(java.time.ZoneId.systemDefault())
                .format(instant)
        }.getOrDefault(iso)
    }
}

internal data class BillingPlan(
    val code: String,
    val name: String,
    val priceFen: Long,
    val priceYuan: String,
    val durationDays: Int,
    val oncePerUser: Boolean,
    val eligible: Boolean,
)

internal data class BillingPlansSnapshot(
    val plans: List<BillingPlan>,
    val membership: CloudMembership?,
    val paymentEnabled: Boolean,
    val termsVersion: String,
    val termsText: String,
) {
    /** What this account can buy: a trial it has already used is left out. */
    val available: List<BillingPlan> get() = plans.filter { it.eligible }
}

// Older Cloud builds returned the gateway's JSON string rather than the URL inside it.
internal fun alipayPaymentUrl(payInfo: String): String? {
    val info = payInfo.trim()
    val link = if (info.startsWith("{")) {
        runCatching { JSONObject(info).getString("code").trim() }.getOrNull() ?: return null
    } else info
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    return link.takeIf {
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.rawAuthority.equals("qr.alipay.com", ignoreCase = true) &&
            !uri.path.isNullOrBlank() && uri.path.trim('/').isNotBlank()
    }
}

internal data class BillingOrder(
    val outTradeNo: String,
    val planCode: String,
    val planName: String,
    val amountFen: Long,
    val amountYuan: String,
    val durationDays: Int,
    val payMethod: String,
    val transactionId: String,
    val payInfo: String,
    val status: String,
    val expiresAtElapsedMs: Long,
) {
    companion object {
        fun read(obj: JSONObject): BillingOrder = BillingOrder(
            outTradeNo = obj.getString("outTradeNo"),
            planCode = obj.optString("planCode"),
            planName = obj.optString("planName"),
            amountFen = obj.optLong("amountFen"),
            amountYuan = obj.optString("amountYuan"),
            durationDays = obj.optInt("durationDays"),
            payMethod = obj.optString("payMethod"),
            transactionId = obj.optString("transactionId"),
            payInfo = obj.optString("payInfo"),
            status = obj.optString("status"),
            expiresAtElapsedMs = SystemClock.elapsedRealtime() + remainingMillis(obj),
        )

        private fun remainingMillis(obj: JSONObject): Long {
            val expires = java.time.Instant.parse(obj.getString("expiresAt"))
            val now = obj.optString("serverTime").takeIf { it.isNotBlank() }?.let(java.time.Instant::parse)
                ?: java.time.Instant.now()
            return java.time.Duration.between(now, expires).toMillis().coerceIn(0, 15 * 60_000L)
        }
    }
}

internal data class BillingOrderPollResult(
    val order: BillingOrder,
    val membership: CloudMembership?,
)
