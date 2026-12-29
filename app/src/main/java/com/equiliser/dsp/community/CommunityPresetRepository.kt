package com.equiliser.dsp.community

import android.content.Context
import android.content.Intent
import com.equiliser.dsp.BuildConfig
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqBandConfig
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.EqStageMode
import com.equiliser.dsp.model.PersistedDspConfig
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class CommunityPresetItem(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("author") val author: String,
    @SerializedName("description") val description: String,
    @SerializedName("tags") val tags: List<String> = emptyList(),
    @SerializedName("upvotes") val upvotes: Int = 0,
    @SerializedName("downloads") val downloads: Int = 0,
    @SerializedName("bands") val bands: List<Float> = emptyList(),
    @SerializedName("preampDb") val preampDb: Float = 0f,
    @SerializedName("bassBoostPercent") val bassBoostPercent: Float = 0f,
    @SerializedName("virtualizerPercent") val virtualizerPercent: Float = 0f,
    @SerializedName("isUpvotedByUser") val isUpvotedByUser: Boolean = false
)

data class CommunityPresetsFeed(
    @SerializedName("schemaVersion") val schemaVersion: Int = 1,
    @SerializedName("updatedAt") val updatedAt: String = "",
    @SerializedName("presets") val presets: List<CommunityPresetItem> = emptyList()
)

data class CommunityLoadResult(
    val presets: List<CommunityPresetItem>,
    val isFromLiveNetwork: Boolean,
    val updatedAt: String,
    val pendingSyncCount: Int = 0
)

data class PendingCommunityAction(
    @SerializedName("type") val type: String, // "upvote", "download", "publish"
    @SerializedName("presetId") val presetId: String,
    @SerializedName("delta") val delta: Int = 1,
    @SerializedName("payloadJson") val payloadJson: String? = null,
    @SerializedName("createdAtMs") val createdAtMs: Long = System.currentTimeMillis()
)

data class CommunitySyncSummary(
    val flushedCount: Int,
    val remainingCount: Int,
    val isBackendConfigured: Boolean
)

/**
 * Pluggable real backend abstraction for Live Community Hub.
 * Replaces local-only counters with remote REST sync when an HTTPS community API
 * endpoint is configured, while gracefully falling back to offline cache + bundled feed.
 */
interface CommunityBackendClient {
    suspend fun fetchFeed(): CommunityPresetsFeed?
    suspend fun syncUpvote(presetId: String, delta: Int): Boolean
    suspend fun syncDownload(presetId: String): Boolean
    suspend fun publishPreset(item: CommunityPresetItem): Boolean
}

class HttpCommunityBackendClient(
    private val feedUrlProvider: () -> String,
    private val apiBaseUrlProvider: () -> String,
    private val bearerTokenProvider: () -> String?
) : CommunityBackendClient {
    private val gson = Gson()

    override suspend fun fetchFeed(): CommunityPresetsFeed? = withContext(Dispatchers.IO) {
        val apiBase = apiBaseUrlProvider().trim().trimEnd('/')
        val url = if (apiBase.startsWith("https://")) "$apiBase/presets" else feedUrlProvider()
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_500
                setRequestProperty("Accept", "application/json")
                bearerTokenProvider()?.takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("Authorization", "Bearer $it")
                }
            }
            try {
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    gson.fromJson(body, CommunityPresetsFeed::class.java)
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    override suspend fun syncUpvote(presetId: String, delta: Int): Boolean =
        postAction("/presets/$presetId/upvote", mapOf("delta" to delta))

    override suspend fun syncDownload(presetId: String): Boolean =
        postAction("/presets/$presetId/download", mapOf("delta" to 1))

    override suspend fun publishPreset(item: CommunityPresetItem): Boolean =
        postAction("/presets", item)

    private suspend fun postAction(path: String, bodyObj: Any): Boolean = withContext(Dispatchers.IO) {
        val apiBase = apiBaseUrlProvider().trim().trimEnd('/')
        if (!apiBase.startsWith("https://")) return@withContext false
        if (com.equiliser.dsp.ecosystem.EncryptedCloudCrypto.validateHttpsEndpoint(apiBase).isFailure) {
            return@withContext false
        }
        runCatching {
            val conn = (URL(apiBase + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4_500
                readTimeout = 6_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                bearerTokenProvider()?.takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("Authorization", "Bearer $it")
                }
            }
            try {
                val payload = gson.toJson(bodyObj).toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(payload) }
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }
}

/**
 * Live Community Presets Hub repository with real HTTPS backend sync abstraction,
 * offline pending action queue (upvotes, downloads, preset submissions),
 * SharedPreferences offline cache, and bundled asset fallback.
 */
class CommunityPresetRepository(
    private val appContext: Context,
    private val customBackendClient: CommunityBackendClient? = null
) {

    companion object {
        private const val REMOTE_FEED_URL =
            "https://raw.githubusercontent.com/akarsh-tiwari/Equiliser-pro/main/app/src/main/assets/community_presets.json"
        private const val ASSET_FALLBACK_NAME = "community_presets.json"
        private const val PREFS_NAME = "equiliser_community_hub_prefs"
        private const val KEY_CACHED_JSON = "cached_feed_json"
        private const val KEY_UPVOTED_IDS = "upvoted_preset_ids"
        private const val KEY_EXTRA_DOWNLOADS_PREFIX = "extra_dl_"
        private const val KEY_PENDING_QUEUE = "pending_sync_actions_json"
        private const val KEY_BACKEND_API_URL = "community_api_base_url"
        private const val KEY_BACKEND_TOKEN_ENC = "community_api_token_enc"
    }

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val prettyGson = GsonBuilder().setPrettyPrinting().create()

    private val backendClient: CommunityBackendClient = customBackendClient ?: HttpCommunityBackendClient(
        feedUrlProvider = { REMOTE_FEED_URL },
        apiBaseUrlProvider = { getBackendEndpointUrl() },
        bearerTokenProvider = {
            com.equiliser.dsp.security.EncryptedPreferenceVault.decrypt(
                prefs.getString(KEY_BACKEND_TOKEN_ENC, null)
            )
        }
    )

    fun configureLiveBackend(apiBaseUrl: String, bearerToken: String? = null): Result<Unit> = runCatching {
        val trimmed = apiBaseUrl.trim()
        if (trimmed.isNotEmpty()) {
            com.equiliser.dsp.ecosystem.EncryptedCloudCrypto.validateHttpsEndpoint(trimmed).getOrThrow()
        }
        val edit = prefs.edit().putString(KEY_BACKEND_API_URL, trimmed)
        if (bearerToken != null) {
            if (bearerToken.isBlank()) {
                edit.remove(KEY_BACKEND_TOKEN_ENC)
            } else {
                edit.putString(
                    KEY_BACKEND_TOKEN_ENC,
                    com.equiliser.dsp.security.EncryptedPreferenceVault.encrypt(bearerToken.trim())
                )
            }
        }
        edit.apply()
    }

    fun getBackendEndpointUrl(): String = prefs.getString(KEY_BACKEND_API_URL, "").orEmpty()

    fun getPendingSyncCount(): Int = loadPendingActions().size

    suspend fun loadPresets(forceRefreshNetwork: Boolean = false): CommunityLoadResult =
        withContext(Dispatchers.IO) {
            if (forceRefreshNetwork) {
                syncPendingEngagement()
            }
            var liveFeed: CommunityPresetsFeed? = null
            if (forceRefreshNetwork || prefs.getString(KEY_CACHED_JSON, null).isNullOrBlank()) {
                liveFeed = backendClient.fetchFeed()
                if (liveFeed != null && liveFeed.presets.isNotEmpty()) {
                    prefs.edit().putString(KEY_CACHED_JSON, gson.toJson(liveFeed)).apply()
                }
            }

            val cachedFeed = if (liveFeed == null) {
                prefs.getString(KEY_CACHED_JSON, null)?.let { raw ->
                    runCatching { gson.fromJson(raw, CommunityPresetsFeed::class.java) }.getOrNull()
                }
            } else {
                null
            }

            val bundledFeed = if (liveFeed == null && (cachedFeed == null || cachedFeed.presets.isEmpty())) {
                readBundledFallbackFeed()
            } else {
                null
            }

            val chosen = sanitizeFeed(liveFeed ?: cachedFeed ?: bundledFeed ?: CommunityPresetsFeed())
            CommunityLoadResult(
                presets = decorateWithLocalEngagement(chosen.presets),
                isFromLiveNetwork = liveFeed != null,
                updatedAt = chosen.updatedAt,
                pendingSyncCount = loadPendingActions().size
            )
        }

    fun toggleUpvote(presetId: String, currentList: List<CommunityPresetItem>): List<CommunityPresetItem> {
        val upvoted = prefs.getStringSet(KEY_UPVOTED_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
        val nowUpvoted = if (presetId in upvoted) {
            upvoted.remove(presetId)
            false
        } else {
            upvoted.add(presetId)
            true
        }
        prefs.edit().putStringSet(KEY_UPVOTED_IDS, upvoted).apply()
        val delta = if (nowUpvoted) 1 else -1
        enqueuePendingAction(PendingCommunityAction(type = "upvote", presetId = presetId, delta = delta))
        return currentList.map { item ->
            if (item.id != presetId) {
                item
            } else {
                item.copy(
                    upvotes = (item.upvotes + delta).coerceAtLeast(0),
                    isUpvotedByUser = nowUpvoted
                )
            }
        }
    }

    fun incrementDownload(presetId: String, currentList: List<CommunityPresetItem>): List<CommunityPresetItem> {
        val key = KEY_EXTRA_DOWNLOADS_PREFIX + presetId
        val nextExtra = prefs.getInt(key, 0) + 1
        prefs.edit().putInt(key, nextExtra).apply()
        enqueuePendingAction(PendingCommunityAction(type = "download", presetId = presetId, delta = 1))
        return currentList.map { item ->
            if (item.id == presetId) item.copy(downloads = item.downloads + 1) else item
        }
    }

    suspend fun publishPresetToHub(
        name: String,
        author: String,
        config: PersistedDspConfig
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val submission = CommunityPresetItem(
                id = "comm_user_" + UUID.randomUUID().toString().take(8),
                name = name.trim().ifBlank { "My Equiliser Pro Curve" },
                author = author.trim().ifBlank { "@EquiliserUser" },
                description = "Published from Equiliser Pro v${BuildConfig.VERSION_NAME}",
                tags = listOf("Community", "10-Band"),
                upvotes = 1,
                downloads = 1,
                bands = config.bands.map { it.gainDb },
                preampDb = config.preampDb,
                bassBoostPercent = config.bassBoostPercent,
                virtualizerPercent = config.virtualizerPercent
            )
            val publishedLive = backendClient.publishPreset(submission)
            if (!publishedLive) {
                enqueuePendingAction(
                    PendingCommunityAction(
                        type = "publish",
                        presetId = submission.id,
                        payloadJson = gson.toJson(submission)
                    )
                )
            }
            publishedLive
        }
    }

    suspend fun syncPendingEngagement(): CommunitySyncSummary = withContext(Dispatchers.IO) {
        val queue = loadPendingActions()
        val configured = customBackendClient != null || getBackendEndpointUrl().startsWith("https://")
        if (queue.isEmpty() || !configured) {
            return@withContext CommunitySyncSummary(0, queue.size, configured)
        }
        val remaining = mutableListOf<PendingCommunityAction>()
        var flushed = 0
        for (action in queue) {
            val ok = when (action.type) {
                "upvote" -> backendClient.syncUpvote(action.presetId, action.delta)
                "download" -> backendClient.syncDownload(action.presetId)
                "publish" -> action.payloadJson?.let { raw ->
                    runCatching { gson.fromJson(raw, CommunityPresetItem::class.java) }.getOrNull()
                }?.let { backendClient.publishPreset(it) } ?: true
                else -> true
            }
            if (ok) flushed++ else remaining.add(action)
        }
        savePendingActions(remaining)
        CommunitySyncSummary(flushed, remaining.size, configured)
    }

    private fun loadPendingActions(): MutableList<PendingCommunityAction> {
        val raw = prefs.getString(KEY_PENDING_QUEUE, null) ?: return mutableListOf()
        return runCatching {
            gson.fromJson(raw, Array<PendingCommunityAction>::class.java)?.toMutableList() ?: mutableListOf()
        }.getOrElse { mutableListOf() }
    }

    private fun savePendingActions(actions: List<PendingCommunityAction>) {
        prefs.edit().putString(KEY_PENDING_QUEUE, gson.toJson(actions.takeLast(128))).apply()
    }

    private fun enqueuePendingAction(action: PendingCommunityAction) {
        val queue = loadPendingActions()
        queue.add(action)
        savePendingActions(queue)
    }

    fun toEqPreset(item: CommunityPresetItem): EqPreset {
        val bands = DspConstants.ISO_FREQUENCIES.mapIndexed { idx, hz ->
            val gain = item.bands.getOrElse(idx) { 0f }
            EqBandConfig(
                index = idx,
                frequencyHz = hz,
                gainDb = gain,
                qFactor = DspConstants.DEFAULT_Q_FACTOR,
                enabled = true
            ).clamped()
        }
        return EqPreset(
            id = "comm_" + UUID.randomUUID().toString().take(8),
            name = item.name.trim().ifEmpty { "Community Preset" },
            subtitle = "${item.author} • ${item.description}".take(110),
            category = "Custom",
            isBuiltIn = false,
            bands = bands,
            preampDb = item.preampDb.coerceIn(DspConstants.MIN_PREAMP_DB, DspConstants.MAX_PREAMP_DB),
            autoPreamp = true,
            bassBoostPercent = item.bassBoostPercent.coerceIn(0f, 100f),
            virtualizerPercent = item.virtualizerPercent.coerceIn(0f, 100f),
            limiterEnabled = true,
            stageMode = EqStageMode.DUAL_PRE_POST
        )
    }

    fun sharePresetSubmission(context: Context, name: String, author: String, config: PersistedDspConfig): Result<Unit> {
        return runCatching {
            val submission = CommunityPresetItem(
                id = "comm_user_" + UUID.randomUUID().toString().take(8),
                name = name.trim().ifBlank { "My Equiliser Pro Curve" },
                author = author.trim().ifBlank { "@EquiliserUser" },
                description = "Submitted from Equiliser Pro v${BuildConfig.VERSION_NAME}",
                tags = listOf("Community", "10-Band"),
                upvotes = 1,
                downloads = 1,
                bands = config.bands.map { it.gainDb },
                preampDb = config.preampDb,
                bassBoostPercent = config.bassBoostPercent,
                virtualizerPercent = config.virtualizerPercent
            )
            val json = prettyGson.toJson(submission)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Equiliser Pro Community Preset: ${submission.name}")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Equiliser Pro Community Preset Submission\n\n$json"
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(shareIntent, "Submit My Preset").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    private fun readBundledFallbackFeed(): CommunityPresetsFeed {
        return runCatching {
            val raw = appContext.assets.open(ASSET_FALLBACK_NAME).bufferedReader().use { it.readText() }
            gson.fromJson(raw, CommunityPresetsFeed::class.java) ?: CommunityPresetsFeed()
        }.getOrElse { CommunityPresetsFeed() }
    }

    private fun sanitizeFeed(feed: CommunityPresetsFeed?): CommunityPresetsFeed {
        if (feed == null) return CommunityPresetsFeed()
        val rawPresets: List<CommunityPresetItem?> = feed.presets ?: emptyList()
        val cleanPresets = rawPresets.mapNotNull { item ->
            if (item == null) return@mapNotNull null
            val safeId = (item.id as String?)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val safeName = (item.name as String?)?.trim()?.ifEmpty { "Community Preset" } ?: "Community Preset"
            val safeAuthor = (item.author as String?)?.trim()?.ifEmpty { "@EquiliserUser" } ?: "@EquiliserUser"
            val safeDesc = (item.description as String?)?.trim().orEmpty()
            val safeTags = (item.tags as List<*>?)?.mapNotNull { it as? String } ?: emptyList()
            val safeBands = (item.bands as List<*>?)?.map { raw ->
                val f = (raw as? Number)?.toFloat() ?: 0f
                if (f.isFinite()) f.coerceIn(-12f, 12f) else 0f
            } ?: emptyList()
            CommunityPresetItem(
                id = safeId,
                name = safeName,
                author = safeAuthor,
                description = safeDesc,
                tags = safeTags,
                upvotes = item.upvotes.coerceAtLeast(0),
                downloads = item.downloads.coerceAtLeast(0),
                bands = safeBands,
                preampDb = if (item.preampDb.isFinite()) item.preampDb.coerceIn(-15f, 15f) else 0f,
                bassBoostPercent = if (item.bassBoostPercent.isFinite()) item.bassBoostPercent.coerceIn(0f, 100f) else 0f,
                virtualizerPercent = if (item.virtualizerPercent.isFinite()) item.virtualizerPercent.coerceIn(0f, 100f) else 0f,
                isUpvotedByUser = item.isUpvotedByUser
            )
        }
        return CommunityPresetsFeed(
            schemaVersion = feed.schemaVersion,
            updatedAt = (feed.updatedAt as String?).orEmpty(),
            presets = cleanPresets
        )
    }

    private fun decorateWithLocalEngagement(items: List<CommunityPresetItem>): List<CommunityPresetItem> {
        val upvotedSet = prefs.getStringSet(KEY_UPVOTED_IDS, emptySet()).orEmpty()
        return items.map { item ->
            val isUp = item.id in upvotedSet
            val extraDl = prefs.getInt(KEY_EXTRA_DOWNLOADS_PREFIX + item.id, 0)
            item.copy(
                upvotes = item.upvotes + if (isUp) 1 else 0,
                downloads = item.downloads + extraDl,
                isUpvotedByUser = isUp
            )
        }
    }
}
