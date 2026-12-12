package com.meteocompare.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

/** One shared observer. Android validation is not a test of Open-Meteo reachability. */
@Singleton
class NetworkMonitor @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val observationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val foregroundChecks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    @Volatile private var observedOnline: Boolean? = null
    @Volatile private var callbackActive = false

    /** One-shot repository guard: only reject a confirmed absence of a usable network.
     * Missing capabilities and unvalidated Wi-Fi/VPN must not prevent a real request.
     */
    fun isOnline(): Boolean = connectivityManager()?.snapshot()?.second != NetworkAvailability.UNAVAILABLE ||
        (callbackActive && observedOnline != false)

    /** Called outside callbacks when returning to the foreground; never performs a ping. */
    fun recheck() { foregroundChecks.tryEmit(Unit) }

    private val sharedOnline by lazy {
        observeAvailability().stabilizedOnline()
            .onEach { observedOnline = it }
            .onCompletion { observedOnline = null }
            .shareIn(
                observationScope,
                SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0),
                replay = 1
            )
    }

    fun observeOnline(): Flow<Boolean> = sharedOnline

    private fun observeAvailability(): Flow<NetworkAvailability> = callbackFlow {
        val manager = connectivityManager()
        if (manager == null) {
            trySend(NetworkAvailability.UNVALIDATED)
            close()
            return@callbackFlow
        }
        val tracker = DefaultNetworkTracker<Network>()
        val lock = Any()
        var revision = 0L
        fun event(update: () -> NetworkAvailability?) = synchronized(lock) {
            revision++
            update()?.let { trySend(it) }
            Unit
        }
        // A callback delivered during the synchronous read wins over that snapshot.
        fun resync(initial: Boolean = false) {
            val before = synchronized(lock) { revision }
            if (initial && before != 0L) return
            val (network, availability) = manager.snapshot()
            synchronized(lock) {
                if (before == revision) trySend(tracker.snapshot(network, availability))
            }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = event { tracker.available(network) }
            override fun onLost(network: Network) = event { tracker.lost(network) }
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
                event { tracker.capabilities(network, networkCapabilities.availability()) }
        }
        val registered = runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
        callbackActive = registered
        resync(initial = true)
        // Even when registration is rejected, foreground snapshots remain available.
        val rechecks = launch { foregroundChecks.collect { resync() } }
        awaitClose {
            callbackActive = false
            rechecks.cancel()
            if (registered) runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }.buffer(Channel.CONFLATED)

    private fun connectivityManager(): ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private fun ConnectivityManager.snapshot(): Pair<Network?, NetworkAvailability> = runCatching {
        val network = activeNetwork
        network to if (network == null) NetworkAvailability.UNAVAILABLE
        else getNetworkCapabilities(network)?.availability() ?: NetworkAvailability.UNKNOWN
    }.getOrElse { null to NetworkAvailability.UNKNOWN }

    private fun NetworkCapabilities.availability(): NetworkAvailability = when {
        !hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkAvailability.UNAVAILABLE
        hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> NetworkAvailability.VALIDATED
        else -> NetworkAvailability.UNVALIDATED
    }
}
