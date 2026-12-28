package com.mycodex.mobile.security

import com.mycodex.mobile.relay.SecureRelayFrame
import com.mycodex.mobile.relay.SecureRelayFrames
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureRemoteProtocolTest {
    @Test
    fun leadingZeroEcdhVectorUsesExactly32Bytes() {
        assertArrayEquals(
            SecureRemoteProtocol.decodeBase64Url("AHW6jTQwSV_GieECS0jkj07E0u2l1bj4rXY32r8GXfM"),
            SecureRemoteCrypto.deriveAgreement(
                privateKey(BigInteger("92")),
                SecureRemoteProtocol.decodeBase64Url("BLAaFyp2pGAsktMkLLiX3eMCTHQN67IVtMawquk8IpGp6FwQdDI32tVv7A4t-6cDeRwA93Acfha9_XxIU4_Hf-I"),
            ),
        )
    }

    @Test
    fun base64UrlIsUnpaddedAndStrict() {
        val bytes = byteArrayOf(0x00, 0x01, 0xfe.toByte(), 0xff.toByte())

        val encoded = SecureRemoteProtocol.encodeBase64Url(bytes)

        assertEquals("AAH-_w", encoded)
        assertArrayEquals(bytes, SecureRemoteProtocol.decodeBase64Url(encoded))
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteProtocol.decodeBase64Url("AAH-_w==")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteProtocol.decodeBase64Url("AAH+/w")
        }
    }

    @Test
    fun rawSignatureVerificationFailsClosed() {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val keyPair = generator.generateKeyPair()
        val publicKey = SecureRemoteCrypto.encodeP256PublicKey(keyPair.public)
        val transcript = "signed transcript".toByteArray(Charsets.UTF_8)
        val signature = SecureRemoteCrypto.signRawEcdsa(keyPair.private, transcript)

        assertEquals(64, signature.size)
        assertTrue(SecureRemoteCrypto.verifyRawEcdsa(publicKey, transcript, signature))
        assertFalse(SecureRemoteCrypto.verifyRawEcdsa(publicKey, transcript, signature.copyOf(63)))
        assertFalse(SecureRemoteCrypto.verifyRawEcdsa(publicKey, transcript, signature.copyOf(65)))
        assertFalse(
            SecureRemoteCrypto.verifyRawEcdsa(
                publicKey,
                transcript,
                signature.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() },
            ),
        )
        assertFalse(
            SecureRemoteCrypto.verifyRawEcdsa(
                ByteArray(65).apply { this[0] = 0x04 },
                transcript,
                signature,
            ),
        )
    }

    @Test
    fun derToRawAcceptsCanonical32And33ByteIntegers() {
        val canonical32 = ByteArray(32).apply {
            this[0] = 0x7f
            this[lastIndex] = 0x01
        }
        val canonical33Magnitude = ByteArray(32).apply {
            this[0] = 0x80.toByte()
            this[lastIndex] = 0x02
        }

        val raw = SecureRemoteCrypto.derToRawEcdsa(
            derSignature(
                byteArrayOf(0) + canonical33Magnitude,
                canonical32,
            ),
        )

        assertArrayEquals(canonical33Magnitude + canonical32, raw)
    }

    @Test
    fun derToRawRejectsRedundantPositivePadding() {
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteCrypto.derToRawEcdsa(
                derSignature(
                    byteArrayOf(0, 1),
                    byteArrayOf(1),
                ),
            )
        }
    }

    @Test
    fun derToRawRejectsNegativeAndOversizedIntegers() {
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteCrypto.derToRawEcdsa(
                derSignature(
                    byteArrayOf(0x80.toByte()),
                    byteArrayOf(1),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteCrypto.derToRawEcdsa(
                derSignature(
                    byteArrayOf(1) + ByteArray(32),
                    byteArrayOf(1),
                ),
            )
        }
    }

    @Test
    fun derToRawRejectsZeroAndOutOfRangeScalars() {
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteCrypto.derToRawEcdsa(
                derSignature(
                    byteArrayOf(0),
                    byteArrayOf(1),
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SecureRemoteCrypto.derToRawEcdsa(
                derSignature(
                    byteArrayOf(0) + P256_ORDER.toUnsignedBytes(),
                    byteArrayOf(1),
                ),
            )
        }
    }

    @Test
    fun officialV2VerifiesBothPeersAndDecryptsBothDirections() {
        val resource = checkNotNull(javaClass.getResourceAsStream("/protocol/secure-remote-v2.json"))
        val fixture = resource.bufferedReader().use { JSONObject(it.readText()) }
        fun frame(name: String) = SecureRelayFrames.parse(fixture.getJSONObject(name).toString())
        fun binary(name: String) = SecureRemoteProtocol.decodeBase64Url(fixture.getString(name))
        val client = frame("clientHello") as SecureRelayFrame.Hello
        val server = frame("serverHello") as SecureRelayFrame.Hello
        val first = SecureRemoteTranscript.sessionHello(client.hello)
        assertTrue(SecureRemoteCrypto.verifyRawEcdsa(binary("controllerSigningPublicKey"), first, client.signature))
        val second = SecureRemoteTranscript.serverHello(first, client.signature, server.hello)
        assertTrue(SecureRemoteCrypto.verifyRawEcdsa(binary("hostSigningPublicKey"), second, server.signature))
        val complete = SecureRemoteTranscript.sessionComplete(second, server.signature)
        assertArrayEquals(binary("completeTranscript"), complete)
        val shared = SecureRemoteCrypto.deriveAgreement(
            privateKey(fixture.getLong("controllerEphemeralTestScalar").toBigInteger()),
            server.hello.ephemeralPublicKey,
        )
        val salt = SecureRemoteCrypto.sha256(client.hello.nonce + server.hello.nonce)
        val master = SecureRemoteCrypto.hkdfSha256(shared, salt, complete, 32)
        assertArrayEquals(binary("sessionMaster"), master)
        fun derive(label: String, length: Int) = SecureRemoteCrypto.hkdfSha256(master, byteArrayOf(), label.toByteArray(), length)
        for (role in listOf(SecureRelayFrames.Controller, SecureRelayFrames.Host)) {
            val confirmation = frame(role + "Confirmation") as SecureRelayFrame.Confirmation
            val proof = SecureRemoteTranscript.sessionConfirmation(complete, role, SecureRelayFrames.Version)
            assertArrayEquals(confirmation.confirmation, SecureRemoteCrypto.hmacSha256(derive("session confirmation", 32), proof))
            val encrypted = frame(role + "Envelope") as SecureRelayFrame.Envelope
            val envelope = encrypted.envelope
            val label = envelope.direction.replace('_', ' ')
            val nonce = SecureRemoteCrypto.envelopeNonce(derive(label + " nonce prefix", 4), envelope.sequence)
            assertArrayEquals(envelope.nonce, nonce)
            assertArrayEquals(
                fixture.getString(role + "Plaintext").toByteArray(),
                SecureRemoteCrypto.decryptAesGcm(derive(label + " key", 32), nonce, encrypted.ciphertext, SecureRemoteTranscript.envelopeAad(envelope)),
            )
        }
    }

    private fun privateKey(scalar: BigInteger) = KeyFactory.getInstance("EC").generatePrivate(
        ECPrivateKeySpec(scalar, p256Parameters()),
    )

    private fun p256Parameters(): ECParameterSpec {
        val parameters = AlgorithmParameters.getInstance("EC")
        parameters.init(ECGenParameterSpec("secp256r1"))
        return parameters.getParameterSpec(ECParameterSpec::class.java)
    }

    private fun derSignature(r: ByteArray, s: ByteArray): ByteArray {
        val content = byteArrayOf(0x02, r.size.toByte()) + r +
            byteArrayOf(0x02, s.size.toByte()) + s
        return byteArrayOf(0x30, content.size.toByte()) + content
    }

    private fun BigInteger.toUnsignedBytes(): ByteArray {
        return toByteArray().let { encoded ->
            if (encoded.size > 1 && encoded[0] == 0.toByte()) {
                encoded.copyOfRange(1, encoded.size)
            } else {
                encoded
            }
        }
    }

    private companion object {
        val P256_ORDER = BigInteger(
            "FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551",
            16,
        )
    }
}
