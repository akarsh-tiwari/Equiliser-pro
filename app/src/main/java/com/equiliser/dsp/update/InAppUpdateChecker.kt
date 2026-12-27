package com.equiliser.dsp.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.equiliser.dsp.BuildConfig
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Play-Policy-Compliant In-App Update Checker for Equiliser Pro.
 *
 * - Queries the official GitHub Releases JSON API over HTTPS.
 * - Fetches and parses `SHA256SUMS.txt` (or asset `digest` field) to expose verified checksums.
 * - Verifies user-selected APK files via Android Storage Access Framework (`OpenDocument`)
 *   using streaming SHA-256 and constant-time comparison.
 * - Never requests `REQUEST_INSTALL_PACKAGES` and never performs Dynamic Code Loading (DCL);
 *   downloads open strictly in the user's trusted browser via `Intent.ACTION_VIEW`.
 */
data class ReleaseAssetInfo(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String?
)

data class ReleaseUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val tagName: String,
    val releaseName: String,
    val releaseNotes: String,
    val releasePageUrl: String,
    val publishedAt: String,
    val apkAsset: ReleaseAssetInfo?,
    val sha256SumsUrl: String?,
    val isUpdateAvailable: Boolean
)

data class ApkVerificationResult(
    val matched: Boolean,
    val computedSha256: String,
    val expectedSha256: String?,
    val message: String
)

sealed class UpdateCheckUiState {
    data object Idle : UpdateCheckUiState()
    data object Checking : UpdateCheckUiState()
    data class UpToDate(val info: ReleaseUpdateInfo) : UpdateCheckUiState()
    data class UpdateAvailable(val info: ReleaseUpdateInfo) : UpdateCheckUiState()
    data class Error(val message: String) : UpdateCheckUiState()
}

object InAppUpdateChecker {

    const val DEFAULT_LATEST_RELEASE_API =
        "https://api.github.com/repos/akarsh-tiwari/Equiliser/releases/latest"

    const val DEFAULT_RELEASES_PAGE =
        "https://github.com/akarsh-tiwari/Equiliser/releases/latest"

    private val TRUSTED_HTTPS_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "raw.githubusercontent.com"
    )

    private val SHA256_REGEX = Regex("^[a-fA-F0-9]{64}$")

    fun isTrustedHttpsUrl(urlString: String?): Boolean {
        if (urlString.isNullOrBlank()) return false
        return runCatching {
            val url = URL(urlString.trim())
            url.protocol.equals("https", ignoreCase = true) &&
                TRUSTED_HTTPS_HOSTS.contains(url.host.lowercase(Locale.ROOT))
        }.getOrDefault(false)
    }

    fun normalizeVersion(raw: String): String {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("+")
            .trim()
    }

    /**
     * Compares two semantic version strings (e.g. "1.0.5" vs "1.0.6", or "1.0.5-rc.1" vs "1.0.5").
     * Returns > 0 if [candidate] > [current], 0 if equal, < 0 if [candidate] < [current].
     */
    fun compareSemver(candidate: String, current: String): Int {
        val normA = normalizeVersion(candidate)
        val normB = normalizeVersion(current)

        val coreA = normA.substringBefore("-")
        val coreB = normB.substringBefore("-")
        val preA = if ("-" in normA) normA.substringAfter("-") else ""
        val preB = if ("-" in normB) normB.substringAfter("-") else ""

        val partsA = coreA.split(".").map { it.toIntOrNull() ?: 0 }
        val partsB = coreB.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size, 3)

        for (i in 0 until maxLen) {
            val a = partsA.getOrElse(i) { 0 }
            val b = partsB.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }

        if (preA.isEmpty() && preB.isNotEmpty()) return 1
        if (preA.isNotEmpty() && preB.isEmpty()) return -1
        return preA.compareTo(preB)
    }

    /**
     * Parses GNU/BSD `SHA256SUMS.txt` format (`<64-hex>  <filename>` or `<64-hex> *<filename>`).
     * Keys are normalized to lowercase basenames for reliable lookup.
     */
    fun parseSha256Sums(content: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val match = Regex("^([a-fA-F0-9]{64})\\s+\\*?(.+)$").find(line) ?: return@forEach
            val hash = match.groupValues[1].lowercase(Locale.ROOT)
            val filePath = match.groupValues[2].trim()
            val baseName = filePath.substringAfterLast('/').substringAfterLast('\\')
            if (baseName.isNotEmpty()) {
                map[baseName.lowercase(Locale.ROOT)] = hash
            }
        }
        return map
    }

    private fun JsonObject.optStr(key: String, fallback: String = ""): String {
        val el = get(key) ?: return fallback
        return if (el.isJsonPrimitive) el.asString else fallback
    }

    private fun JsonObject.optLongVal(key: String, fallback: Long = 0L): Long {
        val el = get(key) ?: return fallback
        return if (el.isJsonPrimitive) runCatching { el.asLong }.getOrDefault(fallback) else fallback
    }

    fun parseReleaseJson(
        jsonText: String,
        currentVersion: String = BuildConfig.VERSION_NAME,
        sha256Map: Map<String, String> = emptyMap()
    ): ReleaseUpdateInfo {
        val root = JsonParser.parseString(jsonText).asJsonObject
        val tagName = root.optStr("tag_name").trim()
        val latestVersion = normalizeVersion(tagName.ifEmpty { root.optStr("name", currentVersion) })
        val releaseName = root.optStr("name", tagName.ifEmpty { "Equiliser Pro v$latestVersion" }).trim()
        val releaseNotes = root.optStr("body").trim()
        val rawHtmlUrl = root.optStr("html_url", DEFAULT_RELEASES_PAGE).trim()
        val releasePageUrl = if (isTrustedHttpsUrl(rawHtmlUrl)) rawHtmlUrl else DEFAULT_RELEASES_PAGE
        val publishedAt = root.optStr("published_at").trim()

        val assetsArray = root.getAsJsonArray("assets")
        var chosenApk: ReleaseAssetInfo? = null
        var sha256SumsUrl: String? = null

        if (assetsArray != null) {
            for (element in assetsArray) {
                if (!element.isJsonObject) continue
                val assetObj = element.asJsonObject
                val name = assetObj.optStr("name").trim()
                val dlUrl = assetObj.optStr("browser_download_url").trim()
                val size = assetObj.optLongVal("size", 0L)
                if (name.isEmpty() || !isTrustedHttpsUrl(dlUrl)) continue

                val lowerName = name.lowercase(Locale.ROOT)
                if (lowerName == "sha256sums.txt" || lowerName.endsWith("sha256sums.txt")) {
                    sha256SumsUrl = dlUrl
                    continue
                }

                if (lowerName.endsWith(".apk")) {
                    val digestField = assetObj.optStr("digest").trim()
                    val digestHash = digestField
                        .removePrefix("sha256:")
                        .removePrefix("SHA256:")
                        .trim()
                        .takeIf { SHA256_REGEX.matches(it) }
                        ?.lowercase(Locale.ROOT)
                    val expectedHash = sha256Map[lowerName] ?: digestHash
                    val candidate = ReleaseAssetInfo(
                        name = name,
                        downloadUrl = dlUrl,
                        sizeBytes = size,
                        sha256 = expectedHash
                    )
                    // Prefer universal / release APK over debug APK
                    if (chosenApk == null ||
                        (!lowerName.contains("debug") && chosenApk.name.lowercase(Locale.ROOT).contains("debug"))
                    ) {
                        chosenApk = candidate
                    }
                }
            }
        }

        val isNewer = latestVersion.isNotEmpty() && compareSemver(latestVersion, currentVersion) > 0
        return ReleaseUpdateInfo(
            currentVersion = normalizeVersion(currentVersion),
            latestVersion = latestVersion.ifEmpty { normalizeVersion(currentVersion) },
            tagName = tagName.ifEmpty { "v$latestVersion" },
            releaseName = releaseName,
            releaseNotes = releaseNotes,
            releasePageUrl = releasePageUrl,
            publishedAt = publishedAt,
            apkAsset = chosenApk,
            sha256SumsUrl = sha256SumsUrl,
            isUpdateAvailable = isNewer
        )
    }

    fun computeSha256Hex(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var read = inputStream.read(buffer)
        while (read > 0) {
            digest.update(buffer, 0, read)
            read = inputStream.read(buffer)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyStreamSha256(inputStream: InputStream, expectedSha256: String?): ApkVerificationResult {
        val computed = computeSha256Hex(inputStream)
        val normalizedExpected = expectedSha256?.trim()?.lowercase(Locale.ROOT)
        if (normalizedExpected.isNullOrEmpty() || !SHA256_REGEX.matches(normalizedExpected)) {
            return ApkVerificationResult(
                matched = false,
                computedSha256 = computed,
                expectedSha256 = null,
                message = "Computed SHA-256 fingerprint (no published SHA256SUMS.txt entry to compare against)."
            )
        }
        val matched = MessageDigest.isEqual(
            computed.toByteArray(Charsets.US_ASCII),
            normalizedExpected.toByteArray(Charsets.US_ASCII)
        )
        return ApkVerificationResult(
            matched = matched,
            computedSha256 = computed,
            expectedSha256 = normalizedExpected,
            message = if (matched) {
                "SHA-256 verified! File matches official GitHub Release checksum."
            } else {
                "SHA-256 mismatch! Do NOT install this file — it does not match the official release checksum."
            }
        )
    }

    suspend fun fetchLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME,
        endpointUrl: String = DEFAULT_LATEST_RELEASE_API
    ): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            require(isTrustedHttpsUrl(endpointUrl)) { "Untrusted update endpoint URL" }
            val jsonText = httpGetText(endpointUrl, acceptHeader = "application/vnd.github+json")
            val initial = parseReleaseJson(jsonText, currentVersion = currentVersion)

            val sumsUrl = initial.sha256SumsUrl
            if (sumsUrl != null && isTrustedHttpsUrl(sumsUrl)) {
                val sumsText = runCatching { httpGetText(sumsUrl, acceptHeader = "text/plain") }.getOrNull()
                if (!sumsText.isNullOrBlank()) {
                    val map = parseSha256Sums(sumsText)
                    return@runCatching parseReleaseJson(
                        jsonText = jsonText,
                        currentVersion = currentVersion,
                        sha256Map = map
                    )
                }
            }
            initial
        }
    }

    suspend fun verifyUriSha256(
        context: Context,
        fileUri: Uri,
        expectedSha256: String?
    ): Result<ApkVerificationResult> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(fileUri)
                ?: throw IllegalStateException("Unable to read selected file")
            stream.use { verifyStreamSha256(it, expectedSha256) }
        }
    }

    fun openTrustedReleaseInBrowser(context: Context, url: String): Boolean {
        val safeUrl = if (isTrustedHttpsUrl(url)) url else DEFAULT_RELEASES_PAGE
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun httpGetText(urlString: String, acceptHeader: String): String {
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", acceptHeader)
            setRequestProperty("User-Agent", "EquiliserPro-Android/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub Releases returned HTTP $code")
            }
            val finalUrl = connection.url?.toString()
            require(isTrustedHttpsUrl(finalUrl)) { "Redirected to untrusted host" }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
