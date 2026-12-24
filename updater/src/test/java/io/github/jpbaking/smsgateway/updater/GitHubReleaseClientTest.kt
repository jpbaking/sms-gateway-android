package io.github.jpbaking.smsgateway.updater

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class GitHubReleaseClientTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var client: GitHubReleaseClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = GitHubReleaseClient(
            userAgent = "sms-gateway-android/test",
            apiBaseUrl = server.url("").toString().trimEnd('/'),
            allowCleartext = true,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun parsesSha256Sums() {
        val gwHash = "a".repeat(64)
        val compHash = "B".repeat(64)
        val parsed = GitHubReleaseClient.parseSha256Sums(
            """
            $gwHash  sms-gateway-v1.0.0.apk
            $compHash *gateway-sms-companion-v1.0.0.apk
            # comment line
            malformed line
            """.trimIndent(),
        )
        assertEquals(gwHash, parsed["sms-gateway-v1.0.0.apk"])
        assertEquals(compHash.lowercase(), parsed["gateway-sms-companion-v1.0.0.apk"])
        assertEquals(2, parsed.size)
    }

    @Test
    fun fetchesLatestReleaseAndMatchesAppSpecificApkWithChecksum() = runBlocking {
        val apkBytes = "fake-apk-payload-bytes".toByteArray()
        val expectedHash = sha256(apkBytes)
        val base = server.url("").toString().trimEnd('/')

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "tag_name": "v1.2.0",
                  "html_url": "https://github.com/jpbaking/sms-gateway-android/releases/tag/v1.2.0",
                  "body": "Bug fixes and improvements",
                  "draft": false,
                  "prerelease": false,
                  "assets": [
                    {
                      "name": "sms-gateway-v1.2.0.apk",
                      "browser_download_url": "$base/download/sms-gateway-v1.2.0.apk",
                      "size": ${apkBytes.size}
                    },
                    {
                      "name": "gateway-sms-companion-v1.2.0.apk",
                      "browser_download_url": "$base/download/gateway-sms-companion-v1.2.0.apk",
                      "size": ${apkBytes.size}
                    },
                    {
                      "name": "SHA256SUMS.txt",
                      "browser_download_url": "$base/download/SHA256SUMS.txt",
                      "size": 120
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                "$expectedHash  sms-gateway-v1.2.0.apk\n",
            ),
        )

        val result = client.fetchLatestRelease(
            owner = "jpbaking",
            repo = "sms-gateway-android",
            apkAssetPrefix = AppUpdater.GATEWAY_APK_PREFIX,
        )
        assertTrue(result is LatestReleaseResult.Found)
        val release = (result as LatestReleaseResult.Found).release
        assertEquals("v1.2.0", release.tagName)
        assertEquals("1.2.0", release.versionName)
        assertEquals("sms-gateway-v1.2.0.apk", release.assetName)
        assertEquals(expectedHash, release.expectedSha256)
        assertEquals("Bug fixes and improvements", release.notes)
    }

    @Test
    fun returnsNoPublishedReleaseOn404OrPrerelease() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        assertEquals(
            LatestReleaseResult.NoPublishedRelease,
            client.fetchLatestRelease("jpbaking", "sms-gateway-android", AppUpdater.GATEWAY_APK_PREFIX),
        )

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"tag_name":"v1.0.0-beta.1","draft":false,"prerelease":true,"assets":[]}""",
            ),
        )
        assertEquals(
            LatestReleaseResult.NoPublishedRelease,
            client.fetchLatestRelease("jpbaking", "sms-gateway-android", AppUpdater.COMPANION_APK_PREFIX),
        )
    }

    @Test
    fun downloadsApkFollowingRedirectAndVerifiesSha256() = runBlocking {
        val apkBytes = "signed-apk-content-1234567890".toByteArray()
        val expectedHash = sha256(apkBytes)
        val base = server.url("").toString().trimEnd('/')

        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", "$base/cdn/app.apk"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(okio.Buffer().write(apkBytes)),
        )

        val dest = File(tempFolder.root, "sms-gateway-v1.2.0.apk")
        var lastDownloaded = 0L
        val verified = client.downloadApk(
            url = "$base/download/app.apk",
            destination = dest,
            expectedSha256 = expectedHash,
        ) { downloaded, _ -> lastDownloaded = downloaded }

        assertTrue(verified)
        assertEquals(apkBytes.size.toLong(), lastDownloaded)
        assertTrue(dest.isFile)
        assertEquals(apkBytes.toList(), dest.readBytes().toList())
    }

    @Test
    fun rejectsMismatchedSha256AndCleansUpTempFile() = runBlocking {
        val apkBytes = "corrupted-apk-content".toByteArray()
        val base = server.url("").toString().trimEnd('/')

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(okio.Buffer().write(apkBytes)),
        )

        val dest = File(tempFolder.root, "bad.apk")
        var failed = false
        try {
            client.downloadApk(
                url = "$base/download/bad.apk",
                destination = dest,
                expectedSha256 = "0".repeat(64),
            ) { _, _ -> }
        } catch (e: UpdateException) {
            failed = e.message?.contains("SHA-256") == true
        }

        assertTrue(failed)
        assertFalse(dest.exists())
        assertFalse(File(tempFolder.root, "bad.apk.tmp").exists())
    }

    @Test
    fun refusesToDownloadWithoutAChecksum() {
        val dest = File(tempFolder.root, "unchecked.apk")
        assertThrows(UpdateException::class.java) {
            runBlocking { client.downloadApk("${server.url("/unchecked.apk")}", dest, expectedSha256 = null) { _, _ -> } }
        }
        assertEquals(0, server.requestCount)
        assertFalse(dest.exists())
    }

    @Test
    fun aChecksumFileThatCannotBeReadIsAnError() {
        val base = server.url("").toString().trimEnd('/')
        server.enqueue(
            MockResponse().setBody(
                """{"tag_name":"v1.2.0","assets":[
                  {"name":"sms-gateway-v1.2.0.apk","browser_download_url":"$base/a.apk"},
                  {"name":"SHA256SUMS.txt","browser_download_url":"$base/sums"}]}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(503))
        assertThrows(UpdateException::class.java) {
            runBlocking { client.fetchLatestRelease("o", "r", AppUpdater.GATEWAY_APK_PREFIX) }
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
