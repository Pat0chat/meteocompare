package com.meteocompare.app.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** An unvalidated Internet-capable network can still reach the API. */
internal enum class NetworkAvailability { UNKNOWN, UNAVAILABLE, UNVALIDATED, VALIDATED }

internal const val OFFLINE_GRACE_MS = 2_500L

/** Only a continuous absence of an Internet-capable default network is offline.
 * UNKNOWN (e.g. onAvailable before capabilities) never creates a reconnect event.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<NetworkAvailability>.stabilizedOnline(): Flow<Boolean> =
    distinctUntilChanged().transformLatest { availability ->
        when (availability) {
            NetworkAvailability.UNKNOWN -> Unit
            NetworkAvailability.UNAVAILABLE -> {
                delay(OFFLINE_GRACE_MS)
                emit(false)
            }
            NetworkAvailability.UNVALIDATED, NetworkAvailability.VALIDATED -> emit(true)
        }
    }.distinctUntilChanged()

/** Callback identity is important during Wi-Fi/mobile/VPN handovers. */
internal class DefaultNetworkTracker<N> {
    private var current: N? = null
    fun available(network: N): NetworkAvailability? {
        if (current == network) return null
        current = network
        return NetworkAvailability.UNKNOWN
    }
    fun lost(network: N): NetworkAvailability? {
        if (current != network) return null
        current = null
        return NetworkAvailability.UNAVAILABLE
    }
    fun capabilities(network: N, availability: NetworkAvailability): NetworkAvailability? =
        availability.takeIf { current == network }
    fun snapshot(network: N?, availability: NetworkAvailability): NetworkAvailability {
        current = network
        return availability
    }
}
