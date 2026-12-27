package com.equiliser.dsp.preset

import com.equiliser.dsp.model.AutoEqHeadphoneProfile

/**
 * 500+ Harman-target 10-band ISO parametric headphone/IEM/TWS calibration profiles
 * applied in series prior to user EQ, with Bluetooth device-name auto-suggestion.
 */
object AutoEqDatabase {

    private val LEGACY_ALIASES = mapOf(
        "beats_studio_pro_v1" to "beats_studio_pro"
    )

    private val STOP_TOKENS = setOf(
        "pro", "buds", "air", "ear", "tws", "anc", "gen", "wireless", "bluetooth",
        "headphones", "headset", "earbuds", "audio", "the", "plus", "max", "mini",
        "edition", "le", "usb", "usbc", "lightning", "ohm", "series", "stereo"
    )

    val profiles: List<AutoEqHeadphoneProfile> by lazy {
        AutoEqCatalogData.parseAll()
    }

    val categories: List<String> = listOf("All", "TWS", "Over-Ear", "IEM", "Neckband", "Gaming", "In-Ear")

    val brands: List<String> by lazy {
        profiles.map { it.brand }.distinct().sorted()
    }

    private val byId: Map<String, AutoEqHeadphoneProfile> by lazy {
        profiles.associateBy { it.id }
    }

    fun profileForId(id: String?): AutoEqHeadphoneProfile? {
        if (id.isNullOrBlank()) return null
        val canonical = LEGACY_ALIASES[id] ?: id
        return byId[canonical]
    }

    fun search(query: String, category: String = "All"): List<AutoEqHeadphoneProfile> {
        val trimmed = query.trim().lowercase()
        val tokens = if (trimmed.isEmpty()) emptyList() else trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val cat = category.trim()
        return profiles.filter { profile ->
            val catMatch = cat.isEmpty() || cat.equals("All", ignoreCase = true) ||
                profile.category.equals(cat, ignoreCase = true)
            if (!catMatch) return@filter false
            if (tokens.isEmpty()) return@filter true
            val haystack = "${profile.brand} ${profile.model} ${profile.category}".lowercase()
            tokens.all { haystack.contains(it) }
        }
    }

    /**
     * Weighted fuzzy matcher for Bluetooth A2DP / BLE / USB device names.
     * Strips common prefixes/suffixes (e.g., "LE-", "'s ", "(ANC)") and ranks candidate
     * profiles by exact model match, full brand+model match, and distinctive token overlap.
     */
    fun suggestForDeviceName(deviceName: String?): AutoEqHeadphoneProfile? {
        if (deviceName.isNullOrBlank()) return null
        val cleanedDisplay = deviceName
            .replace(Regex("^LE[-_\\s]+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^[A-Za-z0-9]+['’]s\\s+"), "")
            .trim()
        val cleanKey = normalizeMatchKey(cleanedDisplay)
        if (cleanKey.length < 3) return null

        val lower = cleanedDisplay.lowercase()
        val inputTokens = tokenize(lower)

        var bestProfile: AutoEqHeadphoneProfile? = null
        var bestScore = 0

        for (profile in profiles) {
            val brandKey = normalizeMatchKey(profile.brand)
            val baseModelRaw = profile.model.substringBefore("(").substringBefore("/").trim()
            val modelKey = normalizeMatchKey(baseModelRaw)
            val fullKey = brandKey + modelKey

            var score = 0
            if (cleanKey == fullKey || cleanKey == modelKey) {
                score += 120
            } else if (fullKey.length >= 6 && cleanKey.contains(fullKey)) {
                score += 95 + minOf(fullKey.length, 20)
            } else if (modelKey.length >= 5 && cleanKey.contains(modelKey)) {
                score += 75 + minOf(modelKey.length, 18)
                if (cleanKey.contains(brandKey)) score += 20
            } else if (cleanKey.length >= 6 && modelKey.contains(cleanKey)) {
                score += 60
            }

            if (score == 0) {
                val brandMatched = lower.contains(profile.brand.lowercase()) ||
                    (brandKey.length >= 4 && cleanKey.contains(brandKey))
                if (brandMatched) {
                    val modelTokens = tokenize(profile.model.lowercase())
                    val distinctive = modelTokens.filter { it.length >= 2 && it !in STOP_TOKENS }
                    val matchedDistinctive = distinctive.count { tok ->
                        inputTokens.contains(tok) || (tok.length >= 4 && lower.contains(tok))
                    }
                    if (matchedDistinctive > 0) {
                        score = 35 + matchedDistinctive * 18
                        if (matchedDistinctive == distinctive.size && distinctive.isNotEmpty()) {
                            score += 20
                        }
                    }
                }
            }

            if (score > bestScore) {
                bestScore = score
                bestProfile = profile
            }
        }

        if (bestProfile != null && bestScore >= 45) {
            return bestProfile
        }

        // Canonical fallback rules for generic Bluetooth advertisement names
        return when {
            lower.contains("airpods pro") -> if (lower.contains("3")) profileForId("apple_airpods_pro_3") else profileForId("apple_airpods_pro_2")
            lower.contains("airpods max") -> profileForId("apple_airpods_max")
            lower.contains("airpods") -> profileForId("apple_airpods_4")
            lower.contains("1000xm5") || lower.contains("xm5") -> if (lower.contains("wf")) profileForId("sony_wf1000xm5") else profileForId("sony_wh1000xm5")
            lower.contains("1000xm4") || lower.contains("xm4") -> if (lower.contains("wf")) profileForId("sony_wf1000xm4") else profileForId("sony_wh1000xm4")
            lower.contains("buds2 pro") || lower.contains("buds 2 pro") -> profileForId("samsung_buds2_pro")
            lower.contains("buds3 pro") || lower.contains("buds 3 pro") -> profileForId("samsung_buds3_pro")
            lower.contains("momentum 4") -> profileForId("sennheiser_momentum_4")
            lower.contains("oneplus") -> if (lower.contains("nord")) profileForId("oneplus_nord_buds_2") else profileForId("oneplus_buds_pro_2")
            lower.contains("nothing") -> if (lower.contains("ear (a)") || lower.contains("ear a")) profileForId("nothing_ear_a") else profileForId("nothing_ear_2024")
            lower.contains("boat") || lower.contains("airdopes") -> profileForId("boat_airdopes_141")
            lower.contains("rockerz") -> profileForId("boat_rockerz_450")
            lower.contains("realme") -> profileForId("realme_buds_air_5_pro")
            lower.contains("moondrop") -> profileForId("moondrop_chu_2")
            else -> bestProfile?.takeIf { bestScore >= 35 }
        }
    }

    private fun tokenize(raw: String): Set<String> {
        return raw.split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private fun normalizeMatchKey(raw: String): String {
        return raw.lowercase()
            .replace(Regex("\\biii\\b"), "3")
            .replace(Regex("\\bii\\b"), "2")
            .replace(Regex("\\biv\\b"), "4")
            .replace(Regex("[^a-z0-9]"), "")
    }
}
