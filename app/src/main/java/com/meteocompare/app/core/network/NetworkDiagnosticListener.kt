package com.meteocompare.app.core.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response

/**
 * One listener per tracked call, including release builds. Observe only OkHttp
 * events: never read the body, change the request, or initiate a diagnostic call.
 * The lock also covers parallel connection attempts and cancellation callbacks.
 */
internal class NetworkDiagnosticListener(
    private val service: NetworkService,
    private val store: NetworkDiagnosticStore,
    private val nanoTime: () -> Long = System::nanoTime
) : EventListener() {
    private val lock = Any()
    private var startedAt = 0L
    private var phase = NetworkPhase.CALL_START
    private var status: Int? = null
    private var protocol: String? = null
    private var tls: String? = null
    private var cancelled = false
    private var finished = false

    private fun stage(value: NetworkPhase) = synchronized(lock) {
        phase = value
    }

    override fun callStart(call: Call) = synchronized(lock) {
        startedAt = nanoTime()
        phase = NetworkPhase.CALL_START
    }

    override fun dnsStart(call: Call, domainName: String) = synchronized(lock) {
        phase = NetworkPhase.DNS
        status = null
        protocol = null
        tls = null
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) = synchronized(lock) {
        phase = NetworkPhase.CONNECT
        status = null
        protocol = null
        tls = null
    }

    override fun secureConnectStart(call: Call) = stage(NetworkPhase.TLS)

    override fun secureConnectEnd(call: Call, handshake: Handshake?) = synchronized(lock) {
        tls = handshake?.tlsVersion?.javaName
    }

    override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) =
        synchronized(lock) {
            this.protocol = protocol?.toString()
        }

    override fun connectFailed(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
        ioe: IOException
    ): Unit = synchronized(lock) {
        // Do not let a failed parallel route overwrite an active HTTP exchange.
        if (phase == NetworkPhase.CONNECT || phase == NetworkPhase.TLS) {
            phase = when (ioe.networkErrorCategory()) {
                NetworkErrorCategory.TLS -> NetworkPhase.TLS
                NetworkErrorCategory.CONNECT -> NetworkPhase.CONNECT
                else -> phase
            }
        }
    }

    override fun connectionAcquired(call: Call, connection: Connection) = synchronized(lock) {
        // Also works on pooled connections with no DNS/connect/TLS events.
        phase = NetworkPhase.REQUEST_HEADERS
        status = null
        protocol = connection.protocol().toString()
        tls = connection.handshake()?.tlsVersion?.javaName
    }

    override fun requestHeadersStart(call: Call) = synchronized(lock) {
        // Redirect / retry: the previous exchange's status must not be reported
        // as the response of the new exchange.
        phase = NetworkPhase.REQUEST_HEADERS
        status = null
    }

    override fun requestHeadersEnd(call: Call, request: Request) =
        stage(NetworkPhase.RESPONSE_HEADERS)

    override fun requestBodyStart(call: Call) = stage(NetworkPhase.REQUEST_BODY)

    override fun requestBodyEnd(call: Call, byteCount: Long) = stage(NetworkPhase.RESPONSE_HEADERS)

    override fun requestFailed(call: Call, ioe: IOException): Unit = synchronized(lock) {
        if (phase != NetworkPhase.REQUEST_BODY) phase = NetworkPhase.REQUEST_HEADERS
    }

    override fun responseHeadersStart(call: Call) = stage(NetworkPhase.RESPONSE_HEADERS)

    override fun responseHeadersEnd(call: Call, response: Response) = synchronized(lock) {
        status = response.code
        protocol = response.protocol.toString()
        phase = NetworkPhase.RESPONSE_BODY
    }

    override fun responseBodyStart(call: Call) = stage(NetworkPhase.RESPONSE_BODY)

    override fun responseFailed(call: Call, ioe: IOException) = synchronized(lock) {
        // Before headers we do not have a status. After headers, an I/O
        // failure is a failure to read/close the response body.
        phase = if (status == null) NetworkPhase.RESPONSE_HEADERS else NetworkPhase.RESPONSE_BODY
    }

    override fun canceled(call: Call) = synchronized(lock) {
        cancelled = true
    }

    override fun callEnd(call: Call) = synchronized(lock) {
        if (finished) return@synchronized
        finished = true
        if (cancelled || call.isCanceled()) return@synchronized
        val code = status
        store.record(
            NetworkDiagnostic(
                service = service,
                source = DiagnosticSource.HTTP_CALL,
                phase = NetworkPhase.COMPLETE,
                category = if (code != null && code !in 200..299) NetworkErrorCategory.HTTP else null,
                status = code,
                elapsedMs = elapsedMs(),
                protocol = protocol,
                tls = tls
            )
        )
    }

    override fun callFailed(call: Call, ioe: IOException) = synchronized(lock) {
        if (finished) return@synchronized
        finished = true
        // OkHttp's own call timeout cancels the call too. Keep this failure,
        // unlike searches cancelled normally by a newer keystroke.
        if ((cancelled || call.isCanceled()) && ioe.networkErrorCategory() != NetworkErrorCategory.TIMEOUT) {
            return@synchronized
        }
        store.record(networkFailureDiagnostic(service, phase, ioe, status, elapsedMs(), protocol, tls))
    }

    private fun elapsedMs(): Long = ((nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L)

    companion object {
        fun factory(
            store: NetworkDiagnosticStore = NetworkDiagnostics.store,
            serviceFor: (String) -> NetworkService? = { NetworkService.fromHost(it) }
        ): EventListener.Factory = EventListener.Factory { call ->
            serviceFor(call.request().url.host)?.let { NetworkDiagnosticListener(it, store) } ?: EventListener.NONE
        }
    }
}
