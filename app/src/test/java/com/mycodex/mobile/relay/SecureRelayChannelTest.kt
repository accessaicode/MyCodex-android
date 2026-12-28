package com.mycodex.mobile.relay

import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.security.SecureEnvelope
import com.mycodex.mobile.security.SecureRemoteCrypto
import com.mycodex.mobile.security.SecureRemoteProtocol
import com.mycodex.mobile.security.SecureRemoteTranscript
import com.mycodex.mobile.security.SessionHello
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class SecureRelayChannelTest {
    @Test
    fun handshakeEstablishesAndCommandIsEncrypted() {
        val established = establish()
        val channel = established.channel
        val sent = established.sent
        assertTrue(channel.sendCommand(RemoteCommandPayload(commandType = "host.settings.get", payload = JSONObject().put("x", "secret"))))
        val encrypted = sent.last()
        assertTrue(encrypted.contains("\"payloadEncoding\":\"encrypted-json\""))
        assertFalse(encrypted.contains("host.settings.get"))
        assertFalse(encrypted.contains("secret"))
        assertEquals(SecureRelayFrames.Envelope, (SecureRelayFrames.parse(encrypted) as SecureRelayFrame.Envelope).envelope.frameType)
    }

    @Test
    fun checkedCryptoFailureOnAnInboundEnvelopeClosesTheChannel() {
        val established = establish()
        val inboundPrefix = SecureRemoteCrypto.hkdfSha256(
            established.master, byteArrayOf(), "host to controller nonce prefix".toByteArray(), 4,
        )
        val envelope = SecureEnvelope(
            protocolVersion = SecureRelayFrames.Version,
            sessionId = established.sessionId,
            tenantId = established.binding.tenantId,
            hostId = established.binding.hostId,
            deviceId = established.binding.deviceId,
            direction = SecureRelayFrames.HostToController,
            kind = SecureRelayFrames.Event,
            messageId = "host-message-1",
            sequence = 1uL,
            createdAt = 3,
            payloadEncoding = SecureRelayFrames.EncryptedJson,
            nonce = SecureRemoteCrypto.envelopeNonce(inboundPrefix, 1uL),
        )
        // A forged tag makes AES-GCM throw AEADBadTagException, a checked exception.
        val forged = SecureRelayFrames.serializeEnvelope(envelope, ByteArray(48) { 5 })

        assertEquals(SecureRelayChannel.Inbound.Ignored, established.channel.receive(forged))
        assertEquals(SecureRelayChannel.State.Closed, established.channel.currentState())
        assertEquals(listOf("invalid_secure_frame"), established.invalidReasons)
    }

    @Test
    fun checkedFailuresWhileCreatingTheHelloFailClosed() {
        val keys = keyPair()
        val binding = binding(keys, keyPair(), keyPair(), keyPair())
        val reasons = mutableListOf<String>()
        val noCurve = SecureRelayChannel(binding, { ByteArray(64) }, { true }, onInvalid = { reasons += it },
            keyPairGenerator = { throw java.security.InvalidAlgorithmParameterException("secp256r1 unavailable") })
        assertFalse(noCurve.start())
        val noSigner = SecureRelayChannel(binding, { throw java.security.SignatureException("keystore") }, { true },
            onInvalid = { reasons += it })
        assertFalse(noSigner.start())
        assertEquals(listOf("ephemeral_key_unavailable", "device_identity_unavailable"), reasons)
        assertEquals(SecureRelayChannel.State.Closed, noSigner.currentState())
    }

    @Test
    fun duplicateAndPlaintextFramesFailClosed() {
        val duplicate = "{\"frameType\":\"session.confirmation\",\"frameType\":\"session.confirmation\"}"
        assertFalse(runCatching { SecureRelayFrames.parse(duplicate) }.isSuccess)
        assertFalse(runCatching { SecureRelayFrames.parse("{\"payloadEncoding\":\"plain-json\"}") }.isSuccess)
    }

    @Test
    fun encryptedRpcResponseUsesRemoteResponsePayload() {
        val response = RemotePayloadCodec.response(
            """{"schemaVersion":1,"payloadType":"remote.response","requestId":"request_demo","result":{"ok":true}}""".toByteArray(),
        )

        assertEquals("request_demo", response?.requestId)
        assertEquals("rpc.response", response?.eventType)
        assertTrue(response?.payload?.optBoolean("ok") == true)
    }

    @Test
    fun windowsErrorResponseUsesPayloadCode() {
        val response = RemotePayloadCodec.response(
            """{"schemaVersion":1,"payloadType":"remote.response","requestId":"request_demo","eventType":"system.error","payload":{"code":"write_lock_denied","message":"Write lock denied."}}""".toByteArray(),
        )

        assertEquals("write_lock_denied", response?.errorCode)
        val remoteError = RemotePayloadCodec.response(
            """{"schemaVersion":1,"payloadType":"remote.response","requestId":"request_demo","eventType":"remote.error","payload":{"code":"request_not_found"}}""".toByteArray(),
        )
        assertEquals("request_not_found", remoteError?.errorCode)
    }

    @Test
    fun successResponseWithCodeFieldIsNotAnError() {
        val response = RemotePayloadCodec.response(
            """{"schemaVersion":1,"payloadType":"remote.response","requestId":"request_demo","eventType":"coding.thread.operation.result","payload":{"code":"compacted"}}""".toByteArray(),
        )

        assertEquals(null, response?.errorCode)
        assertEquals("compacted", response?.payload?.optString("code"))
    }

    private class Established(
        val channel: SecureRelayChannel,
        val sent: MutableList<String>,
        val invalidReasons: MutableList<String>,
        val binding: DeviceBinding,
        val sessionId: String,
        val master: ByteArray,
    )

    private fun establish(): Established {
        val deviceSigning = keyPair()
        val deviceAgreement = keyPair()
        val hostSigning = keyPair()
        val hostAgreement = keyPair()
        val hostEphemeral = keyPair()
        val binding = binding(deviceSigning, deviceAgreement, hostSigning, hostAgreement)
        val sent = mutableListOf<String>()
        val invalidReasons = mutableListOf<String>()
        val channel = SecureRelayChannel(
            binding = binding,
            signer = { SecureRemoteCrypto.signRawEcdsa(deviceSigning.private, it) },
            sendText = { sent += it; true },
            onInvalid = { invalidReasons += it },
        )

        assertTrue(channel.start())
        val client = SecureRelayFrames.parse(sent.single()) as SecureRelayFrame.Hello
        val serverNonce = ByteArray(32) { 7 }
        val serverHello = SessionHello(
            protocolVersion = SecureRelayFrames.Version,
            frameType = SecureRelayFrames.ServerHello,
            sessionId = client.hello.sessionId,
            tenantId = binding.tenantId,
            hostId = binding.hostId,
            deviceId = binding.deviceId,
            direction = SecureRelayFrames.HostToController,
            bindingVersion = binding.bindingVersion.toLong(),
            keyVersion = binding.hostKeyVersion.toLong(),
            ephemeralPublicKey = SecureRemoteCrypto.encodeP256PublicKey(hostEphemeral.public),
            nonce = serverNonce,
            createdAt = 2,
        )
        val clientTranscript = SecureRemoteTranscript.sessionHello(client.hello)
        val serverTranscript = SecureRemoteTranscript.serverHello(clientTranscript, client.signature, serverHello)
        val serverSignature = SecureRemoteCrypto.signRawEcdsa(hostSigning.private, serverTranscript)
        channel.receive(SecureRelayFrames.serializeHello(serverHello, serverSignature))
        assertEquals(invalidReasons.toString(), SecureRelayChannel.State.AwaitingServerConfirmation, channel.currentState())

        val complete = SecureRemoteTranscript.sessionComplete(serverTranscript, serverSignature)
        val master = SecureRemoteCrypto.hkdfSha256(
            SecureRemoteCrypto.deriveAgreement(hostEphemeral.private, client.hello.ephemeralPublicKey),
            SecureRemoteCrypto.sha256(client.hello.nonce + serverNonce),
            complete,
            32,
        )
        val confirmationKey = SecureRemoteCrypto.hkdfSha256(master, byteArrayOf(), "session confirmation".toByteArray(), 32)
        channel.receive(
            SecureRelayFrames.serializeConfirmation(
                client.hello.sessionId,
                binding.tenantId,
                binding.hostId,
                binding.deviceId,
                SecureRelayFrames.HostToController,
                SecureRelayFrames.Host,
                SecureRemoteCrypto.hmacSha256(
                    confirmationKey,
                    SecureRemoteTranscript.sessionConfirmation(complete, SecureRelayFrames.Host, SecureRelayFrames.Version),
                ),
            ),
        )

        assertEquals(invalidReasons.toString(), SecureRelayChannel.State.Established, channel.currentState())
        return Established(channel, sent, invalidReasons, binding, client.hello.sessionId, master)
    }

    private fun binding(deviceSigning: KeyPair, deviceAgreement: KeyPair, hostSigning: KeyPair, hostAgreement: KeyPair) = DeviceBinding(
        relayUrl = "https://relay.example",
        relaySigningPublicKey = encoded(keyPair().public),
        relaySigningKeyFingerprint = encoded(ByteArray(32)),
        certificateSha256 = null,
        tenantId = "tenant",
        hostId = "host",
        hostName = "Host",
        deviceId = "device",
        hostSigningPublicKey = encoded(hostSigning.public),
        hostAgreementPublicKey = encoded(hostAgreement.public),
        deviceSigningPublicKey = encoded(deviceSigning.public),
        deviceAgreementPublicKey = encoded(deviceAgreement.public),
        hostKeyVersion = 1,
        deviceKeyVersion = 1,
        bindingVersion = 1,
    )

    private fun encoded(value: java.security.PublicKey): String = SecureRemoteProtocol.encodeBase64Url(SecureRemoteCrypto.encodeP256PublicKey(value))
    private fun encoded(value: ByteArray): String = SecureRemoteProtocol.encodeBase64Url(value)
    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
}
