package com.mycodex.mobile.relay

import com.mycodex.mobile.security.SecureRemoteProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureRelayFramesStrictnessTest {
    private val confirmation = SecureRelayFrames.serializeConfirmation(
        SecureRemoteProtocol.encodeBase64Url(ByteArray(32) { 1 }), "tenant", "host", "device",
        SecureRelayFrames.HostToController, SecureRelayFrames.Host, ByteArray(32) { 2 },
    )

    private fun withTenant(escaped: String) = confirmation.replace("\"tenant\"", "\"$escaped\"")

    @Test fun unicodeEscapesAcceptOnlyAsciiHexDigits() {
        val parsed = SecureRelayFrames.parse(withTenant("\\u0074EN\\u004Eant")) as SecureRelayFrame.Confirmation
        assertEquals("tENNant", parsed.tenantId)
        // Arabic-Indic and fullwidth digits pass Char.isDigit and toInt(16) but are not JSON hex digits.
        for (escape in listOf("\\u\u0660\u0660\u0667\u0664", "\\u\uFF10\uFF10\uFF17\uFF14", "\\u00g4", "\\u-123")) {
            assertFalse(escape, runCatching { SecureRelayFrames.parse(withTenant(escape + "enant")) }.isSuccess)
        }
        assertFalse(runCatching { SecureRelayFrames.parse(confirmation.dropLast(4) + "\\u00") }.isSuccess)
    }

    @Test fun integersAcceptOnlyAsciiDigits() {
        assertFalse(runCatching { SecureRelayFrames.parse(confirmation.replace("\"protocolVersion\":2", "\"protocolVersion\":\u0662")) }.isSuccess)
        assertFalse(runCatching { SecureRelayFrames.parse(confirmation.replace("\"protocolVersion\":2", "\"protocolVersion\":2\u0660")) }.isSuccess)
    }

    @Test fun wireSizeIsCheckedWithoutEncodingTheFrame() {
        val limit = SecureRelayFrames.MaxWireFrameBytes
        assertTrue(SecureRelayFrames.fitsWireFrame("a".repeat(limit)))
        assertFalse(SecureRelayFrames.fitsWireFrame("a".repeat(limit + 1)))
        val threeByte = "中".repeat(limit / 3)
        assertTrue(SecureRelayFrames.fitsWireFrame(threeByte))
        assertFalse(SecureRelayFrames.fitsWireFrame(threeByte + "中"))
        val emoji = "😀".repeat(limit / 4)
        assertEquals(emoji.toByteArray(Charsets.UTF_8).size <= limit, SecureRelayFrames.fitsWireFrame(emoji))
        assertFalse(SecureRelayFrames.fitsWireFrame(emoji + "😀😀"))
        assertTrue(SecureRelayFrames.fitsWireFrame("é".repeat(limit / 2)))
        assertFalse(SecureRelayFrames.fitsWireFrame("é".repeat(limit / 2 + 1)))
    }
}
