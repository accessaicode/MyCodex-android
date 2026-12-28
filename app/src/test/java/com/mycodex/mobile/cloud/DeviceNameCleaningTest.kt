package com.mycodex.mobile.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceNameCleaningTest {
    /** Mirrors Cloud's cleanName: trimmed, no control characters, at most 96 runes. */
    private fun acceptedByCloud(name: String) = name.isNotEmpty() && name == name.trim() &&
        name.none(Char::isISOControl) && name.codePointCount(0, name.length) <= 96 &&
        name.indices.none { Character.isSurrogate(name[it]) &&
            !(Character.isHighSurrogate(name[it]) && it + 1 < name.length && Character.isLowSurrogate(name[it + 1])) &&
            !(Character.isLowSurrogate(name[it]) && it > 0 && Character.isHighSurrogate(name[it - 1])) }

    private fun clean(name: String) = cleanDeviceName(name).also { assertTrue("[$it]", acceptedByCloud(it)) }

    @Test fun cutAtSixtyFourDoesNotLeaveATrailingSpace() {
        assertEquals("a".repeat(63), clean("a".repeat(63) + " Pixel"))
        assertEquals("a".repeat(63), clean("a".repeat(63) + "　Pixel"))
    }

    @Test fun controlCharactersAndOuterWhitespaceAreRemoved() {
        assertEquals("Pixel 8", clean("\t Pixel\u0000 8\n\u007F\u0085 "))
        assertEquals("Pixel", clean(" 　Pixel "))
    }

    @Test fun surrogatePairsAreNeverSplit() {
        val emoji = "😀"
        val cut = clean(emoji.repeat(70))
        assertEquals(64, cut.codePointCount(0, cut.length))
        assertEquals(emoji.repeat(64), cut)
        assertEquals("a".repeat(63) + emoji, clean("a".repeat(63) + emoji + emoji))
        assertEquals("abc", clean("ab\uD800c\uDC00"))
    }

    @Test fun emptyNamesFallBackToAndroid() {
        assertEquals("Android", clean(""))
        assertEquals("Android", clean(" \u0001\n "))
        assertEquals("Android", clean("\uD800"))
    }
}
