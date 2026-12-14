package io.github.jpbaking.smsgateway.companion

import io.github.jpbaking.smsgateway.companion.api.ApiException
import io.github.jpbaking.smsgateway.companion.api.GatewayClient
import io.github.jpbaking.smsgateway.companion.api.GatewayConfig
import io.github.jpbaking.smsgateway.companion.api.SendRequest
import io.github.jpbaking.smsgateway.companion.api.StreamSignal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GatewayClientTest {
    private val gateway = MockWebServer()
    private val elsewhere = MockWebServer()

    @After
    fun stop() {
        gateway.shutdown()
        elsewhere.shutdown()
    }

    private fun baseUrl(): String = gateway.url("/").toString().trimEnd('/')

    private fun messageJson(id: String = "m1") =
        """{"id":"$id","direction":"out","phoneNumber":"+15551234567","body":"hi","subscriptionId":1,"simSlot":0,""" +
            """"status":"queued","parts":1,"partsSent":0,"partsDelivered":0,"error":null,"createdAt":1,"updatedAt":1}"""

    @Test
    fun `a redirect is an error and credentials go nowhere else`(): Unit = runBlocking {
        elsewhere.enqueue(MockResponse().setBody("[]"))
        elsewhere.start()
        gateway.enqueue(
            MockResponse().setResponseCode(302).setHeader("Location", elsewhere.url("/api/v1/sims").toString()),
        )
        gateway.start()
        val client = GatewayClient(
            GatewayConfig(
                baseUrl = baseUrl(),
                apiKey = "secret-key",
                pinnedSha256 = null,
                accessClientId = "cid.access",
                accessClientSecret = "csec",
            ),
        )

        try {
            client.sims()
            fail("A redirect must not be followed")
        } catch (e: ApiException) {
            assertEquals(302, e.code)
            assertFalse(e.accessRefused)
            assertTrue(e.message.orEmpty().contains("redirect"))
        }
        val req = gateway.takeRequest()
        assertEquals("secret-key", req.getHeader("X-API-Key"))
        assertEquals("cid.access", req.getHeader("CF-Access-Client-Id"))
        assertEquals("csec", req.getHeader("CF-Access-Client-Secret"))
        assertEquals(0, elsewhere.requestCount)
    }

    @Test
    fun `sends Cloudflare Access headers on every call type when configured`(): Unit = runBlocking {
        gateway.enqueue(MockResponse().setBody("""{"status":"ok","version":"1.0.0"}"""))
        gateway.enqueue(MockResponse().setBody("[]"))
        gateway.enqueue(MockResponse().setBody("""{"items":[],"limit":10,"offset":0}"""))
        gateway.enqueue(MockResponse().setResponseCode(202).setBody(messageJson()))
        gateway.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(": ping\n\n"),
        )
        gateway.start()

        val client = GatewayClient(
            GatewayConfig(
                baseUrl = baseUrl(),
                apiKey = "secret-key",
                pinnedSha256 = null,
                accessClientId = " id-123.access ",
                accessClientSecret = " sec-456 ",
            ),
        )

        client.health()
        client.sims()
        client.messages(10, 0)
        client.send(SendRequest(to = "+15551234567", body = "hi"))
        assertEquals(StreamSignal.Open, client.events(null).first())

        repeat(5) {
            val req = gateway.takeRequest()
            assertEquals("id-123.access", req.getHeader("CF-Access-Client-Id"))
            assertEquals("sec-456", req.getHeader("CF-Access-Client-Secret"))
        }
    }

    @Test
    fun `omits Cloudflare Access headers when unset or incomplete`(): Unit = runBlocking {
        gateway.enqueue(MockResponse().setBody("[]"))
        gateway.enqueue(MockResponse().setBody("[]"))
        gateway.start()

        GatewayClient(GatewayConfig(baseUrl(), "secret-key", null)).sims()
        GatewayClient(
            GatewayConfig(baseUrl(), "secret-key", null, accessClientId = "only-id.access", accessClientSecret = ""),
        ).sims()

        repeat(2) {
            val req = gateway.takeRequest()
            assertNull(req.getHeader("CF-Access-Client-Id"))
            assertNull(req.getHeader("CF-Access-Client-Secret"))
        }
    }

    @Test
    fun `maps Cloudflare Access redirect refusal to an Access error`(): Unit = runBlocking {
        gateway.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://myteam.cloudflareaccess.com/cdn-cgi/access/login/sms.example.com"),
        )
        gateway.start()
        val client = GatewayClient(GatewayConfig(baseUrl(), "secret-key", null))

        try {
            client.sims()
            fail("Expected Access refusal")
        } catch (e: ApiException) {
            assertEquals(302, e.code)
            assertTrue(e.accessRefused)
            assertTrue(e.message.orEmpty().contains("Cloudflare Access"))
        }
    }

    @Test
    fun `maps Cloudflare Access HTML 403 to an Access error`(): Unit = runBlocking {
        gateway.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("Content-Type", "text/html; charset=UTF-8")
                .setBody("<html><body>Access denied</body></html>"),
        )
        gateway.start()
        val client = GatewayClient(GatewayConfig(baseUrl(), "secret-key", null))

        try {
            client.sims()
            fail("Expected Access refusal")
        } catch (e: ApiException) {
            assertEquals(403, e.code)
            assertTrue(e.accessRefused)
            assertTrue(e.message.orEmpty().contains("Cloudflare Access"))
        }
    }

    @Test
    fun `keeps gateway 403 errors distinct from Cloudflare Access refusals`(): Unit = runBlocking {
        gateway.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":"needs the 'send' scope","scope":"send"}"""),
        )
        gateway.enqueue(MockResponse().setResponseCode(403))
        gateway.start()
        val client = GatewayClient(GatewayConfig(baseUrl(), "secret-key", null))

        try {
            client.sims()
            fail("Expected JSON 403")
        } catch (e: ApiException) {
            assertEquals(403, e.code)
            assertFalse(e.accessRefused)
            assertEquals("needs the 'send' scope", e.message)
        }

        try {
            client.sims()
            fail("Expected empty 403")
        } catch (e: ApiException) {
            assertEquals(403, e.code)
            assertFalse(e.accessRefused)
            assertEquals("The gateway answered 403", e.message)
        }
    }
}
