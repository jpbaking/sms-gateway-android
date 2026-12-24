package io.github.jpbaking.smsgateway.updater

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Metadata for a published GitHub release and the matching APK asset for one of the apps. */
@Serializable
data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val htmlUrl: String,
    val notes: String,
    val assetName: String,
    val assetUrl: String,
    val assetSizeBytes: Long,
    val expectedSha256: String?,
)

sealed interface LatestReleaseResult {
    data class Found(val release: ReleaseInfo) : LatestReleaseResult
    data object NoPublishedRelease : LatestReleaseResult
}

/** User-facing update failure (network, rate limit, missing asset, checksum mismatch, etc.). */
class UpdateException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Talks to the GitHub Releases API to find the latest published (non-draft, non-prerelease) release
 * and downloads its APK, verified against the SHA-256 in `SHA256SUMS.txt`.
 */
class GitHubReleaseClient(
    private val userAgent: String,
    private val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    private val allowCleartext: Boolean = false,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Fetches `/repos/{owner}/{repo}/releases/latest`, which GitHub restricts to the latest
     * published, non-draft, non-prerelease release.
     */
    suspend fun fetchLatestRelease(
        owner: String,
        repo: String,
        apkAssetPrefix: String,
    ): LatestReleaseResult = withContext(Dispatchers.IO) {
        val url = "${apiBaseUrl.trimEnd('/')}/repos/$owner/$repo/releases/latest"
        val (code, body, rateLimitRemaining) = getText(url, githubApi = true)
        when (code) {
            HttpURLConnection.HTTP_NOT_FOUND -> return@withContext LatestReleaseResult.NoPublishedRelease
            HttpURLConnection.HTTP_FORBIDDEN, 429 -> {
                val msg = if (rateLimitRemaining == "0" || code == 429) {
                    "GitHub rate limit reached. Try again later."
                } else {
                    "GitHub refused the request (HTTP $code)."
                }
                throw UpdateException(msg)
            }
            !in 200..299 -> throw UpdateException("GitHub returned HTTP $code.")
        }

        val dto = try {
            json.decodeFromString<GitHubReleaseDto>(body)
        } catch (e: Exception) {
            throw UpdateException("Could not read GitHub release response.", e)
        }

        // Defense in depth: /releases/latest already excludes drafts and prereleases,
        // but reject them explicitly if ever returned.
        if (dto.draft || dto.prerelease) {
            return@withContext LatestReleaseResult.NoPublishedRelease
        }

        val apkAsset = dto.assets.firstOrNull { asset ->
            asset.name.startsWith(apkAssetPrefix) && asset.name.endsWith(".apk")
        } ?: throw UpdateException(
            "Release ${dto.tagName} does not contain an APK starting with \"$apkAssetPrefix\".",
        )

        val expectedSha256 = dto.assets
            .firstOrNull { it.name.equals(SHA256SUMS_NAME, ignoreCase = true) }
            ?.let { checksumAsset ->
                val (sumCode, sumBody, _) = getText(checksumAsset.downloadUrl, githubApi = false)
                if (sumCode !in 200..299) {
                    throw UpdateException("Could not read the release's checksums (HTTP $sumCode).")
                }
                parseSha256Sums(sumBody)[apkAsset.name]
            }

        LatestReleaseResult.Found(
            ReleaseInfo(
                tagName = dto.tagName,
                versionName = dto.tagName.trim().removePrefix("v").removePrefix("V"),
                htmlUrl = dto.htmlUrl,
                notes = dto.body.orEmpty().trim(),
                assetName = apkAsset.name,
                assetUrl = apkAsset.downloadUrl,
                assetSizeBytes = apkAsset.size,
                expectedSha256 = expectedSha256,
            ),
        )
    }

    /**
     * Downloads [url] to [destination], reporting progress via [onProgress], and verifies its
     * SHA-256. Refuses to download without an [expectedSha256] to compare with. Returns true.
     */
    suspend fun downloadApk(
        url: String,
        destination: File,
        expectedSha256: String?,
        fallbackTotalBytes: Long = -1L,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        if (expectedSha256 == null) {
            throw UpdateException("This release has no SHA-256 checksum for the APK. Open the release page instead.")
        }
        destination.parentFile?.mkdirs()
        val tempFile = File(destination.parentFile, "${destination.name}.tmp")
        tempFile.delete()

        val conn = openFollowingRedirects(url, githubApi = false)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw UpdateException("Download failed (HTTP $code).")
            }
            val headerLen = conn.contentLengthLong
            val totalBytes = if (headerLen > 0L) headerLen else fallbackTotalBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            conn.inputStream.use { input ->
                tempFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, totalBytes)
                    }
                    output.flush()
                }
            }

            if (downloaded == 0L) {
                tempFile.delete()
                throw UpdateException("Downloaded file was empty.")
            }

            val actualSha256 = digest.digest().toHex()
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                tempFile.delete()
                throw UpdateException("Downloaded APK failed SHA-256 checksum verification.")
            }

            if (destination.exists()) destination.delete()
            if (!tempFile.renameTo(destination)) {
                tempFile.copyTo(destination, overwrite = true)
                tempFile.delete()
            }
            true
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            if (e is UpdateException) throw e
            throw UpdateException(e.message ?: "Download failed.", e)
        } finally {
            conn.disconnect()
        }
    }

    private data class TextResponse(val code: Int, val body: String, val rateLimitRemaining: String?)

    private fun getText(url: String, githubApi: Boolean): TextResponse {
        val conn = openFollowingRedirects(url, githubApi)
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            TextResponse(code, body, conn.getHeaderField("X-RateLimit-Remaining"))
        } finally {
            conn.disconnect()
        }
    }

    private fun openFollowingRedirects(initialUrl: String, githubApi: Boolean): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val parsed = URL(currentUrl)
            if (!allowCleartext && !parsed.protocol.equals("https", ignoreCase = true)) {
                throw UpdateException("Refusing insecure non-HTTPS URL: $currentUrl")
            }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                if (githubApi) {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw UpdateException("Redirect without Location header (HTTP $code).")
                }
                currentUrl = URL(parsed, location).toString()
            } else {
                return conn
            }
        }
        throw UpdateException("Too many redirects while contacting GitHub.")
    }

    @Serializable
    private data class GitHubReleaseDto(
        @SerialName("tag_name") val tagName: String,
        @SerialName("html_url") val htmlUrl: String = "",
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GitHubAssetDto> = emptyList(),
    )

    @Serializable
    private data class GitHubAssetDto(
        val name: String,
        @SerialName("browser_download_url") val downloadUrl: String,
        val size: Long = -1L,
    )

    companion object {
        const val DEFAULT_API_BASE_URL = "https://api.github.com"
        const val SHA256SUMS_NAME = "SHA256SUMS.txt"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        /** Parses `sha256sum` output lines (`<64-hex>  <filename>`) into a filename -> hex map. */
        fun parseSha256Sums(text: String): Map<String, String> = buildMap {
            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val sep = line.indexOfFirst { it.isWhitespace() }
                if (sep != 64) continue
                val hash = line.substring(0, sep)
                if (!hash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) continue
                val name = line.substring(sep).trim().removePrefix("*").substringAfterLast('/')
                if (name.isNotEmpty()) put(name, hash.lowercase())
            }
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
