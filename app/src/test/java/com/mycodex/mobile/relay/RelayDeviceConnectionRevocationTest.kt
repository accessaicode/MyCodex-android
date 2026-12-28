package com.mycodex.mobile.relay

import com.mycodex.mobile.devices.DeviceBinding
import com.mycodex.mobile.devices.ManagedDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class RelayDeviceConnectionRevocationTest {
    @Test fun closedManagerCannotReconnectAuthenticateOrSend() = runTest {
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor {
            requests++
            error("network must not be reached")
        }.build()
        val binding = DeviceBinding(
            "https://relay.example.com", "relay-sign", "fingerprint", null, "tenant", "A", "A", "phone",
            "host-sign", "host-agree", "phone-sign", "phone-agree", 1, 1, 1,
        )
        val manager = RelayDeviceConnectionManager(
            ManagedDevice(binding, 1L, null),
            { error("ticket must not be requested") },
            { error("signer must not run") }, client,
        )
        manager.close()
        val actions: List<suspend () -> Unit> = listOf(
            { manager.connectForForegroundEvents(); Unit },
            { manager.reconnectForForegroundEvents(); Unit },
            { manager.sendCommand(RemoteCommandPayload(commandType = "coding.message.send")); Unit },
        )
        for (action in actions) {
            try { action(); fail("revoked selection must cancel the caller") } catch (_: CancellationException) {}
        }
        assertEquals(0, requests)
        assertFalse(manager.connectionEstablished.value)
    }

    @Test fun pausedMembershipDoesNotRequestRelayTicketsUntilRestored() = runTest {
        val saved = DeviceBinding(
            "https://relay.example.com", "relay-sign", "fingerprint", null, "tenant", "A", "A", "phone",
            "host-sign", "host-agree", "phone-sign", "phone-agree", 1, 1, 1,
        )
        var requests = 0
        var allowed = false
        val manager = RelayDeviceConnectionManager(
            ManagedDevice(saved, 1L, null), { requests++; throw IOException("offline") },
            { error("signer must not run") }, canReconnect = { allowed },
        )
        try {
            assertFalse(manager.connectForForegroundEvents())
            assertFalse(manager.reconnectForForegroundEvents())
            assertEquals(0, requests)
            allowed = true
            assertFalse(manager.connectForForegroundEvents())
            assertEquals(1, requests)
        } finally { manager.close() }
    }

    @Test fun refreshedBindingFromTheTicketIsUsedForLaterConnections() = runTest {
        val saved = DeviceBinding(
            "https://relay.example.com", "relay-sign", "fingerprint", null, "tenant", "A", "A", "phone",
            "host-sign", "host-agree", "phone-sign", "phone-agree", 1, 1, 1,
        )
        val presented = mutableListOf<Int>()
        val manager = RelayDeviceConnectionManager(
            ManagedDevice(saved, 1L, null),
            { binding ->
                presented += binding.bindingVersion
                RelaySocketRequest(Request.Builder().url("https://relay.example.com/v2/ws").build(), binding.copy(bindingVersion = 4))
            },
            { error("signer must not run") },
            OkHttpClient.Builder().addInterceptor { throw IOException("offline") }.build(),
        )
        try {
            assertFalse(manager.connectForForegroundEvents())
            assertFalse(manager.connectForForegroundEvents())
        } finally {
            manager.close()
        }
        assertEquals(listOf(1, 4), presented)
    }

    @Test fun ticketForAnotherTargetIsRefused() = runTest {
        val saved = DeviceBinding(
            "https://relay.example.com", "relay-sign", "fingerprint", null, "tenant", "A", "A", "phone",
            "host-sign", "host-agree", "phone-sign", "phone-agree", 1, 1, 1,
        )
        var requests = 0
        val manager = RelayDeviceConnectionManager(
            ManagedDevice(saved, 1L, null),
            { binding -> RelaySocketRequest(Request.Builder().url("https://relay.example.com/v2/ws").build(), binding.copy(hostSigningPublicKey = "other")) },
            { error("signer must not run") },
            OkHttpClient.Builder().addInterceptor { requests++; throw IOException("offline") }.build(),
        )
        try {
            assertFalse(manager.connectForForegroundEvents())
        } finally {
            manager.close()
        }
        assertEquals(0, requests)
    }
}
