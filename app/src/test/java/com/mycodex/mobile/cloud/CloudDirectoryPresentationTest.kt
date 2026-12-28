package com.mycodex.mobile.cloud

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudDirectoryPresentationTest {
    @Test fun bindingCodeBelongsToOneAccountAndOneContactUntilExpiry() {
        val code = SentEmailCode("a@example.test", "challenge", 100, "owner-a")
        assertTrue(code.matches(" A@example.test ", "owner-a", 101))
        assertFalse(code.matches("a@example.test", "owner-b", 101))
        assertFalse(code.matches("other@example.test", "owner-a", 101))
        assertFalse(code.matches("a@example.test", "owner-a", 600100))
    }

    @Test fun historyEventIdsMayRepeatAcrossTargets() {
        val notice = CloudNotice("same-event", "wsl", "session", "coding", "completed")
        assertNotEquals(notice.historyKey, notice.copy(targetId = "ssh").historyKey)
    }

    @Test fun resendCountdownUnlocksAfterOneMinute() {
        val code = SentEmailCode("a@example.test", "challenge", 123)
        assertEquals(listOf(60, 60, 59, 58, 1, 0, 0),
            listOf(0L, 999L, 1000L, 2000L, 59999L, 60000L, 65000L).map { code.resendSeconds(123 + it) })
    }

    private val computer = "abcdef01-0000-0000-0000-000000000001"

    @Test fun dismissedPendingInvitationsStayDeferredAndSettledRequestsArePruned() {
        val a = CloudPeer("a", "Office", "incoming", "request-a", "s", "k", true, false)
        val b = a.copy(id = "b", request = "request-b")
        val peers = listOf(a, b)
        assertEquals(a, peers.reviewInvitations(emptyList(), null).active)
        assertEquals(a, peers.reversed().reviewInvitations(emptyList(), a.request).active)
        val afterA = peers.reviewInvitations(listOf(a.request), null)
        assertEquals(b, afterA.active)
        val afterBoth = peers.reversed().reviewInvitations(afterA.dismissed + b.request, null)
        assertNull(afterBoth.active)
        val renewed = a.copy(request = "new-a")
        val next = listOf(renewed, b.copy(state = "approved")).reviewInvitations(afterBoth.dismissed, null)
        assertTrue(next.dismissed.isEmpty())
        assertEquals(renewed, next.active)
    }

    @Test fun pendingUpgradeRetainsScopedAccessAndIdentifiesCombinedRevocation() {
        val device = JSONObject().put("id", computer).put("name", "Office")
            .put("signingKey", "sign").put("agreementKey", "agree")
        val row = JSONObject().put("device", device).put("online", true).put("requestId", "opaque")
        val legacy = CloudPeer.read(row.put("state", "legacy"))
        assertTrue(legacy.limitedAccess)
        assertTrue(legacy.canRevoke)
        assertTrue(legacy.copy(state = "approved").canRevoke)
        assertFalse(legacy.copy(state = "revoked").canRevoke)
        assertFalse(legacy.copy(state = "new").canRevoke)
        assertEquals("opaque", legacy.request)
        assertEquals("Office（abcdef01）", legacy.label)
        for (state in listOf("incoming", "outgoing")) {
            val pending = CloudPeer.read(row.put("state", state).put("hasLegacyAccess", true))
            assertTrue(pending.limitedAccess)
            assertTrue(pending.revokeAction.contains("撤销原有目标权限"))
            assertFalse(CloudPeer.read(row.put("hasLegacyAccess", false)).limitedAccess)
        }
    }

    @Test fun targetAvailabilityAndDefaultUseOnlyActualTargetGrants() {
        val ssh = CloudTarget("ssh", computer, "Office", "SSH", "approved", "sign", "agree")
        val wsl = ssh.copy(id = "wsl", name = "WSL")
        val listed = listOf(ssh, wsl.copy(grant = "none"), ssh.copy(computerId = "other"))
        val owned = listed.approvedFor(computer)
        assertEquals(listOf(ssh), owned)
        assertEquals(ssh, owned.preferred("wsl"))
        assertNull(listOf(ssh, wsl).preferred("revoked"))
        assertEquals(wsl, listOf(ssh, wsl).preferred("wsl"))
        assertEquals("Office（abcdef01） / SSH", ssh.label)
        val peers = listOf(ssh, ssh.copy(id = "11223344-ab"), ssh.copy(computerId = "other")).distinguishNames()
        assertEquals("SSH（11223344）", peers[1].displayName)
        assertTrue(peers[1].label.endsWith(peers[1].displayName))
        assertEquals("SSH", peers[2].displayName)
    }
}
