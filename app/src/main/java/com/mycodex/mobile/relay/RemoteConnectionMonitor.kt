package com.mycodex.mobile.relay

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/** A healthy connection needs no timer. Failed attempts back off up to one minute. */
internal suspend fun monitorRemoteConnection(
    connected: StateFlow<Boolean>,
    isNeeded: () -> Boolean,
    connect: suspend () -> Boolean,
    onConnected: suspend () -> Unit,
    onRetry: (Exception?) -> Unit,
) {
    var retryDelay = 5_000L
    while (currentCoroutineContext().isActive && isNeeded()) {
        try {
            if (connect()) {
                if (!isNeeded()) return
                onConnected()
                retryDelay = 5_000L
                connected.first { !it }
                continue
            }
            onRetry(null)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onRetry(error)
        }
        delay(retryDelay)
        retryDelay = (retryDelay * 2).coerceAtMost(60_000L)
    }
}
