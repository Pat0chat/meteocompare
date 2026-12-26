package com.meteocompare.app.core.network

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.CertificateRevokedException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertPathValidatorException.BasicReason
import java.security.cert.CRLReason
import java.security.cert.PKIXReason
import java.util.Date
import javax.security.auth.x500.X500Principal
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException

class NetworkDiagnosticsTest {
    private val request = Request.Builder()
        .url("https://geocoding-api.open-meteo.com/v1/search?name=PrivateCity&latitude=48.12345")
        .build()
    private val call = OkHttpClient().newCall(request)
    private val store = NetworkDiagnosticStore()

    private fun listener(): NetworkDiagnosticListener =
        NetworkDiagnosticListener(NetworkService.GEOCODING, store) { 17_000_000L }

    @Test
    fun `classifies wrapped errors without treating general IO as offline`() {
        val cases = listOf(
            UnknownHostException() to NetworkErrorCategory.DNS,
            ConnectException() to NetworkErrorCategory.CONNECT,
            NoRouteToHostException() to NetworkErrorCategory.CONNECT,
            SSLHandshakeException("certificate") to NetworkErrorCategory.TLS,
            SocketTimeoutException() to NetworkErrorCategory.TIMEOUT,
            InterruptedIOException("timeout") to NetworkErrorCategory.TIMEOUT,
            ProtocolException() to NetworkErrorCategory.PROTOCOL,
            EOFException() to NetworkErrorCategory.RESPONSE_READ,
            SerializationException("body") to NetworkErrorCategory.INVALID_RESPONSE,
            InterruptedIOException("interrupted") to NetworkErrorCategory.IO,
            IOException("unknown") to NetworkErrorCategory.IO,
            IllegalStateException() to NetworkErrorCategory.UNKNOWN,
            CancellationException("cancelled") to NetworkErrorCategory.CANCELLED
        )
        cases.forEach { (error, category) -> assertEquals(category, error.networkErrorCategory()) }
        assertEquals(
            NetworkErrorCategory.TLS,
            IOException("wrapper", SSLHandshakeException("private certificate")).networkErrorCategory()
        )
        val httpError = HttpException(retrofit2.Response.error<String>(503, "secret body".toResponseBody()))
        assertEquals(NetworkErrorCategory.HTTP, httpError.networkErrorCategory())
        assertEquals(503, httpError.networkHttpStatus())
    }

    @Test
    fun `DNS connect TLS headers and body failures have distinct phases`() {
        fun fail(expected: NetworkPhase, error: IOException, advance: NetworkDiagnosticListener.() -> Unit) {
            val trace = listener()
            trace.callStart(call)
            trace.advance()
            trace.callFailed(call, error)
            assertEquals(expected, store.snapshot(NetworkService.GEOCODING).first().phase)
        }
        fail(NetworkPhase.DNS, UnknownHostException()) { dnsStart(call, "private.example") }
        fail(NetworkPhase.CONNECT, ConnectException()) {
            connectStart(call, InetSocketAddress.createUnresolved("private.example", 443), Proxy.NO_PROXY)
        }
        fail(NetworkPhase.TLS, SSLHandshakeException("certificate")) { secureConnectStart(call) }
        fail(NetworkPhase.RESPONSE_HEADERS, SocketTimeoutException()) {
            requestHeadersStart(call)
            requestHeadersEnd(call, request)
            responseHeadersStart(call)
        }
        fail(NetworkPhase.RESPONSE_BODY, EOFException()) {
            responseHeadersEnd(call, response(200))
            responseBodyStart(call)
        }
    }

    @Test
    fun `TLS failure on an established connection retains the observed body phase`() {
        val trace = listener()
        trace.callStart(call)
        trace.responseHeadersEnd(call, response(200))
        trace.responseBodyStart(call)
        val error = SSLHandshakeException("TLS error during body read")
        trace.responseFailed(call, error)
        trace.callFailed(call, error)
        val entry = store.snapshot().single()
        assertEquals(NetworkErrorCategory.TLS, entry.category)
        assertEquals(NetworkPhase.RESPONSE_BODY, entry.phase)
    }

    private fun handshake(cause: Throwable): SSLHandshakeException =
        SSLHandshakeException("private TLS message https://private.example").apply {
            initCause(CertificateException("private certificate 192.0.2.1", cause))
        }

    private fun recordTls(error: IOException): Pair<NetworkDiagnostic, NetworkDiagnostic> {
        val trace = listener()
        trace.callStart(call)
        trace.secureConnectStart(call)
        trace.callFailed(call, error)
        store.recordApplicationFailure(NetworkService.GEOCODING, error)
        val entries = store.snapshot(NetworkService.GEOCODING)
        return entries.first { it.source == DiagnosticSource.HTTP_CALL } to
            entries.first { it.source == DiagnosticSource.APPLICATION }
    }

    @Test
    fun `validator reasons are preserved in both diagnostic layers`() {
        val reasons: List<Pair<CertPathValidatorException.Reason, TlsFailureReason>> = listOf(
            PKIXReason.NO_TRUST_ANCHOR to TlsFailureReason.NO_TRUST_ANCHOR,
            BasicReason.EXPIRED to TlsFailureReason.EXPIRED,
            BasicReason.NOT_YET_VALID to TlsFailureReason.NOT_YET_VALID,
            BasicReason.REVOKED to TlsFailureReason.REVOKED,
            BasicReason.UNDETERMINED_REVOCATION_STATUS to TlsFailureReason.UNDETERMINED_REVOCATION_STATUS,
            BasicReason.INVALID_SIGNATURE to TlsFailureReason.INVALID_SIGNATURE,
            BasicReason.ALGORITHM_CONSTRAINED to TlsFailureReason.ALGORITHM_CONSTRAINED,
            PKIXReason.NAME_CHAINING to TlsFailureReason.NAME_CHAINING,
            PKIXReason.INVALID_KEY_USAGE to TlsFailureReason.INVALID_KEY_USAGE,
            PKIXReason.INVALID_POLICY to TlsFailureReason.INVALID_POLICY,
            PKIXReason.UNRECOGNIZED_CRIT_EXT to TlsFailureReason.UNRECOGNIZED_CRIT_EXT,
            PKIXReason.NOT_CA_CERT to TlsFailureReason.NOT_CA,
            PKIXReason.PATH_TOO_LONG to TlsFailureReason.PATH_TOO_LONG,
            PKIXReason.INVALID_NAME to TlsFailureReason.INVALID_NAME
        )
        reasons.forEach { (reason, expected) ->
            val validator = CertPathValidatorException("private certificate", null, null, -1, reason)
            val (http, application) = recordTls(handshake(validator))
            val detail = TlsFailureDetail(expected, TlsFailureReasonSource.VALIDATOR_REASON)
            assertEquals(NetworkPhase.TLS, http.phase)
            assertEquals(NetworkPhase.APPLICATION, application.phase)
            assertEquals(detail, http.tlsFailure)
            assertEquals(detail, application.tlsFailure)
        }
    }

    @Test
    fun `recognizes Conscrypt trust anchor failure with unspecified validator reason`() {
        // Reproduces the Android cause chain seen in issue #78; the
        // four-argument constructor does not specify a validation reason.
        val validator = CertPathValidatorException("Trust anchor for certification path not found.", null, null, -1)
        assertEquals(BasicReason.UNSPECIFIED, validator.reason)
        val (http, app) = recordTls(handshake(validator))
        val expected = TlsFailureDetail(TlsFailureReason.NO_TRUST_ANCHOR, TlsFailureReasonSource.KNOWN_PLATFORM_MESSAGE)
        assertEquals(expected, http.tlsFailure)
        assertEquals(expected, app.tlsFailure)
        val report = store.report("1.28.0", 36, false)
        assertTrue(report.startsWith("MeteoCompare network diagnostic v2"))
        assertTrue(report.contains("tlsReason=NO_TRUST_ANCHOR | tlsReasonSource=KNOWN_PLATFORM_MESSAGE"))
        assertFalse(report.contains("Trust anchor for certification path not found."))
        assertFalse(report.contains("private.example"))
        assertFalse(report.contains("192.0.2.1"))
        assertFalse(report.contains("private certificate"))
    }

    @Test
    fun `typed certificate causes provide fallback and explicit validator reasons take precedence`() {
        val reasons = listOf(
            CertificateExpiredException("private expiration date") to TlsFailureReason.EXPIRED,
            CertificateNotYetValidException("private validity date") to TlsFailureReason.NOT_YET_VALID,
            CertificateRevokedException(Date(0L), CRLReason.KEY_COMPROMISE,
                X500Principal("CN=PrivateIssuer"), emptyMap()) to TlsFailureReason.REVOKED
        )
        reasons.forEach { (cause, expected) ->
            val validator = CertPathValidatorException("private validator", cause, null, -1)
            val (http, app) = recordTls(handshake(validator))
            assertEquals(TlsFailureDetail(expected, TlsFailureReasonSource.EXCEPTION_TYPE), http.tlsFailure)
            assertEquals(http.tlsFailure, app.tlsFailure)
        }
        val explicit = CertPathValidatorException("Trust anchor for certification path not found.",
            CertificateExpiredException(), null, -1, BasicReason.INVALID_SIGNATURE)
        val (http, _) = recordTls(handshake(explicit))
        assertEquals(TlsFailureDetail(TlsFailureReason.INVALID_SIGNATURE, TlsFailureReasonSource.VALIDATOR_REASON),
            http.tlsFailure)
        val report = store.report("1.28.0", 36, false)
        assertTrue(report.contains("CertificateExpiredException"))
        assertTrue(report.contains("CertificateNotYetValidException"))
        assertTrue(report.contains("CertificateRevokedException"))
        assertFalse(report.contains("PrivateIssuer"))
        assertFalse(report.contains("private validity date"))
        assertFalse(report.contains("private expiration date"))
    }

    @Test
    fun `unrecognized messages and provider reasons do not leak or invent a TLS cause`() {
        val privateReason = object : CertPathValidatorException.Reason {
            override fun toString(): String = "PrivateProviderReason secret-token"
        }
        val unknownErrors = listOf(
            CertPathValidatorException("Trust anchor for certification path not found. at private.example"),
            CertPathValidatorException("private reason", null, null, -1, privateReason),
            CertificateException("Trust anchor for certification path not found."),
            SSLHandshakeException("no additional certificate details")
        )
        unknownErrors.forEach { error ->
            val (http, app) = recordTls(handshake(error))
            assertEquals(TlsFailureDetail(TlsFailureReason.UNSPECIFIED, TlsFailureReasonSource.UNAVAILABLE), http.tlsFailure)
            assertEquals(http.tlsFailure, app.tlsFailure)
        }
        val report = store.report("1.28.0", 36, false)
        assertTrue(report.contains("tlsReason=UNSPECIFIED | tlsReasonSource=UNAVAILABLE"))
        listOf("private.example", "PrivateProviderReason", "secret-token", "private reason",
            "Trust anchor for certification path not found.").forEach { assertFalse(it, report.contains(it)) }
    }

    @Test
    fun `peer verification failure does not infer a hostname mismatch`() {
        val (http, app) = recordTls(SSLPeerUnverifiedException("Hostname private.example not verified"))
        assertEquals(TlsFailureDetail(TlsFailureReason.PEER_UNVERIFIED, TlsFailureReasonSource.EXCEPTION_TYPE), http.tlsFailure)
        assertEquals(http.tlsFailure, app.tlsFailure)
        assertFalse(store.report("1.28.0", 36, false).contains("private.example"))
    }

    @Test
    fun `non TLS records do not have a TLS reason`() {
        val trace = listener()
        trace.callStart(call)
        trace.dnsStart(call, "private.example")
        trace.callFailed(call, UnknownHostException("private"))
        store.recordApplicationFailure(NetworkService.GEOCODING, SocketTimeoutException())
        store.record(NetworkDiagnostic(NetworkService.FORECAST, DiagnosticSource.HTTP_CALL,
            NetworkPhase.COMPLETE, status = 200, tls = "TLSv1.3"))
        assertTrue(store.snapshot().all { it.tlsFailure == null })
        val report = store.report("1.28.0", 36, false)
        assertTrue(report.contains("TLS=TLSv1.3"))
        assertFalse(report.contains("tlsReason="))
        assertFalse(report.contains("tlsReasonSource="))
    }

    @Test
    fun `a response with an HTTP error includes code protocol and elapsed time`() {
        var clock = 0L
        val trace = NetworkDiagnosticListener(NetworkService.GEOCODING, store) { clock }
        trace.callStart(call)
        trace.responseHeadersEnd(call, response(503))
        clock = 18_000_000L
        trace.callEnd(call)
        trace.callFailed(call, IOException("duplicate terminal event"))
        val entry = store.snapshot().single()
        assertEquals(NetworkErrorCategory.HTTP, entry.category)
        assertEquals(503, entry.status)
        assertEquals(NetworkPhase.COMPLETE, entry.phase)
        assertEquals("h2", entry.protocol)
        assertEquals(18L, entry.elapsedMs)
    }

    @Test
    fun `retry or redirect clears the preceding response status`() {
        val trace = listener()
        trace.callStart(call)
        trace.responseHeadersEnd(call, response(302))
        trace.requestHeadersStart(call)
        trace.requestHeadersEnd(call, request)
        trace.callFailed(call, SocketTimeoutException())
        assertNull(store.snapshot().single().status)
        assertEquals(NetworkPhase.RESPONSE_HEADERS, store.snapshot().single().phase)
    }

    @Test
    fun `normal cancellations are ignored but call timeout is retained`() {
        val cancelled = listener()
        cancelled.callStart(call)
        cancelled.canceled(call)
        cancelled.callFailed(call, IOException("Canceled"))
        store.recordApplicationFailure(NetworkService.GEOCODING, CancellationException())
        assertTrue(store.snapshot().isEmpty())

        val timeout = listener()
        timeout.callStart(call)
        timeout.dnsStart(call, "private.example")
        timeout.canceled(call)
        timeout.callFailed(call, InterruptedIOException("timeout"))
        assertEquals(NetworkErrorCategory.TIMEOUT, store.snapshot().single().category)
        assertEquals(NetworkPhase.DNS, store.snapshot().single().phase)
    }

    @Test
    fun `application parsing and offline failures are recorded without a network call`() {
        store.recordOffline(NetworkService.GEOCODING)
        store.recordApplicationFailure(NetworkService.FORECAST, SerializationException("secret"))
        val parsing = store.snapshot(NetworkService.FORECAST).single()
        assertEquals(DiagnosticSource.APPLICATION, parsing.source)
        assertEquals(NetworkErrorCategory.INVALID_RESPONSE, parsing.category)
        assertEquals(NetworkPhase.APPLICATION, parsing.phase)
        val offline = store.snapshot(NetworkService.GEOCODING).single()
        assertEquals(NetworkErrorCategory.OFFLINE, offline.category)
        assertEquals(NetworkPhase.BEFORE_REQUEST, offline.phase)
    }

    @Test
    fun `buffers are bounded per service and successful background calls preserve failures`() {
        NetworkService.entries.forEach { service ->
            repeat(60) {
                store.record(NetworkDiagnostic(service, DiagnosticSource.HTTP_CALL, NetworkPhase.COMPLETE, status = 200))
                store.record(NetworkDiagnostic(service, DiagnosticSource.HTTP_CALL, NetworkPhase.DNS, NetworkErrorCategory.DNS))
                store.recordOffline(service)
            }
        }
        repeat(1000) {
            store.record(NetworkDiagnostic(NetworkService.FORECAST, DiagnosticSource.HTTP_CALL, NetworkPhase.COMPLETE, status = 200))
        }
        assertEquals(NetworkService.entries.size * 10, store.snapshot().size)
        val geocoding = store.snapshot(NetworkService.GEOCODING)
        assertEquals(10, geocoding.size)
        assertEquals(4, geocoding.count { it.category == NetworkErrorCategory.DNS })
        assertEquals(4, geocoding.count { it.category == NetworkErrorCategory.OFFLINE })
        assertEquals(2, geocoding.count { it.category == null })
    }

    @Test
    fun `release report omits request URLs queries IPs raw exception text and body`() {
        val trace = listener()
        trace.callStart(call)
        trace.dnsStart(call, "private.example")
        trace.callFailed(call, UnknownHostException("PrivateCity 48.12345 192.0.2.1 https://private.example"))
        store.recordApplicationFailure(
            NetworkService.FORECAST,
            SerializationException("secret body token abcdef")
        )
        val report = store.report("1.27", 36, false)
        assertTrue(report.contains("App: 1.27 (release)"))
        assertTrue(report.contains("Android API: 36"))
        assertTrue(report.contains("GEOCODING | HTTP_CALL | DNS | phase=DNS"))
        assertTrue(report.contains("UnknownHostException"))
        assertTrue(report.contains("SerializationException"))
        listOf("PrivateCity", "48.12345", "192.0.2.1", "https://", "private.example", "secret body", "abcdef")
            .forEach { assertFalse(it, report.contains(it)) }
        assertFalse(store.report("1.27", 36, false, NetworkService.GEOCODING).contains("FORECAST"))
    }

    @Test
    fun `platform security failure has a fixed safe exception label`() {
        val privateMessage = "Permission denied for private.example at 192.0.2.1"
        store.recordApplicationFailure(NetworkService.GEOCODING, SecurityException(privateMessage))
        val report = store.report("1.28.0", 36, false)
        assertTrue(report.contains("SecurityException"))
        assertFalse(report.contains(privateMessage))
        assertFalse(report.contains("private.example"))
        assertFalse(report.contains("192.0.2.1"))
    }

    @Test
    fun `factory tracks approved hosts and never starts a new call`() {
        val client = OkHttpClient.Builder()
            .eventListenerFactory(NetworkDiagnosticListener.factory(store))
            .addInterceptor { throw UnknownHostException("secret") }
            .build()
        listOf(
            "https://geocoding-api.open-meteo.com/v1/search?name=secret",
            "https://geocoding-api.open-meteo.com.example.net/",
            "https://tile.openstreetmap.org/0/0/0.png"
        ).forEach { url ->
            try {
                client.newCall(Request.Builder().url(url).build()).execute().close()
                fail("Expected the fake interceptor to fail")
            } catch (_: UnknownHostException) {
                // No DNS, sockets or actual network access in this test.
            }
        }
        assertEquals(NetworkService.GEOCODING, store.snapshot().single().service)
    }

    private fun response(code: Int): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_2)
        .code(code)
        .message("test")
        .body("private response".toResponseBody())
        .build()
}
