package io.github.jpbaking.smsgateway.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupArchiveTest {
    @Test
    fun roundTripsGatewayArchive() {
        val manifest = BackupManifest(
            app = BackupAppTag.GATEWAY,
            appVersion = "1.0.0",
            createdAtMs = 1_700_000_000_000L,
            reason = "manual",
            summary = "12 messages, 2 webhooks, 1 API key",
        )
        val dataJson = """{"port":8080,"messages":[]}"""

        val zipBytes = BackupArchive.toZipBytes(manifest, dataJson)
        val parsed = BackupArchive.readZipBytes(zipBytes, BackupAppTag.GATEWAY)

        assertEquals(manifest, parsed.manifest)
        assertEquals(dataJson, parsed.dataJson)
    }

    @Test
    fun rejectsArchiveFromWrongApp() {
        val manifest = BackupManifest(
            app = BackupAppTag.GATEWAY,
            appVersion = "1.0.0",
            createdAtMs = 1_700_000_000_000L,
        )
        val zipBytes = BackupArchive.toZipBytes(manifest, "{}")

        var rejected = false
        try {
            BackupArchive.readZipBytes(zipBytes, BackupAppTag.COMPANION)
        } catch (e: BackupException) {
            rejected = e.message?.contains("SMS Gateway") == true
        }
        assertTrue(rejected)
    }

    @Test
    fun rejectsNewerUnsupportedFormatVersion() {
        val manifest = BackupManifest(
            formatVersion = BackupManifest.CURRENT_FORMAT_VERSION + 1,
            app = BackupAppTag.COMPANION,
            appVersion = "2.0.0",
            createdAtMs = 1_700_000_000_000L,
        )
        val zipBytes = BackupArchive.toZipBytes(manifest, "{}")

        var rejected = false
        try {
            BackupArchive.readZipBytes(zipBytes, BackupAppTag.COMPANION)
        } catch (e: BackupException) {
            rejected = e.message?.contains("newer than this app supports") == true
        }
        assertTrue(rejected)
    }

    @Test
    fun prunesOldestBackupsAndIgnoresUnrelatedFiles() {
        assertTrue(BackupStore.isManagedBackupFile("sms-gateway-backup-20261215-100000-manual.zip", "sms-gateway-backup"))
        assertFalse(BackupStore.isManagedBackupFile("gateway-sms-companion-backup-20261215-100000-manual.zip", "sms-gateway-backup"))
        assertFalse(BackupStore.isManagedBackupFile("notes.txt", "sms-gateway-backup"))

        val files = listOf(
            "sms-gateway-backup-20261210-100000-scheduled.zip" to 10L,
            "sms-gateway-backup-20261211-100000-scheduled.zip" to 20L,
            "sms-gateway-backup-20261212-100000-preupdate.zip" to 30L,
            "sms-gateway-backup-20261213-100000-manual.zip" to 40L,
            "sms-gateway-backup-20261214-100000-scheduled.zip" to 50L,
        )
        val toDelete = BackupStore.selectFilesToPrune(files, keepLast = 3)
        assertEquals(
            listOf(
                "sms-gateway-backup-20261211-100000-scheduled.zip",
                "sms-gateway-backup-20261210-100000-scheduled.zip",
            ),
            toDelete,
        )
    }
}
