package com.mycodex.mobile.security

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

data class SessionHello(
    val protocolVersion: Long,
    val frameType: String = "",
    val sessionId: String = "",
    val tenantId: String,
    val hostId: String,
    val deviceId: String,
    val direction: String = "",
    val bindingVersion: Long,
    val keyVersion: Long,
    val ephemeralPublicKey: ByteArray,
    val nonce: ByteArray,
    val createdAt: Long,
)

data class SecureEnvelope(
    val protocolVersion: Long,
    val frameType: String = "session.envelope",
    val sessionId: String,
    val tenantId: String,
    val hostId: String,
    val deviceId: String,
    val direction: String,
    val kind: String,
    val messageId: String,
    val sequence: ULong,
    val createdAt: Long,
    val payloadEncoding: String,
    val nonce: ByteArray,
)

object SecureRemoteTranscript {
    fun sessionHello(value: SessionHello): ByteArray {
        return canonical(SESSION_HELLO_DOMAIN + value.protocolVersion) {
            int64(value.protocolVersion)
            string(value.frameType)
            string(value.sessionId)
            string(value.tenantId)
            string(value.hostId)
            string(value.deviceId)
            string(value.direction)
            int64(value.bindingVersion)
            int64(value.keyVersion)
            bytes(value.ephemeralPublicKey)
            bytes(value.nonce)
            int64(value.createdAt)
        }
    }

    fun serverHello(
        clientHello: ByteArray,
        clientSignature: ByteArray,
        serverHello: SessionHello,
    ): ByteArray {
        return clientHello + encodedField(clientSignature) + sessionHello(serverHello)
    }

    fun sessionComplete(serverHello: ByteArray, serverSignature: ByteArray): ByteArray {
        return serverHello + encodedField(serverSignature)
    }

    fun sessionConfirmation(sessionComplete: ByteArray, senderRole: String, protocolVersion: Long): ByteArray {
        return canonical(SESSION_CONFIRM_DOMAIN + protocolVersion) {
            bytes(sessionComplete)
            string(senderRole)
        }
    }

    fun envelopeAad(value: SecureEnvelope): ByteArray {
        return canonical(ENVELOPE_AAD_DOMAIN + value.protocolVersion) {
            int64(value.protocolVersion)
            string(value.frameType)
            string(value.sessionId)
            string(value.tenantId)
            string(value.hostId)
            string(value.deviceId)
            string(value.direction)
            string(value.kind)
            string(value.messageId)
            uint64(value.sequence)
            int64(value.createdAt)
            string(value.payloadEncoding)
            bytes(value.nonce)
        }
    }

    private fun canonical(domain: String, fields: CanonicalWriter.() -> Unit): ByteArray {
        return CanonicalWriter().apply {
            string(domain)
            fields()
        }.toByteArray()
    }

    private fun encodedField(value: ByteArray): ByteArray {
        return CanonicalWriter().apply { bytes(value) }.toByteArray()
    }

    private class CanonicalWriter {
        private val output = ByteArrayOutputStream()
        private val data = DataOutputStream(output)

        fun string(value: String) {
            bytes(value.toByteArray(Charsets.UTF_8))
        }

        fun bytes(value: ByteArray) {
            data.writeInt(value.size)
            data.write(value)
        }

        fun int64(value: Long) {
            data.writeLong(value)
        }

        fun uint64(value: ULong) {
            data.writeLong(value.toLong())
        }

        fun toByteArray(): ByteArray = output.toByteArray()
    }

    private const val SESSION_HELLO_DOMAIN = "MYCODEX-SESSION-HELLO-V"
    private const val SESSION_CONFIRM_DOMAIN = "MYCODEX-SESSION-CONFIRM-V"
    private const val ENVELOPE_AAD_DOMAIN = "MYCODEX-ENVELOPE-AAD-V"
}
