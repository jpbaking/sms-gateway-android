package io.github.jpbaking.smsgateway.companion

import io.github.jpbaking.smsgateway.companion.data.CompanionBackupCodec
import io.github.jpbaking.smsgateway.companion.data.CompanionBackupSnapshot
import io.github.jpbaking.smsgateway.companion.data.GatewayConfigSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionBackupCodecTest {
    @Test
    fun roundTripsCompanionBackupSnapshot() {
        val original = CompanionBackupSnapshot(
            gateway = GatewayConfigSnapshot(
                baseUrl = "https://sms.example.com",
                apiKey = "sgw_secret_api_key",
                pinnedSha256 = "ab".repeat(32),
                accessClientId = "id.access",
                accessClientSecret = "secret",
            ),
            readBaseline = 1_700_000_000_000L,
            readUpTo = mapOf("+15551234567" to 1_700_000_123_000L),
        )

        val decoded = CompanionBackupCodec.decode(CompanionBackupCodec.encode(original))
        assertEquals(original, decoded)
    }
}
