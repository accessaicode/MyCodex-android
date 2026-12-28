package com.mycodex.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSessionKeysTest {
    @Test fun purgeSelectsOnlyTheDeletedAccountsListAndLastSessionEntries() {
        val keys = listOf(
            "gone", "gone/pc/latest", "gone/pc/coding", "gone/laptop/office",
            "gone-2", "gone-2/pc/latest", "other", "other/pc/latest", "gonepc/latest",
        )
        assertEquals(
            listOf("gone", "gone/pc/latest", "gone/pc/coding", "gone/laptop/office"),
            recentSessionKeys(keys, "gone"),
        )
    }
}
