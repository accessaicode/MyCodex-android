package com.mycodex.mobile.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudDirectoryPageRemovalTest {
    private fun peer(state: String, request: String = "r1", legacy: Boolean = false) =
        CloudPeer("pc", "书房电脑", state, request, "sign", "agree", true, legacy)

    @Test fun confirmationAppliesOnlyToThePairingStateItWasOpenedFor() {
        val pending = PendingRemoval(peer("outgoing"))
        assertEquals(peer("outgoing"), listOf(peer("outgoing")).currentRemoval(pending))
        // The computer accepted: the same request id is now a full pairing, and "取消邀请" would unpair it.
        assertNull(listOf(peer("approved")).currentRemoval(pending))
        // A new invitation replaced the request.
        assertNull(listOf(peer("outgoing", request = "r2")).currentRemoval(pending))
        assertNull(emptyList<CloudPeer>().currentRemoval(pending))
        assertNull(listOf(peer("revoked")).currentRemoval(PendingRemoval(peer("revoked"))))
    }

    @Test fun onlineChangesKeepTheConfirmationOpen() {
        val pending = PendingRemoval(peer("approved"))
        val offline = peer("approved").copy(online = false)
        assertEquals(offline, listOf(offline).currentRemoval(pending))
        assertTrue(pending.changedText().startsWith(peer("approved").label))
    }
}
