package com.equiliser.dsp.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.equiliser.dsp.BuildConfig
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * In-App Update Checker & Verified APK Downloader/Installer for Equiliser Pro.
 *
 * - Queries the official GitHub Releases JSON API over HTTPS with ETag / If-None-Match caching.
 * - Restricts URLs strictly to HTTPS on allowlisted GitHub hosts scoped to `/akarsh-tiwari/Equiliser-pro/`.
 * - Streams APK updates inside the app to `cacheDir/updates/` with a 250 MiB cap, timeouts, and cancellation.
 * - Fails closed on missing/mismatched SHA-256 checksums, wrong package name, downgrade versionCode,
 *   or mismatched signing certificates in release builds.
 * - Invokes Android's system Package Installer via `FileProvider` (no silent/root installs).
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

sealed class InAppUpdateDownloadState {
    data object Idle : InAppUpdateDownloadState()
    data class Downloading(
        val version: String,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val percent: Int
    ) : InAppUpdateDownloadState()
    data class Verifying(val version: String) : InAppUpdateDownloadState()
    data class ReadyToInstall(
        val info: ReleaseUpdateInfo,
        val apkFilePath: String,
        val sha256: String
    ) : InAppUpdateDownloadState()
    data class PermissionRequired(
        val info: ReleaseUpdateInfo,
        val apkFilePath: String,
        val sha256: String
    ) : InAppUpdateDownloadState()
    data class Error(val message: String, val info: ReleaseUpdateInfo? = null) : InAppUpdateDownloadState()
}

object InAppUpdateChecker {

    const val REPO_OWNER = "akarsh-tiwari"
    const val REPO_NAME = "Equiliser-pro"
    private const val REPO_PATH_PREFIX = "/akarsh-tiwari/equiliser-pro/"
    private const val API_REPO_PATH_PREFIX = "/repos/akarsh-tiwari/equiliser-pro/"

    const val DEFAULT_LATEST_RELEASE_API =
        "https://api.github.com/repos/akarsh-tiwari/Equiliser-pro/releases/latest"

    const val DEFAULT_RELEASES_PAGE =
        "https://github.com/akarsh-tiwari/Equiliser-pro/releases/latest"

    const val APP_OPEN_THROTTLE_MS = 6L * 60L * 60L * 1000L
    const val PERIODIC_CHECK_INTERVAL_HOURS = 12L
    const val MAX_RESPONSE_BYTES = 1_048_576
    const val MAX_APK_BYTES = 250L * 1024L * 1024L
    const val UPDATES_CACHE_DIR = "updates"
    private const val MAX_REDIRECTS = 5
    private const val DOWNLOAD_CONNECT_TIMEOUT_MS = 12_000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
    private const val PROGRESS_THROTTLE_MS = 150L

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
                require(isTrustedHttpsUrl(currentUrl)) { "Untrusted update host or repository path" }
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

    /**
     * Enforces HTTPS, allowlisted GitHub hosts, no embedded userinfo, and repository scoping
     * to `akarsh-tiwari/Equiliser-pro` on `github.com`, `api.github.com`, and `raw.githubusercontent.com`.
     */
    fun isTrustedHttpsUrl(urlString: String?): Boolean {
        if (urlString.isNullOrBlank()) return false
        return runCatching {
            val url = URL(urlString.trim())
            if (!url.protocol.equals("https", ignoreCase = true)) return@runCatching false
            if (!url.userInfo.isNullOrEmpty()) return@runCatching false
            val host = url.host.lowercase(Locale.ROOT)
            if (!TRUSTED_HTTPS_HOSTS.contains(host)) return@runCatching false
            val path = (url.path ?: "").lowercase(Locale.ROOT)
            when (host) {
                "github.com" -> path.startsWith(REPO_PATH_PREFIX) || path == "/akarsh-tiwari/equiliser-pro"
                "api.github.com" -> path.startsWith(API_REPO_PATH_PREFIX)
                "raw.githubusercontent.com" -> path.startsWith(REPO_PATH_PREFIX)
                "objects.githubusercontent.com", "release-assets.githubusercontent.com" -> path.isNotEmpty()
                else -> false
            }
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
     * Compares two semantic version strings (e.g. "1.0.5" vs "1.0.6", "1.0.5-alpha.10" vs "1.0.5-alpha.2").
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
        if (preA == preB) return 0

        val idA = preA.split(".")
        val idB = preB.split(".")
        val idMax = maxOf(idA.size, idB.size)
        for (i in 0 until idMax) {
            if (i >= idA.size) return -1
            if (i >= idB.size) return 1
            val segA = idA[i]
            val segB = idB[i]
            if (segA == segB) continue
            val numA = segA.toLongOrNull()
            val numB = segB.toLongOrNull()
            return when {
                numA != null && numB != null -> numA.compareTo(numB)
                numA != null -> -1 // numeric identifiers have lower precedence than non-numeric per SemVer 2.0
                numB != null -> 1
                else -> segA.compareTo(segB)
            }
        }
        return 0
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
        if (lines.isEmpty()) return "Tap to download and install inside the app."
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
                message = "Missing published SHA-256 checksum — refusing to install unverified APK."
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
                "SHA-256 mismatch! File deleted — it does not match the official release checksum."
            }
        )
    }

    /**
     * Pure helper verifying byte count against [MAX_APK_BYTES] for unit testing & download guard.
     */
    internal fun validateDownloadSize(contentLength: Long, maxBytes: Long = MAX_APK_BYTES): Boolean {
        if (contentLength < 0L) return true // unknown chunked size; enforced dynamically while streaming
        return contentLength <= maxBytes
    }

    fun updatesDirectory(context: Context): File {
        val dir = File(context.cacheDir, UPDATES_CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun sanitizeVersionForFileName(version: String): String {
        val safe = normalizeVersion(version).replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return safe.ifEmpty { "update" }
    }

    fun targetApkFile(context: Context, version: String): File {
        val fileName = "Equiliser-Pro-v${sanitizeVersionForFileName(version)}.apk"
        return File(updatesDirectory(context), fileName)
    }

    fun cleanupOldApks(context: Context, keepFilePath: String? = null) {
        runCatching {
            val dir = File(context.cacheDir, UPDATES_CACHE_DIR)
            if (!dir.isDirectory) return
            val keepCanonical = keepFilePath?.let { runCatching { File(it).canonicalPath }.getOrNull() }
            dir.listFiles()?.forEach { file ->
                val isKeep = keepCanonical != null &&
                    runCatching { file.canonicalPath == keepCanonical }.getOrDefault(false)
                if (!isKeep) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun openUnknownSourcesSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun signingCertSha256Set(packageInfo: PackageInfo): Set<String> {
        val result = LinkedHashSet<String>()
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = packageInfo.signingInfo ?: return emptySet()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures
        }
        signatures?.forEach { sig ->
            val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            result.add(digest.joinToString("") { "%02x".format(it) })
        }
        return result
    }

    @Suppress("DEPRECATION")
    private fun packageVersionCode(packageInfo: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            packageInfo.versionCode.toLong()
        }
    }

    /**
     * Verifies downloaded APK archive metadata before launching the system installer:
     * 1) `packageName == context.packageName`
     * 2) `longVersionCode > currentLongVersionCode`
     * 3) Signing certificate SHA-256 matches installed app (fail closed in release builds).
     */
    fun verifyDownloadedApkArchive(context: Context, apkFile: File): Result<Unit> = runCatching {
        require(apkFile.isFile && apkFile.length() > 0L) { "Downloaded APK file is missing or empty" }
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archiveInfo: PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
        }
        requireNotNull(archiveInfo) { "Downloaded file is not a valid Android APK archive" }
        require(archiveInfo.packageName == context.packageName) {
            "APK package mismatch (expected ${context.packageName}, got ${archiveInfo.packageName})"
        }

        val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, flags)
        }
        val newCode = packageVersionCode(archiveInfo)
        val curCode = packageVersionCode(installedInfo)
        require(newCode > curCode) {
            "Refusing downgrade or duplicate APK build ($newCode <= $curCode)"
        }

        val installedCerts = signingCertSha256Set(installedInfo)
        val archiveCerts = signingCertSha256Set(archiveInfo)
        if (!BuildConfig.DEBUG) {
            require(installedCerts.isNotEmpty() && archiveCerts.isNotEmpty()) {
                "Unable to read APK signing certificate for verification"
            }
            require(installedCerts.intersect(archiveCerts).isNotEmpty()) {
                "APK signing certificate does not match the installed app"
            }
        }
    }

    /**
     * Streams the official release APK to `cacheDir/updates/`, verifies SHA-256 (fail closed),
     * and validates APK metadata/signature via `PackageManager.getPackageArchiveInfo`.
     */
    suspend fun downloadAndVerifyApk(
        context: Context,
        info: ReleaseUpdateInfo,
        onProgress: (bytesDownloaded: Long, totalBytes: Long, percent: Int) -> Unit,
        onVerifying: () -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val asset = info.apkAsset
            ?: return@withContext Result.failure(IllegalStateException("Release does not include an Android APK asset"))
        if (!isTrustedHttpsUrl(asset.downloadUrl)) {
            return@withContext Result.failure(IllegalArgumentException("Untrusted APK download URL"))
        }
        val expectedHash = asset.sha256?.trim()?.lowercase(Locale.ROOT)
        if (expectedHash.isNullOrEmpty() || !SHA256_REGEX.matches(expectedHash)) {
            return@withContext Result.failure(
                IllegalStateException("Published SHA-256 checksum is missing; refusing unverified in-app install")
            )
        }
        if (!validateDownloadSize(asset.sizeBytes)) {
            return@withContext Result.failure(
                IllegalStateException("APK exceeds maximum allowed size (${MAX_APK_BYTES / (1024 * 1024)} MiB)")
            )
        }

        val destFile = targetApkFile(context, info.latestVersion)
        val tempFile = File(destFile.parentFile, "${destFile.name}.part")
        cleanupOldApks(context, keepFilePath = destFile.absolutePath)

        try {
            var currentUrl = asset.downloadUrl
            var connection: HttpURLConnection? = null
            var code = -1
            for (hop in 0..MAX_REDIRECTS) {
                coroutineContext.ensureActive()
                require(isTrustedHttpsUrl(currentUrl)) { "Untrusted redirect URL during APK download" }
                val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = DOWNLOAD_CONNECT_TIMEOUT_MS
                    readTimeout = DOWNLOAD_READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "EquiliserPro-Android/${normalizeVersion(BuildConfig.VERSION_NAME)}")
                }
                code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")?.trim()
                    conn.disconnect()
                    require(!location.isNullOrBlank()) { "Redirect missing Location header" }
                    val resolved = URL(URL(currentUrl), location).toString()
                    require(isTrustedHttpsUrl(resolved)) { "Redirected to untrusted host" }
                    currentUrl = resolved
                    continue
                }
                connection = conn
                break
            }

            val activeConn = connection
                ?: throw IllegalStateException("Too many redirects while downloading APK")
            try {
                if (code !in 200..299) {
                    throw IllegalStateException("APK download failed with HTTP $code")
                }
                val finalUrl = activeConn.url?.toString() ?: currentUrl
                require(isTrustedHttpsUrl(finalUrl)) { "Redirected to untrusted host" }

                val headerLen = activeConn.contentLengthLong
                if (!validateDownloadSize(headerLen)) {
                    throw IllegalStateException("APK exceeds maximum allowed size (${MAX_APK_BYTES / (1024 * 1024)} MiB)")
                }
                val totalBytes = when {
                    headerLen > 0L -> headerLen
                    asset.sizeBytes > 0L -> asset.sizeBytes
                    else -> -1L
                }

                var bytesDownloaded = 0L
                var lastEmitMs = 0L
                val buffer = ByteArray(32 * 1024)
                activeConn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            bytesDownloaded += read
                            if (bytesDownloaded > MAX_APK_BYTES) {
                                throw IllegalStateException("APK exceeded maximum allowed size while downloading")
                            }
                            output.write(buffer, 0, read)
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastEmitMs >= PROGRESS_THROTTLE_MS || (totalBytes > 0L && bytesDownloaded >= totalBytes)) {
                                lastEmitMs = nowMs
                                val pct = if (totalBytes > 0L) {
                                    ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    -1
                                }
                                onProgress(bytesDownloaded, totalBytes, pct)
                            }
                        }
                        output.flush()
                    }
                }
            } finally {
                activeConn.disconnect()
            }

            coroutineContext.ensureActive()
            onVerifying()

            val shaResult = FileInputStream(tempFile).use { verifyStreamSha256(it, expectedHash) }
            if (!shaResult.matched) {
                runCatching { tempFile.delete() }
                return@withContext Result.failure(IllegalStateException(shaResult.message))
            }

            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }

            verifyDownloadedApkArchive(context, destFile).getOrElse { err ->
                runCatching { destFile.delete() }
                return@withContext Result.failure(err)
            }

            cleanupOldApks(context, keepFilePath = destFile.absolutePath)
            Result.success(destFile)
        } catch (ce: CancellationException) {
            runCatching { tempFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            Result.failure(t)
        }
    }

    /**
     * Launches Android's system Package Installer for a verified APK under `cacheDir/updates/`.
     */
    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        require(apkFile.isFile && apkFile.length() > 0L) { "Verified APK file not found" }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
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
