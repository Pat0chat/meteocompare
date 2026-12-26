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
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.CertificateRevokedException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertPathValidatorException.BasicReason
import java.security.cert.PKIXReason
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

/** Fixed vocabulary only: provider-specific reason implementations, certificate
 * paths, subjects, issuers, serial numbers and raw messages never enter the report. */
internal enum class TlsFailureReason {
    NO_TRUST_ANCHOR, EXPIRED, NOT_YET_VALID, REVOKED, UNDETERMINED_REVOCATION_STATUS,
    INVALID_SIGNATURE, ALGORITHM_CONSTRAINED, NAME_CHAINING, INVALID_KEY_USAGE,
    INVALID_POLICY, UNRECOGNIZED_CRIT_EXT, NOT_CA, PATH_TOO_LONG, INVALID_NAME,
    PEER_UNVERIFIED, UNSPECIFIED
}

internal enum class TlsFailureReasonSource {
    VALIDATOR_REASON, EXCEPTION_TYPE, KNOWN_PLATFORM_MESSAGE, UNAVAILABLE
}

internal data class TlsFailureDetail(val reason: TlsFailureReason, val source: TlsFailureReasonSource)

private fun CertPathValidatorException.standardTlsReason(): TlsFailureReason? = when (reason) {
    BasicReason.EXPIRED -> TlsFailureReason.EXPIRED
    BasicReason.NOT_YET_VALID -> TlsFailureReason.NOT_YET_VALID
    BasicReason.REVOKED -> TlsFailureReason.REVOKED
    BasicReason.UNDETERMINED_REVOCATION_STATUS -> TlsFailureReason.UNDETERMINED_REVOCATION_STATUS
    BasicReason.INVALID_SIGNATURE -> TlsFailureReason.INVALID_SIGNATURE
    BasicReason.ALGORITHM_CONSTRAINED -> TlsFailureReason.ALGORITHM_CONSTRAINED
    PKIXReason.NO_TRUST_ANCHOR -> TlsFailureReason.NO_TRUST_ANCHOR
    PKIXReason.NAME_CHAINING -> TlsFailureReason.NAME_CHAINING
    PKIXReason.INVALID_KEY_USAGE -> TlsFailureReason.INVALID_KEY_USAGE
    PKIXReason.INVALID_POLICY -> TlsFailureReason.INVALID_POLICY
    PKIXReason.UNRECOGNIZED_CRIT_EXT -> TlsFailureReason.UNRECOGNIZED_CRIT_EXT
    PKIXReason.NOT_CA_CERT -> TlsFailureReason.NOT_CA
    PKIXReason.PATH_TOO_LONG -> TlsFailureReason.PATH_TOO_LONG
    PKIXReason.INVALID_NAME -> TlsFailureReason.INVALID_NAME
    // Including UNSPECIFIED and any nonstandard provider reason.
    else -> null
}

private fun Throwable.safeTlsFailureDetail(category: NetworkErrorCategory): TlsFailureDetail? {
    if (category != NetworkErrorCategory.TLS) return null
    val causes = safeCauses().asReversed()
    val validators = causes.filterIsInstance<CertPathValidatorException>()
    // Prefer a standardized reason, then a concrete certificate exception,
    // with the innermost cause winning within each group.
    validators.firstNotNullOfOrNull { it.standardTlsReason() }?.let {
        return TlsFailureDetail(it, TlsFailureReasonSource.VALIDATOR_REASON)
    }
    causes.firstNotNullOfOrNull {
        when (it) {
            is CertificateExpiredException -> TlsFailureReason.EXPIRED
            is CertificateNotYetValidException -> TlsFailureReason.NOT_YET_VALID
            is CertificateRevokedException -> TlsFailureReason.REVOKED
            else -> null
        }
    }?.let { return TlsFailureDetail(it, TlsFailureReasonSource.EXCEPTION_TYPE) }

    // Android Conscrypt may throw a CertPathValidatorException with no
    // structured reason when it cannot build a chain to a trusted root.
    // Match only the exact, known platform message (not arbitrary snippets).
    // No raw exception text is ever copied or retained.
    if (validators.any {
            it.reason == BasicReason.UNSPECIFIED &&
                it.message == "Trust anchor for certification path not found."
        }) {
        return TlsFailureDetail(TlsFailureReason.NO_TRUST_ANCHOR, TlsFailureReasonSource.KNOWN_PLATFORM_MESSAGE)
    }
    if (causes.any { it is SSLPeerUnverifiedException }) {
        // This is not sufficient evidence to claim a specific hostname mismatch.
        return TlsFailureDetail(TlsFailureReason.PEER_UNVERIFIED, TlsFailureReasonSource.EXCEPTION_TYPE)
    }
    return TlsFailureDetail(TlsFailureReason.UNSPECIFIED, TlsFailureReasonSource.UNAVAILABLE)
}

/** Fixed vocabulary so even an exception message containing a city cannot leak. */
private fun Throwable.safeExceptionTypes(): List<String> = safeCauses().map {
    when (it) {
        is UnknownHostException -> "UnknownHostException"
        is SSLHandshakeException -> "SSLHandshakeException"
        is SSLPeerUnverifiedException -> "SSLPeerUnverifiedException"
        is SSLException -> "SSLException"
        is CertificateExpiredException -> "CertificateExpiredException"
        is CertificateNotYetValidException -> "CertificateNotYetValidException"
        is CertificateRevokedException -> "CertificateRevokedException"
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
    val exceptionTypes: List<String> = emptyList(),
    val tlsFailure: TlsFailureDetail? = null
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
                exceptionTypes = error.safeExceptionTypes(),
                tlsFailure = error.safeTlsFailureDetail(category)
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
            appendLine("MeteoCompare network diagnostic v2")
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
                entry.tlsFailure?.let {
                    append(" | tlsReason=${it.reason.name}")
                    append(" | tlsReasonSource=${it.source.name}")
                }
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
        status, elapsedMs, protocol, tls, error.safeExceptionTypes(),
        error.safeTlsFailureDetail(category)
    )
}
