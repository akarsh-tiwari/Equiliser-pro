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
 * - Queries the official GitHub Releases JSON API over HTTPS with ETag / If-None-Match caching.
 * - Ignores `draft` and `prerelease` entries unless the user explicitly opts into beta updates.
 * - Deduplicates update alerts via `lastNotifiedVersion`.
 * - Fetches and parses `SHA256SUMS.txt` (or asset `digest` field) to expose verified checksums.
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
    val isUpdateAvailable: Boolean,
    val isDraft: Boolean = false,
    val isPrerelease: Boolean = false
)

data class ApkVerificationResult(
    val matched: Boolean,
    val computedSha256: String,
    val expectedSha256: String?,
    val message: String
)

data class UpdateHttpResponse(
    val statusCode: Int,
    val body: String,
    val etag: String?,
    val finalUrl: String?
)

interface UpdateHttpClient {
    fun get(url: String, headers: Map<String, String>): UpdateHttpResponse
}

interface UpdateCacheStore {
    var etag: String?
    var cachedReleaseJson: String?
    var cachedSha256SumsText: String?
    var lastCheckAtMs: Long
    var lastNotifiedVersion: String?
    var notifyOnNewUpdates: Boolean
    var includePrerelease: Boolean
}

class SharedPrefsUpdateCacheStore(context: Context) : UpdateCacheStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override var etag: String?
        get() = prefs.getString(KEY_ETAG, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_ETAG, value).apply() }

    override var cachedReleaseJson: String?
        get() = prefs.getString(KEY_CACHED_JSON, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_CACHED_JSON, value).apply() }

    override var cachedSha256SumsText: String?
        get() = prefs.getString(KEY_CACHED_SUMS, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_CACHED_SUMS, value).apply() }

    override var lastCheckAtMs: Long
        get() = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_CHECK_MS, value).apply() }

    override var lastNotifiedVersion: String?
        get() = prefs.getString(KEY_LAST_NOTIFIED_VERSION, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_LAST_NOTIFIED_VERSION, value).apply() }

    override var notifyOnNewUpdates: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY_ON_UPDATES, true)
        set(value) { prefs.edit().putBoolean(KEY_NOTIFY_ON_UPDATES, value).apply() }

    override var includePrerelease: Boolean
        get() = prefs.getBoolean(KEY_INCLUDE_PRERELEASE, false)
        set(value) { prefs.edit().putBoolean(KEY_INCLUDE_PRERELEASE, value).apply() }

    companion object {
        const val PREFS_NAME = "equiliser_update_prefs"
        private const val KEY_ETAG = "github_release_etag"
        private const val KEY_CACHED_JSON = "github_release_cached_json"
        private const val KEY_CACHED_SUMS = "github_release_cached_sums"
        private const val KEY_LAST_CHECK_MS = "github_release_last_check_ms"
        private const val KEY_LAST_NOTIFIED_VERSION = "github_release_last_notified_version"
        private const val KEY_NOTIFY_ON_UPDATES = "notify_on_new_updates"
        private const val KEY_INCLUDE_PRERELEASE = "include_prerelease_updates"
    }
}

sealed class UpdateCheckUiState {
    data object Idle : UpdateCheckUiState()
    data object Checking : UpdateCheckUiState()
    data class UpToDate(val info: ReleaseUpdateInfo) : UpdateCheckUiState()
    data class UpdateAvailable(val info: ReleaseUpdateInfo) : UpdateCheckUiState()
    data class Error(val message: String) : UpdateCheckUiState()
}

object InAppUpdateChecker {

    const val DEFAULT_LATEST_RELEASE_API =
        "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"

    const val DEFAULT_RELEASES_PAGE =
        "https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest"

    const val APP_OPEN_THROTTLE_MS = 6L * 60L * 60L * 1000L
    const val PERIODIC_CHECK_INTERVAL_HOURS = 12L
    const val MAX_RESPONSE_BYTES = 1_048_576
    private const val MAX_REDIRECTS = 3

    private val TRUSTED_HTTPS_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "raw.githubusercontent.com"
    )

    private val SHA256_REGEX = Regex("^[a-fA-F0-9]{64}$")

    internal fun readBoundedUtf8(stream: InputStream?, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        if (stream == null) return ""
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("Update response exceeds maximum allowed size ($maxBytes bytes)")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private val defaultHttpClient = object : UpdateHttpClient {
        override fun get(url: String, headers: Map<String, String>): UpdateHttpResponse {
            var currentUrl = url
            for (hop in 0..MAX_REDIRECTS) {
                require(isTrustedHttpsUrl(currentUrl)) { "Untrusted update host" }
                val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    instanceFollowRedirects = false
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    val code = connection.responseCode
                    val finalUrl = connection.url?.toString() ?: currentUrl
                    val etag = connection.getHeaderField("ETag")
                    if (code in setOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")?.trim()
                        require(!location.isNullOrBlank()) { "Redirect missing Location header" }
                        val resolved = URL(URL(currentUrl), location).toString()
                        require(isTrustedHttpsUrl(resolved)) { "Redirected to untrusted host" }
                        currentUrl = resolved
                        continue
                    }
                    if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                        return UpdateHttpResponse(
                            statusCode = code,
                            body = "",
                            etag = etag,
                            finalUrl = finalUrl
                        )
                    }
                    if (code !in 200..299) {
                        throw IllegalStateException("GitHub Releases returned HTTP $code")
                    }
                    require(isTrustedHttpsUrl(finalUrl)) { "Redirected to untrusted host" }
                    val body = readBoundedUtf8(connection.inputStream, MAX_RESPONSE_BYTES)
                    return UpdateHttpResponse(
                        statusCode = code,
                        body = body,
                        etag = etag,
                        finalUrl = finalUrl
                    )
                } finally {
                    connection.disconnect()
                }
            }
            throw IllegalStateException("Too many redirects while checking for updates")
        }
    }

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
     * Builds a clean 1–2 line summary from markdown release notes for notifications.
     */
    fun summarizeReleaseNotes(notes: String, maxLines: Int = 2, maxChars: Int = 140): String {
        val lines = notes.lineSequence()
            .map { line ->
                line.trim()
                    .removePrefix("#").removePrefix("#").removePrefix("#").trim()
                    .removePrefix("- ").removePrefix("* ").trim()
                    .replace("**", "")
                    .replace("`", "")
            }
            .filter { it.isNotBlank() && !it.startsWith("<!--") }
            .take(maxLines)
            .toList()
        if (lines.isEmpty()) return "Tap to view release notes and download options."
        val joined = lines.joinToString("\n")
        return if (joined.length <= maxChars) joined else joined.take(maxChars - 1).trimEnd() + "…"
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

    private fun JsonObject.optBool(key: String, fallback: Boolean = false): Boolean {
        val el = get(key) ?: return fallback
        return if (el.isJsonPrimitive) runCatching { el.asBoolean }.getOrDefault(fallback) else fallback
    }

    private fun JsonObject.optLongVal(key: String, fallback: Long = 0L): Long {
        val el = get(key) ?: return fallback
        return if (el.isJsonPrimitive) runCatching { el.asLong }.getOrDefault(fallback) else fallback
    }

    fun parseReleaseJson(
        jsonText: String,
        currentVersion: String = BuildConfig.VERSION_NAME,
        sha256Map: Map<String, String> = emptyMap(),
        includePrerelease: Boolean = false
    ): ReleaseUpdateInfo {
        val root = JsonParser.parseString(jsonText).asJsonObject
        val tagName = root.optStr("tag_name").trim()
        val isDraft = root.optBool("draft", false)
        val isPrerelease = root.optBool("prerelease", false)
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
                    if (chosenApk == null ||
                        (!lowerName.contains("debug") && chosenApk.name.lowercase(Locale.ROOT).contains("debug"))
                    ) {
                        chosenApk = candidate
                    }
                }
            }
        }

        val eligibleRelease = !isDraft && (!isPrerelease || includePrerelease)
        val isNewer = eligibleRelease &&
            latestVersion.isNotEmpty() &&
            compareSemver(latestVersion, currentVersion) > 0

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
            isUpdateAvailable = isNewer,
            isDraft = isDraft,
            isPrerelease = isPrerelease
        )
    }

    /**
     * Checks whether a user notification should be triggered for [info] with deduplication
     * against [cacheStore.lastNotifiedVersion].
     */
    fun shouldNotifyForRelease(info: ReleaseUpdateInfo, cacheStore: UpdateCacheStore): Boolean {
        if (!cacheStore.notifyOnNewUpdates) return false
        if (!info.isUpdateAvailable || info.isDraft) return false
        if (info.isPrerelease && !cacheStore.includePrerelease) return false
        val lastNotified = cacheStore.lastNotifiedVersion
        if (lastNotified.isNullOrBlank()) return true
        return compareSemver(info.latestVersion, lastNotified) > 0
    }

    fun markReleaseNotified(info: ReleaseUpdateInfo, cacheStore: UpdateCacheStore) {
        cacheStore.lastNotifiedVersion = normalizeVersion(info.latestVersion)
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

    /**
     * Fetches the latest GitHub Release using ETag / If-None-Match conditional requests
     * and an optional throttle window (e.g. 6 hours on app open).
     */
    fun fetchLatestReleaseWithCacheSync(
        cacheStore: UpdateCacheStore,
        currentVersion: String = BuildConfig.VERSION_NAME,
        endpointUrl: String = DEFAULT_LATEST_RELEASE_API,
        throttleMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        httpClient: UpdateHttpClient = defaultHttpClient
    ): Result<ReleaseUpdateInfo> = runCatching {
        require(isTrustedHttpsUrl(endpointUrl)) { "Untrusted update endpoint URL" }
        val includePrerelease = cacheStore.includePrerelease
        val cachedJson = cacheStore.cachedReleaseJson
        val cachedSums = cacheStore.cachedSha256SumsText

        if (throttleMs > 0L && cachedJson != null && (nowMs - cacheStore.lastCheckAtMs) in 0L until throttleMs) {
            val map = cachedSums?.let { parseSha256Sums(it) } ?: emptyMap()
            return@runCatching parseReleaseJson(
                jsonText = cachedJson,
                currentVersion = currentVersion,
                sha256Map = map,
                includePrerelease = includePrerelease
            )
        }

        val headers = linkedMapOf(
            "Accept" to "application/vnd.github+json",
            "User-Agent" to "EquiliserPro-Android/${normalizeVersion(currentVersion)}"
        )
        val savedEtag = cacheStore.etag
        if (!savedEtag.isNullOrBlank() && cachedJson != null) {
            headers["If-None-Match"] = savedEtag
        }

        val response = httpClient.get(endpointUrl, headers)
        cacheStore.lastCheckAtMs = nowMs

        if (response.statusCode == HttpURLConnection.HTTP_NOT_MODIFIED && cachedJson != null) {
            val map = cachedSums?.let { parseSha256Sums(it) } ?: emptyMap()
            return@runCatching parseReleaseJson(
                jsonText = cachedJson,
                currentVersion = currentVersion,
                sha256Map = map,
                includePrerelease = includePrerelease
            )
        }

        val jsonText = response.body
        cacheStore.cachedReleaseJson = jsonText
        if (!response.etag.isNullOrBlank()) {
            cacheStore.etag = response.etag
        }

        val initial = parseReleaseJson(
            jsonText = jsonText,
            currentVersion = currentVersion,
            includePrerelease = includePrerelease
        )
        val sumsUrl = initial.sha256SumsUrl
        if (sumsUrl != null && isTrustedHttpsUrl(sumsUrl)) {
            val sumsText = runCatching {
                httpClient.get(
                    sumsUrl,
                    mapOf(
                        "Accept" to "text/plain",
                        "User-Agent" to "EquiliserPro-Android/${normalizeVersion(currentVersion)}"
                    )
                ).body
            }.getOrNull()
            if (!sumsText.isNullOrBlank()) {
                cacheStore.cachedSha256SumsText = sumsText
                return@runCatching parseReleaseJson(
                    jsonText = jsonText,
                    currentVersion = currentVersion,
                    sha256Map = parseSha256Sums(sumsText),
                    includePrerelease = includePrerelease
                )
            }
        }
        cacheStore.cachedSha256SumsText = null
        initial
    }

    suspend fun fetchLatestReleaseWithCache(
        cacheStore: UpdateCacheStore,
        currentVersion: String = BuildConfig.VERSION_NAME,
        endpointUrl: String = DEFAULT_LATEST_RELEASE_API,
        throttleMs: Long = 0L,
        httpClient: UpdateHttpClient = defaultHttpClient
    ): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        fetchLatestReleaseWithCacheSync(
            cacheStore = cacheStore,
            currentVersion = currentVersion,
            endpointUrl = endpointUrl,
            throttleMs = throttleMs,
            httpClient = httpClient
        )
    }

    suspend fun fetchLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME,
        endpointUrl: String = DEFAULT_LATEST_RELEASE_API
    ): Result<ReleaseUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            require(isTrustedHttpsUrl(endpointUrl)) { "Untrusted update endpoint URL" }
            val jsonResp = defaultHttpClient.get(
                endpointUrl,
                mapOf(
                    "Accept" to "application/vnd.github+json",
                    "User-Agent" to "EquiliserPro-Android/${normalizeVersion(currentVersion)}"
                )
            )
            val initial = parseReleaseJson(jsonResp.body, currentVersion = currentVersion)
            val sumsUrl = initial.sha256SumsUrl
            if (sumsUrl != null && isTrustedHttpsUrl(sumsUrl)) {
                val sumsText = runCatching {
                    defaultHttpClient.get(
                        sumsUrl,
                        mapOf(
                            "Accept" to "text/plain",
                            "User-Agent" to "EquiliserPro-Android/${normalizeVersion(currentVersion)}"
                        )
                    ).body
                }.getOrNull()
                if (!sumsText.isNullOrBlank()) {
                    return@runCatching parseReleaseJson(
                        jsonText = jsonResp.body,
                        currentVersion = currentVersion,
                        sha256Map = parseSha256Sums(sumsText)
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
}
