package io.github.jpbaking.smsgateway.companion

import io.github.jpbaking.smsgateway.companion.api.GatewayClient
import io.github.jpbaking.smsgateway.companion.api.Tls
import java.io.IOException
import java.net.InetAddress
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Certificate pinning over real HTTPS connections to a server on this machine. */
class TlsPinningTest {
    private val gateway = MockWebServer()

    @After
    fun stop() {
        gateway.shutdown()
    }

    @Test
    fun `accepts the pinned self-signed certificate`() {
        val cert = selfSigned(HOST)
        serve(cert)

        assertAccepted(pin = Tls.fingerprint(cert.certificate))
    }

    @Test
    fun `accepts the pinned certificate when the host name is not in it`() {
        val cert = selfSigned("gateway.example")
        serve(cert)

        assertAccepted(pin = Tls.fingerprint(cert.certificate))
    }

    @Test
    fun `refuses a different self-signed certificate`() {
        serve(selfSigned(HOST))

        assertRefused(pin = Tls.fingerprint(selfSigned(HOST).certificate))
    }

    @Test
    fun `refuses a self-signed certificate when nothing is pinned`() {
        serve(selfSigned(HOST))

        assertRefused(pin = null)
    }

    @Test
    fun `refuses another certificate from the CA that signed the pinned one`() {
        val ca = HeldCertificate.Builder().certificateAuthority(0).build()
        val pinned = HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName(HOST).build()
        val other = HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName(HOST).build()
        serve(other, ca.certificate)

        assertRefused(pin = Tls.fingerprint(pinned.certificate))
    }

    @Test
    fun `reads the certificate of a gateway nobody trusts yet`() {
        val cert = selfSigned("gateway.example")
        serve(cert)

        assertEquals(cert.certificate, readCertificate("https://127.0.0.1:${gateway.port}"))
    }

    @Test
    fun `reads the gateway's own certificate, not its issuer's`() {
        val ca = HeldCertificate.Builder().certificateAuthority(0).build()
        val cert = HeldCertificate.Builder().signedBy(ca).addSubjectAlternativeName(HOST).build()
        serve(cert, ca.certificate)

        assertEquals(cert.certificate, readCertificate("https://127.0.0.1:${gateway.port}"))
    }

    @Test
    fun `says so when there is no certificate to read`() {
        gateway.enqueue(MockResponse().setBody("ok"))
        gateway.start(InetAddress.getByName("127.0.0.1"), 0)

        val error = assertThrows(IOException::class.java) { readCertificate("http://127.0.0.1:${gateway.port}") }
        assertTrue("$error", error.message.orEmpty().contains("didn't present a certificate"))
    }

    private fun readCertificate(url: String): X509Certificate = runBlocking { GatewayClient.fetchCertificate(url) }

    private fun selfSigned(name: String): HeldCertificate =
        HeldCertificate.Builder().addSubjectAlternativeName(name).build()

    private fun serve(cert: HeldCertificate, vararg intermediates: X509Certificate) {
        val certificates = HandshakeCertificates.Builder().heldCertificate(cert, *intermediates).build()
        gateway.useHttps(certificates.sslSocketFactory(), false)
        gateway.enqueue(MockResponse().setBody("ok"))
        gateway.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    // "localhost" can also mean ::1, where nothing listens. That failure would hide the TLS one.
    private fun client(pin: String?): OkHttpClient =
        Tls.apply(OkHttpClient.Builder().dns { listOf(InetAddress.getByName("127.0.0.1")) }, pin).build()

    private fun request(): Request = Request.Builder().url("https://$HOST:${gateway.port}/health").build()

    private fun assertAccepted(pin: String) {
        client(pin).newCall(request()).execute().use { response ->
            assertEquals("ok", response.body.string())
        }
        assertEquals(1, gateway.requestCount)
    }

    /**
     * The certificate itself must be what is refused. A failed host name check is an SSL exception
     * too (SSLPeerUnverifiedException), and would hide a trust manager that accepts anything.
     */
    private fun assertRefused(pin: String?) {
        val error = assertThrows(SSLHandshakeException::class.java) {
            client(pin).newCall(request()).execute().close()
        }
        assertTrue("$error", generateSequence<Throwable>(error) { it.cause }.any { it is CertificateException })
        assertEquals("No request, and so no API key, may reach the server", 0, gateway.requestCount)
    }

    private companion object {
        const val HOST = "localhost"
    }
}
