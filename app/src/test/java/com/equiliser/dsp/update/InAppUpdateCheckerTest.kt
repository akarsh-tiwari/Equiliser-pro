package com.equiliser.dsp.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class InAppUpdateCheckerTest {

    @Test
    fun compareSemver_ordersVersionsAndPrereleasesCorrectly() {
        assertTrue(InAppUpdateChecker.compareSemver("v1.0.6", "1.0.5") > 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.1.0", "1.0.5") > 0)
        assertEquals(0, InAppUpdateChecker.compareSemver("v1.0.5", "1.0.5"))
        assertTrue(InAppUpdateChecker.compareSemver("1.0.4", "1.0.5") < 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.0.5", "1.0.5-rc.1") > 0)
        assertTrue(InAppUpdateChecker.compareSemver("1.0.5-beta.1", "1.0.5") < 0)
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
              "html_url": "https://github.com/akarsh-tiwari/Equiliser/releases/tag/v1.0.6",
              "published_at": "2026-12-28T00:00:00Z",
              "assets": [
                {
                  "name": "SHA256SUMS.txt",
                  "size": 256,
                  "browser_download_url": "https://github.com/akarsh-tiwari/Equiliser/releases/download/v1.0.6/SHA256SUMS.txt"
                },
                {
                  "name": "EquiliserPro-v1.0.6-release.apk",
                  "size": 12345678,
                  "browser_download_url": "https://github.com/akarsh-tiwari/Equiliser/releases/download/v1.0.6/EquiliserPro-v1.0.6-release.apk"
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
            "https://github.com/akarsh-tiwari/Equiliser/releases/download/v1.0.6/SHA256SUMS.txt",
            parsed.sha256SumsUrl
        )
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
    }

    @Test
    fun isTrustedHttpsUrl_rejectsHttpAndUntrustedDomains() {
        assertTrue(InAppUpdateChecker.isTrustedHttpsUrl("https://api.github.com/repos/akarsh-tiwari/Equiliser/releases/latest"))
        assertTrue(InAppUpdateChecker.isTrustedHttpsUrl("https://github.com/akarsh-tiwari/Equiliser/releases/latest"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("http://github.com/akarsh-tiwari/Equiliser/releases/latest"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl("https://evil.example.com/fake.apk"))
        assertFalse(InAppUpdateChecker.isTrustedHttpsUrl(""))
    }
}
