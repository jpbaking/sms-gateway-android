package io.github.jpbaking.smsgateway.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayBackupCodecTest {
    @Test
    fun roundTripsGatewayBackupSnapshot() {
        val original = GatewayBackupSnapshot(
            settings = GatewaySettingsSnapshot(
                port = 9090,
                autoStart = true,
                tunnelEnabled = true,
                tunnelToken = "cf-secret-token",
                tunnelHostname = "sms.example.com",
                httpsEnabled = true,
                httpsPort = 8443,
            ),
            messages = listOf(
                MessageSnapshot(
                    id = "m1",
                    direction = Direction.IN.name,
                    phoneNumber = "+15551234567",
                    body = "Hello world",
                    subscriptionId = 1,
                    simSlot = 0,
                    status = MessageStatus.RECEIVED.name,
                    createdAt = 1000L,
                    updatedAt = 1000L,
                ),
            ),
            webhooks = listOf(
                WebhookSnapshot(
                    id = "w1",
                    url = "https://hooks.example.com/sms",
                    events = "sms:received",
                    secret = "whsec_plain",
                    createdAt = 2000L,
                    headers = listOf(StoredHeader("Authorization", "Bearer tok", isSecret = true)),
                ),
            ),
            apiKeys = listOf(
                ApiKeySnapshot(
                    id = "k1",
                    name = "Companion",
                    keyHash = "a".repeat(64),
                    keyPrefix = "sgw_1234",
                    createdAt = 3000L,
                    scopes = "send,read,events",
                ),
            ),
        )

        val decoded = GatewayBackupCodec.decode(GatewayBackupCodec.encode(original))
        assertEquals(original, decoded)
    }
}
