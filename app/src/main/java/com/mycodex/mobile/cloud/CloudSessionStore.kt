package com.mycodex.mobile.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [signingKey] and [agreementKey] are the device public keys Cloud registered at sign-in; empty for older sessions. */
internal class CloudSession(val accountId: String, val deviceId: String, val token: String, val email: String = "",
                            val signingKey: String = "", val agreementKey: String = "")

/** Where the encrypted session lives. Production uses [KeystoreCloudSessionVault]; tests use memory. */
internal interface CloudSessionVault {
    fun read(): CloudSession?
    fun write(session: CloudSession)
    fun delete()
}

internal class CloudSessionStore(private val vault: CloudSessionVault) {
    constructor(context: Context) : this(KeystoreCloudSessionVault(context))

    private val owner = MutableStateFlow<String?>(null)
    private val unavailable = MutableStateFlow(false)
    val storageUnavailable = unavailable.asStateFlow()
    private val metadata = MutableStateFlow<Identity?>(null)
    val identity = metadata.asStateFlow()
    private val member = MutableStateFlow<CloudMembership?>(null)
    val membership = member.asStateFlow()
    private val restriction = MutableStateFlow<String?>(null)
    val membershipNotice = restriction.asStateFlow()
    private var lastMembershipResponse = 0L

    // An older account read must not undo a newer payment confirmation or affect a new login.
    @Synchronized fun updateMembership(token: String, request: Long, value: CloudMembership?): String? {
        if (read()?.token != token) return null
        if (request < lastMembershipResponse) {
            // An in-flight inactive account read can still explain a newer generic denial.
            if (restriction.value == null || member.value != null || value == null || value.active || !value.enforcementEnabled) {
                return restriction.value
            }
        } else lastMembershipResponse = request
        if (value != null) member.value = value
        restriction.value = when {
            value == null -> member.value?.restrictionText ?: CloudError(403, "membership_required").userMessage()
            value.enforcementEnabled && !value.active -> value.restrictionText
            else -> null
        }
        return restriction.value
    }
    data class Identity(val accountId: String, val deviceId: String, val email: String)
    val identifier get() = identity.value?.email
    val deviceId get() = identity.value?.deviceId
    fun owns(account: String, device: String) = identity.value?.let { it.accountId == account && it.deviceId == device } == true
    val accountId = owner.asStateFlow()
    private val sessionPresent = MutableStateFlow(owner.value != null)
    val signedIn = sessionPresent.asStateFlow()

    init { reloadIdentity() }

    @Synchronized fun reloadIdentity() {
        try { publish(read()) } catch (_: Exception) { unavailable.value = true }
    }

    private fun publish(session: CloudSession?) {
        if (session == null || !owns(session.accountId, session.deviceId)) {
            member.value = null
            restriction.value = null
        }
        metadata.value = session?.let { Identity(it.accountId, it.deviceId, it.email) }
        owner.value = session?.accountId
        sessionPresent.value = session != null
        unavailable.value = false
    }

    @Synchronized fun read(): CloudSession? = vault.read()

    @Synchronized fun save(session: CloudSession) {
        vault.write(session)
        ended.value = null
        publish(session)
    }

    private val ended = MutableStateFlow<String?>(null)
    /** Why the app itself ended the session (not a sign-out the user chose); the sign-in page shows it once. */
    val endedReason = ended.asStateFlow()

    /** Ends the session [token] belongs to and remembers [reason] for the sign-in page. */
    @Synchronized fun endBecause(token: String, reason: String) {
        if (read()?.token != token) return
        ended.value = reason
        clear()
    }

    fun consumeEndedReason(reason: String) { ended.compareAndSet(reason, null) }

    @Synchronized fun clearIfCurrent(token: String) {
        if (read()?.token == token) clear()
    }

    /** Drops the local session whatever it holds, e.g. on sign-out when the stored copy cannot be read. */
    @Synchronized fun clear() {
        vault.delete()
        publish(null)
    }

    @Synchronized fun updateIdentifierIfCurrent(token: String, identifier: String) {
        val session = read() ?: return
        if (session.token == token && identifier.isNotBlank() && identifier != session.email) {
            save(CloudSession(session.accountId, session.deviceId, token, identifier, session.signingKey, session.agreementKey))
        }
    }
}

internal class KeystoreCloudSessionVault(context: Context) : CloudSessionVault {
    private val file = AtomicFile(File(context.noBackupFilesDir, "mycodex-cloud-session"))
    private val alias = "MyCodex.Cloud.Session.v2"

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "session_key_missing" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }

    override fun read(): CloudSession? {
        val data = try { file.readFully() } catch (e: FileNotFoundException) { if (file.baseFile.exists()) throw e else return null }
        require(data.size in 29..8192)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, 12))
        val clear = cipher.doFinal(data, 12, data.size - 12)
        try {
            val json = JSONObject(clear.toString(Charsets.UTF_8))
            return CloudSession(json.getString("accountId"), json.getString("deviceId"), json.getString("accessToken"),
                json.optString("email"), json.optString("signingKey"), json.optString("agreementKey"))
        } finally {
            clear.fill(0)
        }
    }

    override fun write(session: CloudSession) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        check(cipher.iv.size == 12)
        val json = JSONObject().put("accountId", session.accountId).put("deviceId", session.deviceId)
            .put("accessToken", session.token).put("email", session.email)
        if (session.signingKey.isNotEmpty()) json.put("signingKey", session.signingKey).put("agreementKey", session.agreementKey)
        val clear = json.toString().toByteArray()
        val data = try { cipher.iv + cipher.doFinal(clear) } finally { clear.fill(0) }
        val out = file.startWrite()
        try {
            out.write(data)
            file.finishWrite(out)
        } catch (error: Exception) {
            file.failWrite(out)
            throw error
        }
    }

    override fun delete() = file.delete()
}
