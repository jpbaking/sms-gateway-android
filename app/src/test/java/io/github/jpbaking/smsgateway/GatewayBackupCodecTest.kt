package io.github.jpbaking.smsgateway.data

import io.github.jpbaking.smsgateway.backup.BackupException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    private fun message(status: MessageStatus, error: String? = null) = MessageSnapshot(
        id = "m", direction = Direction.OUT.name, phoneNumber = "+15551234567", body = "Hi",
        subscriptionId = 1, simSlot = 0, status = status.name, error = error, createdAt = 1L, updatedAt = 1L,
    )

    @Test
    fun aMessageStillBeingSentIsNotSentAgainAfterARestore() {
        for (status in listOf(MessageStatus.QUEUED, MessageStatus.SENDING)) {
            val restored = message(status).toEntity()
            assertEquals(MessageStatus.FAILED, restored.status)
            assertEquals(UNFINISHED_ERROR, restored.error)
        }
    }

    @Test
    fun aFinishedMessageKeepsItsStatusAndError() {
        assertEquals(MessageStatus.DELIVERED, message(MessageStatus.DELIVERED).toEntity().status)
        assertNull(message(MessageStatus.DELIVERED).toEntity().error)
        assertEquals("No service", message(MessageStatus.FAILED, "No service").toEntity().error)
    }

    @Test
    fun refusesPortsTheServerCouldNotUse() {
        val good = GatewaySettingsSnapshot()
        GatewayBackupCodec.validate(good)
        // Only matters with HTTPS on, and then the settings screen refuses it too.
        GatewayBackupCodec.validate(good.copy(port = 8443, httpsPort = 8443))
        for (bad in listOf(
            good.copy(port = 80),
            good.copy(httpsPort = 70_000),
            good.copy(httpsEnabled = true, port = 8443, httpsPort = 8443),
        )) {
            assertThrows(BackupException::class.java) { GatewayBackupCodec.validate(bad) }
        }
    }
}
