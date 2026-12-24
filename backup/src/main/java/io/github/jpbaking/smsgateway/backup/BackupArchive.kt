package io.github.jpbaking.smsgateway.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Identifies which app produced a backup archive so backups cannot be restored into the wrong app. */
object BackupAppTag {
    const val GATEWAY = "gateway"
    const val COMPANION = "companion"
}

/** Metadata stored as `manifest.json` inside every backup `.zip`. */
@Serializable
data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val app: String,
    val appVersion: String,
    val createdAtMs: Long,
    val reason: String = "manual",
    val encrypted: Boolean = false,
    val summary: String = "",
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

data class ParsedBackupArchive(
    val manifest: BackupManifest,
    val dataJson: String,
)

class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Reads and writes unencrypted `.zip` backup archives containing `manifest.json` and `data.json`.
 */
object BackupArchive {
    const val MANIFEST_ENTRY = "manifest.json"
    const val DATA_ENTRY = "data.json"
    const val MIME_ZIP = "application/zip"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun writeZip(output: OutputStream, manifest: BackupManifest, dataJson: String) {
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry(DATA_ENTRY))
            zip.write(dataJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    fun toZipBytes(manifest: BackupManifest, dataJson: String): ByteArray =
        ByteArrayOutputStream().also { writeZip(it, manifest, dataJson) }.toByteArray()

    fun readZip(input: InputStream, expectedAppTag: String): ParsedBackupArchive {
        var manifestRaw: String? = null
        var dataRaw: String? = null

        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    when (entry.name) {
                        MANIFEST_ENTRY -> manifestRaw = zip.readBytes().toString(Charsets.UTF_8)
                        DATA_ENTRY -> dataRaw = zip.readBytes().toString(Charsets.UTF_8)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val manifestText = manifestRaw
            ?: throw BackupException("Not a valid backup file (missing $MANIFEST_ENTRY).")
        val dataText = dataRaw
            ?: throw BackupException("Not a valid backup file (missing $DATA_ENTRY).")

        val manifest = try {
            json.decodeFromString<BackupManifest>(manifestText)
        } catch (e: Exception) {
            throw BackupException("Could not read backup manifest.", e)
        }

        if (manifest.app != expectedAppTag) {
            val foundLabel = when (manifest.app) {
                BackupAppTag.GATEWAY -> "SMS Gateway"
                BackupAppTag.COMPANION -> "Gateway SMS Companion"
                else -> manifest.app
            }
            throw BackupException("This backup belongs to $foundLabel and cannot be restored into this app.")
        }

        if (manifest.formatVersion > BackupManifest.CURRENT_FORMAT_VERSION) {
            throw BackupException(
                "Backup format v${manifest.formatVersion} is newer than this app supports " +
                    "(v${BackupManifest.CURRENT_FORMAT_VERSION}). Update the app first.",
            )
        }

        return ParsedBackupArchive(manifest = manifest, dataJson = dataText)
    }

    fun readZipBytes(bytes: ByteArray, expectedAppTag: String): ParsedBackupArchive =
        readZip(ByteArrayInputStream(bytes), expectedAppTag)
}
