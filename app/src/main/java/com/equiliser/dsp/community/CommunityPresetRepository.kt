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
    val updatedAt: String
)

/**
 * JSON-backed Community Presets repository loader with remote fetch,
 * SharedPreferences offline cache, bundled asset fallback, and local upvote/download counters.
 */
class CommunityPresetRepository(private val appContext: Context) {

    companion object {
        private const val REMOTE_FEED_URL =
            "https://raw.githubusercontent.com/equiliser-audio/community-presets/main/presets.json"
        private const val ASSET_FALLBACK_NAME = "community_presets.json"
        private const val PREFS_NAME = "equiliser_community_hub_prefs"
        private const val KEY_CACHED_JSON = "cached_feed_json"
        private const val KEY_UPVOTED_IDS = "upvoted_preset_ids"
        private const val KEY_EXTRA_DOWNLOADS_PREFIX = "extra_dl_"
    }

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private val prettyGson = GsonBuilder().setPrettyPrinting().create()

    suspend fun loadPresets(forceRefreshNetwork: Boolean = false): CommunityLoadResult =
        withContext(Dispatchers.IO) {
            var liveFeed: CommunityPresetsFeed? = null
            if (forceRefreshNetwork || prefs.getString(KEY_CACHED_JSON, null).isNullOrBlank()) {
                liveFeed = fetchRemoteFeedSafe()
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
                updatedAt = chosen.updatedAt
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
        return currentList.map { item ->
            if (item.id != presetId) {
                item
            } else {
                val delta = if (nowUpvoted) 1 else -1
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
        return currentList.map { item ->
            if (item.id == presetId) item.copy(downloads = item.downloads + 1) else item
        }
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

    private fun fetchRemoteFeedSafe(): CommunityPresetsFeed? {
        return runCatching {
            val conn = (URL(REMOTE_FEED_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3500
                readTimeout = 3500
                setRequestProperty("Accept", "application/json")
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
