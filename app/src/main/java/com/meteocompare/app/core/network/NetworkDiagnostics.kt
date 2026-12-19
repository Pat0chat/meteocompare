package com.meteocompare.app.core.network

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.security.cert.CertPathValidatorException
import java.util.zip.ZipException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

internal enum class NetworkErrorCategory {
    OFFLINE, DNS, CONNECT, TLS, TIMEOUT, HTTP, PROTOCOL, RESPONSE_READ,
    INVALID_RESPONSE, IO, UNKNOWN, CANCELLED
}

/** Inspect causes, but never retain the exception, message, stack trace or URL. */
private fun Throwable.safeCauses(): List<Throwable> {
    val causes = mutableListOf<Throwable>()
    var current: Throwable? = this
    while (causes.size < 6) {
        val cause = current ?: break
        if (causes.any { it === cause }) break
        causes.add(cause)
        current = cause.cause
    }
    return causes
}

internal fun Throwable.networkErrorCategory(): NetworkErrorCategory {
    val causes = safeCauses()
    return when {
        causes.any { it is CancellationException } -> NetworkErrorCategory.CANCELLED
        causes.any { it is HttpException } -> NetworkErrorCategory.HTTP
        causes.any {
            it is SocketTimeoutException ||
                (it is InterruptedIOException && it.message == "timeout")
        } -> NetworkErrorCategory.TIMEOUT
        causes.any { it is UnknownHostException } -> NetworkErrorCategory.DNS
        causes.any {
            it is SSLException || it is CertificateException || it is CertPathValidatorException
        } -> NetworkErrorCategory.TLS
        causes.any { it is ConnectException || it is NoRouteToHostException } ->
            NetworkErrorCategory.CONNECT
        causes.any {
            it is ProtocolException || it.javaClass.simpleName in setOf(
                "StreamResetException", "ConnectionShutdownException"
            )
        } -> NetworkErrorCategory.PROTOCOL
        causes.any { it is EOFException || it is ZipException } -> NetworkErrorCategory.RESPONSE_READ
        causes.any { it is SerializationException } -> NetworkErrorCategory.INVALID_RESPONSE
        causes.any { it is IOException } -> NetworkErrorCategory.IO
        else -> NetworkErrorCategory.UNKNOWN
    }
}

internal fun Throwable.networkHttpStatus(): Int? =
    safeCauses().filterIsInstance<HttpException>().firstOrNull()?.code()

/** Fixed vocabulary so even an exception message containing a city cannot leak. */
private fun Throwable.safeExceptionTypes(): List<String> = safeCauses().map {
    when (it) {
        is UnknownHostException -> "UnknownHostException"
        is SSLHandshakeException -> "SSLHandshakeException"
        is SSLPeerUnverifiedException -> "SSLPeerUnverifiedException"
        is SSLException -> "SSLException"
        is CertificateException -> "CertificateException"
        is CertPathValidatorException -> "CertPathValidatorException"
        is SocketTimeoutException -> "SocketTimeoutException"
        is ConnectException -> "ConnectException"
        is NoRouteToHostException -> "NoRouteToHostException"
        is ProtocolException -> "ProtocolException"
        is EOFException -> "EOFException"
        is ZipException -> "ZipException"
        is SocketException -> "SocketException"
        is InterruptedIOException -> "InterruptedIOException"
        is HttpException -> "HttpException"
        is SerializationException -> "SerializationException"
        // Android can reject a socket/request before OkHttp sees any bytes.
        // Expose only the fixed type, never the platform's raw message.
        is SecurityException -> "SecurityException"
        else -> when (it.javaClass.simpleName) {
            "StreamResetException" -> "StreamResetException"
            "ConnectionShutdownException" -> "ConnectionShutdownException"
            "ErrnoException" -> "ErrnoException"
            else -> if (it is IOException) "IOException" else "OtherException"
        }
    }
}

internal enum class NetworkService {
    GEOCODING, FORECAST, MARINE, ARCHIVE, PREVIOUS_RUNS, METEOCOMPARE;

    companion object {
        fun fromHost(host: String): NetworkService? = when (host) {
            "geocoding-api.open-meteo.com" -> GEOCODING
            "api.open-meteo.com" -> FORECAST
            "marine-api.open-meteo.com" -> MARINE
            "archive-api.open-meteo.com" -> ARCHIVE
            "previous-runs-api.open-meteo.com" -> PREVIOUS_RUNS
            else -> null
        }
    }
}

internal enum class NetworkPhase {
    CALL_START, DNS, CONNECT, TLS, REQUEST_HEADERS, REQUEST_BODY,
    RESPONSE_HEADERS, RESPONSE_BODY, COMPLETE, APPLICATION, BEFORE_REQUEST
}

internal enum class DiagnosticSource { HTTP_CALL, APPLICATION }

/** Only bounded scalar values and allowlisted labels can enter the report. */
internal data class NetworkDiagnostic(
    val service: NetworkService,
    val source: DiagnosticSource,
    val phase: NetworkPhase,
    val category: NetworkErrorCategory? = null,
    val status: Int? = null,
    val elapsedMs: Long? = null,
    val protocol: String? = null,
    val tls: String? = null,
    val exceptionTypes: List<String> = emptyList()
)

/**
 * Session-only ring buffers. Failures are retained separately from successes,
 * and by service, so background forecast calls cannot erase a geocoding failure.
 * No disk, Logcat, telemetry, network calls or references to requests/responses.
 */
internal class NetworkDiagnosticStore {
    private data class Entry(val sequence: Long, val diagnostic: NetworkDiagnostic)
    private enum class Bucket(val limit: Int) { SUCCESS(2), TRANSPORT_FAILURE(4), APPLICATION_FAILURE(4) }

    private val lock = Any()
    private var sequence = 0L
    private val entries = mutableMapOf<Pair<NetworkService, Bucket>, ArrayDeque<Entry>>()

    fun record(diagnostic: NetworkDiagnostic) = synchronized(lock) {
        if (diagnostic.category == NetworkErrorCategory.CANCELLED) return@synchronized
        val bucket = when {
            diagnostic.category == null -> Bucket.SUCCESS
            diagnostic.source == DiagnosticSource.APPLICATION -> Bucket.APPLICATION_FAILURE
            else -> Bucket.TRANSPORT_FAILURE
        }
        val queue = entries.getOrPut(diagnostic.service to bucket) { ArrayDeque() }
        if (queue.size >= bucket.limit) queue.removeFirst()
        queue.addLast(Entry(++sequence, diagnostic))
    }

    /** Most recent completions first; a consistent snapshot even during parallel calls. */
    fun snapshot(service: NetworkService? = null): List<NetworkDiagnostic> = synchronized(lock) {
        entries.values.flatten()
            .filter { service == null || it.diagnostic.service == service }
            .sortedByDescending { it.sequence }
            .map { it.diagnostic }
    }

    fun recordApplicationFailure(service: NetworkService, error: Throwable) {
        val category = error.networkErrorCategory()
        if (category == NetworkErrorCategory.CANCELLED) return
        record(
            NetworkDiagnostic(
                service = service,
                source = DiagnosticSource.APPLICATION,
                phase = NetworkPhase.APPLICATION,
                category = category,
                status = error.networkHttpStatus(),
                exceptionTypes = error.safeExceptionTypes()
            )
        )
    }

    fun recordOffline(service: NetworkService) {
        record(
            NetworkDiagnostic(
                service = service,
                source = DiagnosticSource.APPLICATION,
                phase = NetworkPhase.BEFORE_REQUEST,
                category = NetworkErrorCategory.OFFLINE
            )
        )
    }

    /** English technical labels make reports comparable across all app locales. */
    fun report(appVersion: String, androidApi: Int, debug: Boolean, service: NetworkService? = null): String =
        buildString {
            appendLine("MeteoCompare network diagnostic v1")
            appendLine("App: $appVersion (${if (debug) "debug" else "release"})")
            appendLine("Android API: $androidApi")
            appendLine("Scope: ${service?.name ?: "ALL"}")
            appendLine("Recent completed calls and application failures in this app session (newest first).")
            appendLine("Phase = last observed network stage; DNS/TLS may be skipped on reused connections.")
            val recent = snapshot(service)
            if (recent.isEmpty()) appendLine("No completed attempts recorded.")
            recent.forEach { entry ->
                append(entry.service.name)
                append(" | ${entry.source.name} | ${entry.category?.name ?: "OK"}")
                append(" | phase=${entry.phase.name}")
                entry.status?.let { append(" | HTTP=$it") }
                entry.elapsedMs?.let { append(" | duration=${it}ms") }
                entry.protocol?.let { append(" | protocol=$it") }
                entry.tls?.let { append(" | TLS=$it") }
                if (entry.exceptionTypes.isNotEmpty()) {
                    append(" | exception=${entry.exceptionTypes.joinToString(" > ")}")
                }
                appendLine()
            }
        }.trimEnd()
}

internal object NetworkDiagnostics {
    val store = NetworkDiagnosticStore()
}

internal fun networkFailureDiagnostic(
    service: NetworkService,
    phase: NetworkPhase,
    error: IOException,
    status: Int?,
    elapsedMs: Long,
    protocol: String?,
    tls: String?
): NetworkDiagnostic {
    val category = error.networkErrorCategory()
    // A definitive exception type is more informative than a racing fallback
    // connection's last callback. For timeouts use the observed phase.
    val failurePhase = if (phase in setOf(NetworkPhase.CALL_START, NetworkPhase.DNS, NetworkPhase.CONNECT, NetworkPhase.TLS)) {
        when (category) {
            NetworkErrorCategory.DNS -> NetworkPhase.DNS
            NetworkErrorCategory.TLS -> NetworkPhase.TLS
            NetworkErrorCategory.CONNECT -> NetworkPhase.CONNECT
            else -> phase
        }
    } else {
        // TLS can also fail while decrypting an already established HTTP
        // response; retain the actual HTTP phase in this case.
        phase
    }
    return NetworkDiagnostic(
        service, DiagnosticSource.HTTP_CALL, failurePhase, category,
        status, elapsedMs, protocol, tls, error.safeExceptionTypes()
    )
}
