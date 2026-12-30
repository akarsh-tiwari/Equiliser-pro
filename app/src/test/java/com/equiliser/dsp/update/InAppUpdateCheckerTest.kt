package com.equiliser.dsp.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection

class InAppUpdateCheckerTest {

    private class FakeUpdateCacheStore(
        override var etag: String? = null,
        override var cachedReleaseJson: String? = null,
        override var cachedSha256SumsText: String? = null,
        override var lastCheckAtMs: Long = 0L,
        override var lastNotifiedVersion: String? = null,
        override var notifyOnNewUpdates: Boolean = true,
        override var includePrerelease: Boolean = false
    ) : UpdateCacheStore

    @Test
    fun compareSemver_ordersVersionsAndPrereleasesCorrectly() {
        assertTrue(InAppUpdateChecker.compareSemver("v1.0.6", "1.0.5") > 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.1.0", "1.0.5") > 0)
        assertTrue(InAppUpdateChecker.compareSemver("2.0.0", "1.9.9") > 0)
        assertEquals(0, InAppUpdateChecker.compareSemver("v1.0.5", "1.0.5"))
        assertTrue(InAppUpdateChecker.compareSemver("1.0.4", "1.0.5") < 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.0.5", "1.0.5-rc.1") > 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.0.5-beta.1", "1.0.5") < 0)
        // SemVer 2.0 numeric pre-release ordering
        assertTrue(InAppUpdateChecker.compareSemver("1.1.1-alpha.10", "1.1.1-alpha.2") > 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.1.1-beta.2", "1.1.1-alpha.10") > 0)
    }

    @Test
    fun parseSha256Sums_handlesStandardAndBinaryMarkers() {
        val hashA = "a".repeat(64)
        val hashB = "b".repeat(64)
        val content = """
            # Release checksums
            $hashA  dist/EquiliserPro-v1.0.6-universal.apk
            $hashB *EquiliserPro-v1.0.6-macOS.dmg
        """.trimIndent()

        val parsed = InAppUpdateChecker.parseSha256Sums(content)
        assertEquals(hashA, parsed["equiliserpro-v1.0.6-universal.apk"])
        assertEquals(hashB, parsed["equiliserpro-v1.0.6-macos.dmg"])
    }

    @Test
    fun parseReleaseJson_detectsNewerReleaseAndAttachesChecksum() {
        val expectedHash = "0123456789abcdef".repeat(4)
        val json = """
            {
              "tag_name": "v1.0.6",
              "name": "Equiliser Pro v1.0.6",
              "body": "Studio audio engine improvements.",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.6",
              "published_at": "2026-12-28T00:00:00Z",
              "assets": [
                {
                  "name": "SHA256SUMS.txt",
                  "size": 256,
                  "browser_download_url": "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/SHA256SUMS.txt"
                },
                {
                  "name": "EquiliserPro-v1.0.6-release.apk",
                  "size": 12345678,
                  "browser_download_url": "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/EquiliserPro-v1.0.6-release.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = InAppUpdateChecker.parseReleaseJson(
            jsonText = json,
            currentVersion = "1.0.5",
            sha256Map = mapOf("equiliserpro-v1.0.6-release.apk" to expectedHash)
        )

        assertTrue(parsed.isUpdateAvailable)
        assertEquals("1.0.6", parsed.latestVersion)
        assertNotNull(parsed.apkAsset)
        assertEquals(expectedHash, parsed.apkAsset?.sha256)
        assertEquals(
            "https://github.com/akarsh-tiwari/Equiliser-pro/releases/download/v1.0.6/SHA256SUMS.txt",
            parsed.sha256SumsUrl
        )
    }

    @Test
    fun parseReleaseJson_skipsDraftAndPrereleaseUnlessOptedIn() {
        val draftJson = """
            {
              "tag_name": "v1.0.7",
              "draft": true,
              "prerelease": false,
              "html_url": "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.7",
              "assets": []
            }
        """.trimIndent()
        val preJson = """
            {
              "tag_name": "v1.1.0-beta.1",
              "draft": false,
              "prerelease": true,
              "html_url": "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.1.0-beta.1",
              "assets": []
            }
        """.trimIndent()

        assertFalse(InAppUpdateChecker.parseReleaseJson(draftJson, "1.0.5", includePrerelease = true).isUpdateAvailable)
        assertFalse(InAppUpdateChecker.parseReleaseJson(preJson, "1.0.5", includePrerelease = false).isUpdateAvailable)
        assertTrue(InAppUpdateChecker.parseReleaseJson(preJson, "1.0.5", includePrerelease = true).isUpdateAvailable)
    }

    @Test
    fun fetchLatestReleaseWithCache_usesEtagAndHandles304AndThrottle() {
        val store = FakeUpdateCacheStore()
        val seenHeaders = mutableListOf<Map<String, String>>()
        val sampleJson = """
            {
              "tag_name": "v1.0.6",
              "name": "Equiliser Pro v1.0.6",
              "body": "- Faster LiteRT v2 inference\n- Bug fixes",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/akarsh-tiwari/Equiliser-pro/releases/tag/v1.0.6",
              "assets": []
            }
        """.trimIndent()

        val initialClient = object : UpdateHttpClient {
            override fun get(url: String, headers: Map<String, String>): UpdateHttpResponse {
                seenHeaders.add(headers)
                return UpdateHttpResponse(
                    statusCode = HttpURLConnection.HTTP_OK,
                    body = sampleJson,
                    etag = "\"etag-v106\"",
                    finalUrl = url
                )
            }
        }

        val first = InAppUpdateChecker.fetchLatestReleaseWithCacheSync(
            cacheStore = store,
            currentVersion = "1.0.5",
            throttleMs = InAppUpdateChecker.APP_OPEN_THROTTLE_MS,
            nowMs = 1_000L,
            httpClient = initialClient
        ).getOrThrow()

        assertTrue(first.isUpdateAvailable)
        assertEquals("application/vnd.github+json", seenHeaders[0]["Accept"])
        assertTrue(seenHeaders[0]["User-Agent"].orEmpty().startsWith("EquiliserPro-Android/"))
        assertNull(seenHeaders[0]["If-None-Match"])
        assertEquals("\"etag-v106\"", store.etag)

        // Within 6h throttle window: must reuse cache with zero network calls
        var calledDuringThrottle = false
        val throwingClient = object : UpdateHttpClient {
            override fun get(url: String, headers: Map<String, String>): UpdateHttpResponse {
                calledDuringThrottle = true
                error("Should not call network while throttled")
            }
        }
        val throttled = InAppUpdateChecker.fetchLatestReleaseWithCacheSync(
            cacheStore = store,
            currentVersion = "1.0.5",
            throttleMs = InAppUpdateChecker.APP_OPEN_THROTTLE_MS,
            nowMs = 2_000L,
            httpClient = throwingClient
        ).getOrThrow()
        assertFalse(calledDuringThrottle)
        assertEquals("1.0.6", throttled.latestVersion)

        // After throttle expires: sends If-None-Match and accepts 304 Not Modified
        val notModifiedClient = object : UpdateHttpClient {
            override fun get(url: String, headers: Map<String, String>): UpdateHttpResponse {
                seenHeaders.add(headers)
                return UpdateHttpResponse(
                    statusCode = HttpURLConnection.HTTP_NOT_MODIFIED,
                    body = "",
                    etag = "\"etag-v106\"",
                    finalUrl = url
                )
            }
        }
        val cachedAfter304 = InAppUpdateChecker.fetchLatestReleaseWithCacheSync(
            cacheStore = store,
            currentVersion = "1.0.5",
            throttleMs = InAppUpdateChecker.APP_OPEN_THROTTLE_MS,
            nowMs = 1_000L + InAppUpdateChecker.APP_OPEN_THROTTLE_MS + 10L,
            httpClient = notModifiedClient
        ).getOrThrow()
        assertEquals("\"etag-v106\"", seenHeaders[1]["If-None-Match"])
        assertEquals("1.0.6", cachedAfter304.latestVersion)
        assertTrue(cachedAfter304.isUpdateAvailable)
    }

    @Test
    fun shouldNotifyForRelease_deduplicatesAndRespectsToggle() {
        val store = FakeUpdateCacheStore(notifyOnNewUpdates = true)
        val info106 = ReleaseUpdateInfo(
            currentVersion = "1.0.5",
            latestVersion = "1.0.6",
            tagName = "v1.0.6",
            releaseName = "Equiliser Pro v1.0.6",
            releaseNotes = "New update",
            releasePageUrl = InAppUpdateChecker.DEFAULT_RELEASES_PAGE,
            publishedAt = "",
            apkAsset = null,
            sha256SumsUrl = null,
            isUpdateAvailable = true
        )

        assertTrue(InAppUpdateChecker.shouldNotifyForRelease(info106, store))
        InAppUpdateChecker.markReleaseNotified(info106, store)
        assertFalse(InAppUpdateChecker.shouldNotifyForRelease(info106, store))

        val info107 = info106.copy(latestVersion = "1.0.7", tagName = "v1.0.7")
        assertTrue(InAppUpdateChecker.shouldNotifyForRelease(info107, store))

        store.notifyOnNewUpdates = false
        assertFalse(InAppUpdateChecker.shouldNotifyForRelease(info107, store))
    }

    @Test
    fun summarizeReleaseNotes_producesCompactTwoLineSummary() {
        val notes = """
            ## Release v1.0.6
            - **Faster DSP** engine on ARM64
            - Fixed notification edge case
            - Extra line ignored
        """.trimIndent()
        val summary = InAppUpdateChecker.summarizeReleaseNotes(notes, maxLines = 2)
        assertEquals("Release v1.0.6\nFaster DSP engine on ARM64", summary)
    }

    @Test
    fun verifyStreamSha256_matchesValidPayloadAndRejectsTamperedPayload() {
        val payload = "Equiliser Pro v1.0.5 verified payload".toByteArray(Charsets.UTF_8)
        val expectedHash = InAppUpdateChecker.computeSha256Hex(ByteArrayInputStream(payload))

        val ok = InAppUpdateChecker.verifyStreamSha256(ByteArrayInputStream(payload), expectedHash)
        assertTrue(ok.matched)
        assertEquals(expectedHash, ok.computedSha256)

        val tampered = "Equiliser Pro v1.0.5 TAMPERED payload".toByteArray(Charsets.UTF_8)
        val bad = InAppUpdateChecker.verifyStreamSha256(ByteArrayInputStream(tampered), expectedHash)
        assertFalse(bad.matched)

        // Missing expected checksum must fail closed
        val missing = InAppUpdateChecker.verifyStreamSha256(ByteArrayInputStream(payload), null)
        assertFalse(missing.matched)
        assertNull(missing.expectedSha256)
    }

    @Test
    fun isTrustedHttpsUrl_rejectsHttpAndUntrustedDomains() {
        assertTrue(InAppUpdateChecker.isTrustedHttpsUrl("https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"))
        assertTrue(InAppUpdateChecker.isTrustedHttpsUrl("https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest"))
        assertTrue(InAppUpdateChecker.isTrustedHttpsUrl("https://release-assets.githubusercontent.com/github-production-release-asset/1234/abc"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("https://github.com/other-owner/Equiliser-pro/releases/latest"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("https://api.github.com/repos/evil/repo/releases/latest"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("https://user:pass@github.com/akarsh-tiwari/Equiliser-pro/releases/latest"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("http://github.com/akarsh-tiwari/Equiliser-pro/releases/latest"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("https://evil.example.com/fake.apk"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl(""))
    }

    @Test
    fun validateDownloadSize_enforcesMaxApkCap() {
        assertTrue(InAppUpdateChecker.validateDownloadSize(-1L)) // chunked/unknown checked while streaming
        assertTrue(InAppUpdateChecker.validateDownloadSize(28L * 1024L * 1024L))
        assertTrue(InAppUpdateChecker.validateDownloadSize(InAppUpdateChecker.MAX_APK_BYTES))
        assertFalse(InAppUpdateChecker.validateDownloadSize(InAppUpdateChecker.MAX_APK_BYTES + 1L))
    }
}
