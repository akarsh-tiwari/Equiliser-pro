package com.equiliser.dsp.ecosystem

import android.content.Context
import android.os.Build
import com.equiliser.dsp.security.EncryptedPreferenceVault
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class CloudSyncBackendType(val label: String, val subtitle: String) {
    @SerializedName("GITHUB_GIST")
    GITHUB_GIST(
        label = "GitHub Secret Gist",
        subtitle = "Zero-knowledge encrypted vault stored in your private GitHub Gist"
    ),

    @SerializedName("GOOGLE_DRIVE_APPDATA")
    GOOGLE_DRIVE_APPDATA(
        label = "Google Drive AppData",
        subtitle = "Encrypted backup stored in your hidden Google Drive appDataFolder"
    ),

    @SerializedName("CUSTOM_HTTPS")
    CUSTOM_HTTPS(
        label = "Custom HTTPS Sync Server",
        subtitle = "Self-hosted or studio HTTPS endpoint with Bearer auth"
    )
}

data class EncryptedSyncEnvelope(
    @SerializedName("format") val format: String = "EQSYNC2",
    @SerializedName("kdf") val kdf: String = "PBKDF2WithHmacSHA256",
    @SerializedName("iterations") val iterations: Int = 120_000,
    @SerializedName("saltB64") val saltB64: String = "",
    @SerializedName("ivB64") val ivB64: String = "",
    @SerializedName("ciphertextB64") val ciphertextB64: String = "",
    @SerializedName("platform") val platform: String = "android",
    @SerializedName("deviceName") val deviceName: String = "",
    @SerializedName("updatedAtEpochMs") val updatedAtEpochMs: Long = System.currentTimeMillis()
)

data class CloudSyncPushResult(
    val remoteId: String,
    val updatedAtEpochMs: Long,
    val bytesUploaded: Int
)

data class CloudSyncUiState(
    val backendType: CloudSyncBackendType = CloudSyncBackendType.GITHUB_GIST,
    val customEndpointUrl: String = "",
    val hasTokenConfigured: Boolean = false,
    val remoteVaultId: String = "",
    val isSyncing: Boolean = false,
    val lastSyncEpochMs: Long = 0L,
    val statusMessage: String = "Zero-knowledge E2E cloud sync idle"
)

/**
 * Pure-JVM zero-knowledge AES-256-GCM + PBKDF2-HMAC-SHA256 cross-platform sync cipher.
 * Identical wire format (`EQSYNC2`) across Android, macOS (CryptoKit/CommonCrypto),
 * Windows (Node crypto), and Safari (WebCrypto).
 */
object EncryptedCloudCrypto {
    const val FORMAT_VERSION = "EQSYNC2"
    const val KDF_NAME = "PBKDF2WithHmacSHA256"
    const val PBKDF2_ITERATIONS = 120_000
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    const val MIN_PASSPHRASE_LEN = 8
    private val AAD_BYTES = "equiliser-pro-sync-v2".toByteArray(Charsets.UTF_8)

    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()
    private val secureRandom = SecureRandom()

    fun encryptToEnvelopeJson(
        plaintextUtf8: String,
        passphrase: String,
        platform: String = "android",
        deviceName: String = "Equiliser Pro"
    ): Result<String> = runCatching {
        require(passphrase.length >= MIN_PASSPHRASE_LEN) {
            "Sync passphrase must be at least $MIN_PASSPHRASE_LEN characters."
        }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveAes256Key(passphrase, salt, PBKDF2_ITERATIONS)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(AAD_BYTES)
        val ciphertext = cipher.doFinal(plaintextUtf8.toByteArray(Charsets.UTF_8))

        val b64 = Base64.getEncoder()
        val envelope = EncryptedSyncEnvelope(
            format = FORMAT_VERSION,
            kdf = KDF_NAME,
            iterations = PBKDF2_ITERATIONS,
            saltB64 = b64.encodeToString(salt),
            ivB64 = b64.encodeToString(iv),
            ciphertextB64 = b64.encodeToString(ciphertext),
            platform = platform,
            deviceName = deviceName.take(64),
            updatedAtEpochMs = System.currentTimeMillis()
        )
        gson.toJson(envelope)
    }

    fun decryptEnvelopeJson(envelopeJson: String, passphrase: String): Result<String> = runCatching {
        require(passphrase.isNotEmpty()) { "Passphrase is required to decrypt cloud backup." }
        val envelope = gson.fromJson(envelopeJson, EncryptedSyncEnvelope::class.java)
            ?: throw IllegalArgumentException("Malformed encrypted sync envelope.")
        require(envelope.format == FORMAT_VERSION) {
            "Unsupported encrypted sync format: ${envelope.format}"
        }
        require(envelope.iterations in 100_000..1_000_000) {
            "Invalid KDF iteration count."
        }
        val b64 = Base64.getDecoder()
        val salt = b64.decode(envelope.saltB64)
        val iv = b64.decode(envelope.ivB64)
        val ciphertext = b64.decode(envelope.ciphertextB64)
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES && ciphertext.size > 16) {
            "Corrupted encrypted sync parameters."
        }

        val key = deriveAes256Key(passphrase, salt, envelope.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(AAD_BYTES)
        val plainBytes = cipher.doFinal(ciphertext)
        String(plainBytes, Charsets.UTF_8)
    }

    private fun deriveAes256Key(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_NAME)
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    const val MAX_HTTP_RESPONSE_BYTES = 1_048_576

    fun readBoundedUtf8(stream: InputStream?, maxBytes: Int = MAX_HTTP_RESPONSE_BYTES): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        stream.use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalStateException("Response exceeds maximum allowed size ($maxBytes bytes).")
                }
                out.write(buf, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun isBlockedIpv4Bytes(b: ByteArray): Boolean {
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        val b2 = b[2].toInt() and 0xFF
        return when {
            b0 == 0 -> true                                // 0.0.0.0/8 (unspecified/this network)
            b0 == 10 -> true                               // 10.0.0.0/8 (RFC1918)
            b0 == 100 && b1 in 64..127 -> true             // 100.64.0.0/10 (CGNAT)
            b0 == 127 -> true                              // 127.0.0.0/8 (loopback)
            b0 == 169 && b1 == 254 -> true                 // 169.254.0.0/16 (link-local / cloud metadata)
            b0 == 172 && b1 in 16..31 -> true              // 172.16.0.0/12 (RFC1918)
            b0 == 192 && b1 == 0 && b2 == 0 -> true        // 192.0.0.0/24 (IETF protocol assignments)
            b0 == 192 && b1 == 168 -> true                 // 192.168.0.0/16 (RFC1918)
            b0 == 198 && b1 in 18..19 -> true              // 198.18.0.0/15 (benchmarking)
            b0 >= 224 -> true                              // multicast + reserved (224.0.0.0/3)
            else -> false
        }
    }

    fun isBlockedIpAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            return isBlockedIpv4Bytes(bytes)
        }
        if (addr is Inet6Address && bytes.size == 16) {
            // Unique Local Address fc00::/7
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return true
            // IPv4-mapped IPv6 ::ffff:0:0/96
            val isV4Mapped = (0..9).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (isV4Mapped) {
                return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16))
            }
        }
        return false
    }

    private fun looksLikeNonCanonicalIpv4(host: String): Boolean {
        // Pure integer (e.g. 2130706433), hex (0x7f000001), or leading-zero octal dotted forms
        if (host.matches(Regex("^\\d+$"))) return true
        if (host.startsWith("0x", ignoreCase = true)) return true
        val parts = host.split('.')
        if (parts.size in 2..4 && parts.all { it.matches(Regex("^(0x[0-9a-fA-F]+|\\d+)$")) }) {
            if (parts.size != 4) return true
            if (parts.any { it.startsWith("0x", ignoreCase = true) || (it.length > 1 && it.startsWith("0")) }) {
                return true
            }
        }
        return false
    }

    fun validateHttpsEndpoint(rawUrl: String, resolveDns: Boolean = false): Result<URI> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.startsWith("https://", ignoreCase = true)) {
            "Cloud sync endpoint must use HTTPS."
        }
        val uri = URI(trimmed)
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "Cloud sync endpoint must use HTTPS."
        }
        require(uri.rawUserInfo.isNullOrEmpty()) {
            "Embedded credentials in sync URL are blocked."
        }
        val rawHost = uri.host?.trim()?.lowercase() ?: throw IllegalArgumentException("Missing host in sync URL.")
        val host = rawHost.removePrefix("[").removeSuffix("]")
        require(host.isNotEmpty()) { "Missing host in sync URL." }
        require(
            host != "localhost" &&
                host != "metadata.google.internal" &&
                host != "metadata" &&
                !host.endsWith(".localhost") &&
                !host.endsWith(".local") &&
                !host.endsWith(".internal")
        ) {
            "Loopback and local hosts are blocked for cloud sync endpoints."
        }
        require(!looksLikeNonCanonicalIpv4(host)) {
            "Non-canonical IP address syntax is blocked for cloud sync endpoints."
        }

        val isIpLiteral = host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")) || host.contains(':')
        if (isIpLiteral) {
            val addr = InetAddress.getByName(host)
            require(!isBlockedIpAddress(addr)) {
                "Private or loopback IP addresses are blocked for cloud sync endpoints."
            }
        } else if (resolveDns) {
            val addresses = InetAddress.getAllByName(host)
            require(addresses.isNotEmpty()) { "Sync host did not resolve to any IP address." }
            require(addresses.none { isBlockedIpAddress(it) }) {
                "Cloud sync endpoint resolves to a private or loopback IP address."
            }
        }
        uri
    }
}

interface CloudSyncProvider {
    suspend fun pushEnvelope(
        envelopeJson: String,
        accessToken: String,
        existingRemoteId: String?
    ): Result<CloudSyncPushResult>

    suspend fun pullEnvelope(
        accessToken: String,
        existingRemoteId: String?
    ): Result<Pair<String, String>>
}

/**
 * Private GitHub Secret Gist backup provider (`equiliser_pro_encrypted_vault.json`).
 * Zero hardcoded credentials; uses user-supplied fine-grained PAT (gist scope) stored in AndroidKeyStore.
 */
class GitHubGistSyncProvider : CloudSyncProvider {
    companion object {
        private const val GIST_API_BASE = "https://api.github.com/gists"
        private const val VAULT_FILENAME = "equiliser_pro_encrypted_vault.json"
        private const val MAX_RESPONSE_BYTES = 1_048_576
    }

    private val gson = Gson()

    override suspend fun pushEnvelope(
        envelopeJson: String,
        accessToken: String,
        existingRemoteId: String?
    ): Result<CloudSyncPushResult> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotEmpty()) { "GitHub Personal Access Token (gist scope) is required." }

            val targetGistId = existingRemoteId?.trim()?.takeIf { it.isNotEmpty() }
                ?: discoverExistingVaultGistId(token)

            val fileEntry = JsonObject().apply { addProperty("content", envelopeJson) }
            val filesObj = JsonObject().apply { add(VAULT_FILENAME, fileEntry) }
            val payload = JsonObject().apply {
                addProperty("description", "Equiliser Pro Encrypted Cross-Platform Backup Vault")
                addProperty("public", false)
                add("files", filesObj)
            }

            val endpoint = if (targetGistId != null) "$GIST_API_BASE/$targetGistId" else GIST_API_BASE
            val method = if (targetGistId != null) "PATCH" else "POST"
            val responseText = executeJsonRequest(endpoint, method, token, gson.toJson(payload))
            val parsed = JsonParser.parseString(responseText).asJsonObject
            val id = parsed.get("id")?.asString ?: targetGistId.orEmpty()
            CloudSyncPushResult(
                remoteId = id,
                updatedAtEpochMs = System.currentTimeMillis(),
                bytesUploaded = envelopeJson.toByteArray(Charsets.UTF_8).size
            )
        }
    }

    override suspend fun pullEnvelope(
        accessToken: String,
        existingRemoteId: String?
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotEmpty()) { "GitHub Personal Access Token (gist scope) is required." }

            val gistId = existingRemoteId?.trim()?.takeIf { it.isNotEmpty() }
                ?: discoverExistingVaultGistId(token)
                ?: throw IllegalStateException("No Equiliser Pro encrypted Gist found on this GitHub account.")

            val responseText = executeJsonRequest("$GIST_API_BASE/$gistId", "GET", token, null)
            val parsed = JsonParser.parseString(responseText).asJsonObject
            val files = parsed.getAsJsonObject("files")
                ?: throw IllegalStateException("Gist response contained no files.")
            val fileObj = files.getAsJsonObject(VAULT_FILENAME)
                ?: throw IllegalStateException("Encrypted vault file '$VAULT_FILENAME' not found in Gist.")
            val content = fileObj.get("content")?.asString
                ?: throw IllegalStateException("Encrypted vault content is empty.")
            gistId to content
        }
    }

    private fun discoverExistingVaultGistId(token: String): String? {
        return runCatching {
            val response = executeJsonRequest("$GIST_API_BASE?per_page=30", "GET", token, null)
            val arr = JsonParser.parseString(response).asJsonArray
            for (elem in arr) {
                val obj = elem.asJsonObject
                val files = obj.getAsJsonObject("files") ?: continue
                if (files.has(VAULT_FILENAME)) {
                    return@runCatching obj.get("id")?.asString
                }
            }
            null
        }.getOrNull()
    }

    private fun executeJsonRequest(urlStr: String, method: String, token: String, body: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "EquiliserPro-Android")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = EncryptedCloudCrypto.readBoundedUtf8(stream, MAX_RESPONSE_BYTES)
            if (code !in 200..299) {
                throw IllegalStateException("GitHub Gist HTTP $code")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Google Drive hidden `appDataFolder` encrypted backup provider.
 * Uses a user-authorized Google OAuth2 bearer token (`drive.appdata` scope).
 */
class GoogleDriveAppDataSyncProvider : CloudSyncProvider {
    companion object {
        private const val DRIVE_FILES_API = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_API = "https://www.googleapis.com/upload/drive/v3/files"
        private const val VAULT_FILENAME = "equiliser_pro_encrypted_vault.json"
    }

    override suspend fun pushEnvelope(
        envelopeJson: String,
        accessToken: String,
        existingRemoteId: String?
    ): Result<CloudSyncPushResult> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotEmpty()) { "Google Drive OAuth access token (drive.appdata) is required." }

            val fileId = existingRemoteId?.trim()?.takeIf { it.isNotEmpty() }
                ?: findExistingAppDataFileId(token)

            val updatedId = if (fileId != null) {
                uploadMediaPatch(fileId, envelopeJson, token)
                fileId
            } else {
                createMultipartAppDataFile(envelopeJson, token)
            }

            CloudSyncPushResult(
                remoteId = updatedId,
                updatedAtEpochMs = System.currentTimeMillis(),
                bytesUploaded = envelopeJson.toByteArray(Charsets.UTF_8).size
            )
        }
    }

    override suspend fun pullEnvelope(
        accessToken: String,
        existingRemoteId: String?
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = accessToken.trim()
            require(token.isNotEmpty()) { "Google Drive OAuth access token (drive.appdata) is required." }

            val fileId = existingRemoteId?.trim()?.takeIf { it.isNotEmpty() }
                ?: findExistingAppDataFileId(token)
                ?: throw IllegalStateException("No Equiliser Pro vault found in Google Drive appDataFolder.")

            val conn = (URL("$DRIVE_FILES_API/$fileId?alt=media").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Google Drive download HTTP ${conn.responseCode}")
                }
                val content = EncryptedCloudCrypto.readBoundedUtf8(conn.inputStream)
                fileId to content
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun findExistingAppDataFileId(token: String): String? {
        val q = URLEncoder.encode("name='$VAULT_FILENAME' and trashed=false", "UTF-8")
        val url = "$DRIVE_FILES_API?spaces=appDataFolder&q=$q&fields=files(id,name,modifiedTime)&pageSize=5"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 10_000
            setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = EncryptedCloudCrypto.readBoundedUtf8(conn.inputStream)
            val files = JsonParser.parseString(body).asJsonObject.getAsJsonArray("files") ?: return null
            if (files.size() > 0) files[0].asJsonObject.get("id")?.asString else null
        } finally {
            conn.disconnect()
        }
    }

    private fun createMultipartAppDataFile(envelopeJson: String, token: String): String {
        val boundary = "eqpro_boundary_${System.currentTimeMillis()}"
        val metadata = """{"name":"$VAULT_FILENAME","parents":["appDataFolder"],"mimeType":"application/json"}"""
        val body = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(envelopeJson).append("\r\n")
            append("--").append(boundary).append("--\r\n")
        }
        val conn = (URL("$DRIVE_UPLOAD_API?uploadType=multipart&fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Google Drive create HTTP ${conn.responseCode}")
            }
            val resp = EncryptedCloudCrypto.readBoundedUtf8(conn.inputStream)
            JsonParser.parseString(resp).asJsonObject.get("id")?.asString
                ?: throw IllegalStateException("Google Drive response missing file ID.")
        } finally {
            conn.disconnect()
        }
    }

    private fun uploadMediaPatch(fileId: String, envelopeJson: String, token: String) {
        val conn = (URL("$DRIVE_UPLOAD_API/$fileId?uploadType=media").openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            doOutput = true
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(envelopeJson.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Google Drive update HTTP ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Custom self-hosted HTTPS sync endpoint (PUT to upload, GET to download `EQSYNC2` JSON).
 */
class CustomHttpsCloudSyncProvider(
    private val endpointUrlProvider: () -> String
) : CloudSyncProvider {
    override suspend fun pushEnvelope(
        envelopeJson: String,
        accessToken: String,
        existingRemoteId: String?
    ): Result<CloudSyncPushResult> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = EncryptedCloudCrypto.validateHttpsEndpoint(endpointUrlProvider(), resolveDns = true).getOrThrow()
            val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (accessToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
                }
            }
            try {
                conn.outputStream.use { it.write(envelopeJson.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Custom Sync HTTP ${conn.responseCode}")
                }
                CloudSyncPushResult(
                    remoteId = uri.toString(),
                    updatedAtEpochMs = System.currentTimeMillis(),
                    bytesUploaded = envelopeJson.toByteArray(Charsets.UTF_8).size
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    override suspend fun pullEnvelope(
        accessToken: String,
        existingRemoteId: String?
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = EncryptedCloudCrypto.validateHttpsEndpoint(endpointUrlProvider(), resolveDns = true).getOrThrow()
            val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/json")
                if (accessToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
                }
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Custom Sync download HTTP ${conn.responseCode}")
                }
                val body = EncryptedCloudCrypto.readBoundedUtf8(conn.inputStream)
                uri.toString() to body
            } finally {
                conn.disconnect()
            }
        }
    }
}

/**
 * Encrypted cross-platform cloud sync coordinator.
 * Tokens are persisted strictly via hardware-backed [EncryptedPreferenceVault];
 * user encryption passphrases are never persisted in plaintext.
 */
class EncryptedCloudSyncManager(
    appContext: Context
) {
    companion object {
        private const val PREFS_NAME = "equiliser_encrypted_cloud_sync_prefs"
        private const val KEY_BACKEND = "backend_type"
        private const val KEY_CUSTOM_URL = "custom_endpoint_url"
        private const val KEY_TOKEN_ENC = "provider_token_enc"
        private const val KEY_REMOTE_ID = "remote_vault_id"
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    }

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gistProvider = GitHubGistSyncProvider()
    private val driveProvider = GoogleDriveAppDataSyncProvider()
    private val customProvider = CustomHttpsCloudSyncProvider { _state.value.customEndpointUrl }

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<CloudSyncUiState> = _state.asStateFlow()

    private fun tokenKey(backend: CloudSyncBackendType): String = "${KEY_TOKEN_ENC}_${backend.name}"
    private fun remoteIdKey(backend: CloudSyncBackendType): String = "${KEY_REMOTE_ID}_${backend.name}"
    private fun lastSyncKey(backend: CloudSyncBackendType): String = "${KEY_LAST_SYNC_MS}_${backend.name}"

    private fun loadInitialState(): CloudSyncUiState {
        val backendName = prefs.getString(KEY_BACKEND, CloudSyncBackendType.GITHUB_GIST.name)
        val backend = CloudSyncBackendType.entries.firstOrNull { it.name == backendName }
            ?: CloudSyncBackendType.GITHUB_GIST
        val hasToken = !getDecryptedToken(backend).isNullOrBlank()
        return CloudSyncUiState(
            backendType = backend,
            customEndpointUrl = prefs.getString(KEY_CUSTOM_URL, "").orEmpty(),
            hasTokenConfigured = hasToken,
            remoteVaultId = prefs.getString(remoteIdKey(backend), "").orEmpty(),
            lastSyncEpochMs = prefs.getLong(lastSyncKey(backend), 0L)
        )
    }

    private fun getDecryptedToken(backend: CloudSyncBackendType = _state.value.backendType): String? {
        return EncryptedPreferenceVault.decrypt(prefs.getString(tokenKey(backend), null))
    }

    fun selectBackend(backendType: CloudSyncBackendType) {
        prefs.edit().putString(KEY_BACKEND, backendType.name).apply()
        _state.value = _state.value.copy(
            backendType = backendType,
            hasTokenConfigured = !getDecryptedToken(backendType).isNullOrBlank(),
            remoteVaultId = prefs.getString(remoteIdKey(backendType), "").orEmpty(),
            lastSyncEpochMs = prefs.getLong(lastSyncKey(backendType), 0L),
            statusMessage = "Selected ${backendType.label}"
        )
    }

    fun configureCredentials(token: String?, customEndpointUrl: String? = null) {
        val backend = _state.value.backendType
        val edit = prefs.edit()
        var encryptError: String? = null
        if (!token.isNullOrBlank()) {
            val encrypted = runCatching { EncryptedPreferenceVault.encrypt(token.trim()) }
            encrypted.fold(
                onSuccess = { edit.putString(tokenKey(backend), it) },
                onFailure = { err -> encryptError = err.message ?: "KeyStore encryption failed" }
            )
        }
        var validatedUrl = _state.value.customEndpointUrl
        if (customEndpointUrl != null) {
            val trimmed = customEndpointUrl.trim()
            if (trimmed.isNotEmpty()) {
                val urlCheck = EncryptedCloudCrypto.validateHttpsEndpoint(trimmed)
                if (urlCheck.isFailure) {
                    encryptError = "Invalid custom HTTPS endpoint: ${urlCheck.exceptionOrNull()?.message}"
                } else {
                    validatedUrl = trimmed
                    edit.putString(KEY_CUSTOM_URL, trimmed)
                }
            } else {
                validatedUrl = ""
                edit.remove(KEY_CUSTOM_URL)
            }
        }
        edit.apply()
        _state.value = _state.value.copy(
            customEndpointUrl = validatedUrl,
            hasTokenConfigured = !getDecryptedToken(backend).isNullOrBlank(),
            statusMessage = encryptError?.let { "Error: $it" }
                ?: "Cloud sync credentials encrypted in AndroidKeyStore"
        )
    }

    fun clearCredentials() {
        val backend = _state.value.backendType
        prefs.edit()
            .remove(tokenKey(backend))
            .remove(remoteIdKey(backend))
            .remove(KEY_TOKEN_ENC)
            .remove(KEY_REMOTE_ID)
            .apply()
        _state.value = _state.value.copy(
            hasTokenConfigured = false,
            remoteVaultId = "",
            statusMessage = "Cloud credentials cleared"
        )
    }

    suspend fun pushEncryptedBackup(
        backupJson: String,
        passphrase: String
    ): Result<CloudSyncPushResult> {
        val backend = _state.value.backendType
        val token = getDecryptedToken(backend).orEmpty()
        _state.value = _state.value.copy(isSyncing = true, statusMessage = "Encrypting (AES-256-GCM) & uploading...")
        val encrypted = EncryptedCloudCrypto.encryptToEnvelopeJson(
            plaintextUtf8 = backupJson,
            passphrase = passphrase,
            platform = "android",
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        )
        if (encrypted.isFailure) {
            val err = encrypted.exceptionOrNull() ?: IllegalStateException("Encryption failed")
            _state.value = _state.value.copy(isSyncing = false, statusMessage = err.message ?: "Encryption failed")
            return Result.failure(err)
        }

        val provider = activeProvider()
        val result = provider.pushEnvelope(
            envelopeJson = encrypted.getOrThrow(),
            accessToken = token,
            existingRemoteId = _state.value.remoteVaultId.takeIf { it.isNotBlank() }
        )
        result.fold(
            onSuccess = { pushed ->
                prefs.edit()
                    .putString(remoteIdKey(backend), pushed.remoteId)
                    .putLong(lastSyncKey(backend), pushed.updatedAtEpochMs)
                    .apply()
                _state.value = _state.value.copy(
                    isSyncing = false,
                    remoteVaultId = pushed.remoteId,
                    lastSyncEpochMs = pushed.updatedAtEpochMs,
                    statusMessage = "Uploaded ${pushed.bytesUploaded}B E2E encrypted backup"
                )
            },
            onFailure = { err ->
                _state.value = _state.value.copy(
                    isSyncing = false,
                    statusMessage = "Upload failed: ${err.message}"
                )
            }
        )
        return result
    }

    suspend fun pullAndDecryptBackup(passphrase: String): Result<String> {
        val backend = _state.value.backendType
        val token = getDecryptedToken(backend).orEmpty()
        _state.value = _state.value.copy(isSyncing = true, statusMessage = "Fetching encrypted backup...")
        val pulled = activeProvider().pullEnvelope(
            accessToken = token,
            existingRemoteId = _state.value.remoteVaultId.takeIf { it.isNotBlank() }
        )
        if (pulled.isFailure) {
            val err = pulled.exceptionOrNull() ?: IllegalStateException("Cloud fetch failed")
            _state.value = _state.value.copy(isSyncing = false, statusMessage = "Fetch failed: ${err.message}")
            return Result.failure(err)
        }
        val (remoteId, envelopeJson) = pulled.getOrThrow()
        val decrypted = EncryptedCloudCrypto.decryptEnvelopeJson(envelopeJson, passphrase)
        decrypted.fold(
            onSuccess = {
                val now = System.currentTimeMillis()
                prefs.edit()
                    .putString(remoteIdKey(backend), remoteId)
                    .putLong(lastSyncKey(backend), now)
                    .apply()
                _state.value = _state.value.copy(
                    isSyncing = false,
                    remoteVaultId = remoteId,
                    lastSyncEpochMs = now,
                    statusMessage = "Decrypted & restored cross-platform vault"
                )
            },
            onFailure = { err ->
                _state.value = _state.value.copy(
                    isSyncing = false,
                    statusMessage = "Decryption failed (wrong passphrase or corrupted vault)"
                )
            }
        )
        return decrypted
    }

    private fun activeProvider(): CloudSyncProvider = when (_state.value.backendType) {
        CloudSyncBackendType.GITHUB_GIST -> gistProvider
        CloudSyncBackendType.GOOGLE_DRIVE_APPDATA -> driveProvider
        CloudSyncBackendType.CUSTOM_HTTPS -> customProvider
    }
}
