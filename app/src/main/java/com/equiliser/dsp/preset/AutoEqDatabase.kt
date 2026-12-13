package com.equiliser.dsp.preset

import com.equiliser.dsp.model.AutoEqHeadphoneProfile

/**
 * Harman-target 10-band ISO parametric headphone calibration profiles applied in series prior to user EQ,
 * and convertible directly to parametric APO filter curves via [AutoEqParser].
 */
object AutoEqDatabase {

    private val LEGACY_ALIASES = mapOf(
        "moondrop_blessing_3" to "moondrop_chu_2",
        "beats_studio_pro" to "jbl_tune_760nc"
    )

    private fun q(vararg qs: Float): List<Float> = qs.toList()

    val profiles: List<AutoEqHeadphoneProfile> = listOf(
        // 1-4: Sony
        AutoEqHeadphoneProfile("sony_wh1000xm5", "Sony", "WH-1000XM5", "Over-Ear", -4.5f, listOf(1.2f, -1.8f, -4.2f, -3.4f, 0.6f, 2.2f, 3.8f, 3.4f, -0.6f, 2.6f), q(0.9f, 1.1f, 1.3f, 1.4f, 1.4f, 1.3f, 1.2f, 1.3f, 1.7f, 1.0f)),
        AutoEqHeadphoneProfile("sony_wh1000xm4", "Sony", "WH-1000XM4", "Over-Ear", -5.2f, listOf(0.6f, -2.6f, -5.0f, -3.8f, 0.8f, 2.4f, 4.2f, 3.6f, -1.0f, 2.8f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.4f, 1.3f, 1.2f, 1.3f, 1.8f, 1.0f)),
        AutoEqHeadphoneProfile("sony_wf1000xm5", "Sony", "WF-1000XM5", "TWS", -3.8f, listOf(1.8f, -0.6f, -2.8f, -2.4f, 0.5f, 1.8f, 3.2f, 3.0f, -1.2f, 2.2f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.05f)),
        AutoEqHeadphoneProfile("sony_wf1000xm4", "Sony", "WF-1000XM4", "TWS", -4.0f, listOf(1.4f, -1.2f, -3.2f, -2.6f, 0.4f, 1.6f, 3.6f, 3.4f, -0.8f, 2.4f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.2f, 1.3f, 1.8f, 1.0f)),
        AutoEqHeadphoneProfile("sony_linkbuds_s", "Sony", "LinkBuds S", "TWS", -3.4f, listOf(1.6f, -0.8f, -2.6f, -2.2f, 0.6f, 1.8f, 2.8f, 2.4f, -1.4f, 1.8f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.05f)),
        AutoEqHeadphoneProfile("sony_wh_ch720n", "Sony", "WH-CH720N", "Over-Ear", -4.4f, listOf(0.8f, -2.0f, -4.0f, -3.0f, 0.6f, 2.0f, 3.4f, 3.0f, -1.2f, 2.0f), q(0.9f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.25f, 1.35f, 1.8f, 1.0f)),

        // 7-12: Apple
        AutoEqHeadphoneProfile("apple_airpods_pro_2", "Apple", "AirPods Pro 2", "TWS", -2.5f, listOf(1.8f, 0.6f, -1.4f, -1.8f, 0.2f, 1.4f, 2.2f, 2.0f, -1.2f, 1.4f), q(0.95f, 1.2f, 1.4f, 1.5f, 1.4f, 1.35f, 1.25f, 1.35f, 1.95f, 1.05f)),
        AutoEqHeadphoneProfile("apple_airpods_3", "Apple", "AirPods 3", "TWS", -3.2f, listOf(3.8f, 1.8f, -1.4f, -1.6f, 0.4f, 1.4f, 2.4f, 2.0f, -1.2f, 1.8f), q(0.9f, 1.15f, 1.4f, 1.5f, 1.4f, 1.35f, 1.25f, 1.35f, 1.8f, 1.0f)),
        AutoEqHeadphoneProfile("apple_airpods_pro_1", "Apple", "AirPods Pro (1st Gen)", "TWS", -3.2f, listOf(3.2f, 1.4f, -1.2f, -1.6f, 0.5f, 1.8f, 2.6f, 2.2f, -1.6f, 1.8f), q(0.9f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("apple_airpods_4", "Apple", "AirPods 4 (ANC)", "TWS", -3.0f, listOf(3.4f, 1.6f, -1.8f, -1.2f, 0.4f, 1.2f, 2.4f, 2.1f, -1.0f, 1.5f), q(0.9f, 1.15f, 1.35f, 1.5f, 1.4f, 1.35f, 1.25f, 1.35f, 1.85f, 1.0f)),
        AutoEqHeadphoneProfile("apple_airpods_max", "Apple", "AirPods Max", "Over-Ear", -3.6f, listOf(2.2f, 0.8f, -1.6f, -1.4f, 0.6f, 1.6f, 3.2f, 3.4f, -0.8f, 2.0f), q(0.9f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.2f, 1.25f, 1.7f, 1.0f)),
        AutoEqHeadphoneProfile("apple_earpods", "Apple", "EarPods (USB-C / 3.5mm)", "In-Ear", -4.2f, listOf(4.6f, 2.4f, -1.4f, -2.0f, 0.8f, 1.6f, 2.8f, 2.2f, -1.4f, 2.4f), q(0.85f, 1.1f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.8f, 0.95f)),

        // 13-16: Samsung
        AutoEqHeadphoneProfile("samsung_buds2_pro", "Samsung", "Galaxy Buds2 Pro", "TWS", -2.6f, listOf(1.6f, 0.4f, -1.4f, -1.6f, 0.4f, 1.4f, 2.0f, 1.2f, -2.2f, 1.2f), q(0.95f, 1.2f, 1.4f, 1.5f, 1.4f, 1.35f, 1.3f, 1.4f, 2.1f, 1.05f)),
        AutoEqHeadphoneProfile("samsung_buds_fe", "Samsung", "Galaxy Buds FE", "TWS", -3.2f, listOf(1.2f, -0.8f, -2.4f, -2.2f, 0.4f, 1.6f, 2.8f, 2.4f, -1.6f, 1.6f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.05f)),
        AutoEqHeadphoneProfile("samsung_buds3_pro", "Samsung", "Galaxy Buds3 Pro", "TWS", -2.8f, listOf(1.2f, 0.2f, -1.8f, -1.8f, 0.4f, 1.6f, 2.4f, 1.8f, -1.6f, 1.4f), q(0.95f, 1.2f, 1.4f, 1.5f, 1.4f, 1.3f, 1.25f, 1.35f, 1.95f, 1.05f)),
        AutoEqHeadphoneProfile("samsung_buds2", "Samsung", "Galaxy Buds2", "TWS", -3.0f, listOf(1.8f, 0.2f, -1.8f, -2.0f, 0.4f, 1.4f, 2.4f, 1.6f, -1.8f, 1.6f), q(0.95f, 1.2f, 1.4f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 2.0f, 1.05f)),

        // 17-21: OnePlus
        AutoEqHeadphoneProfile("oneplus_buds_pro_2", "OnePlus", "Buds Pro 2", "TWS", -4.0f, listOf(0.6f, -1.6f, -3.6f, -2.8f, 0.6f, 2.0f, 3.4f, 2.8f, -1.8f, 1.6f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.2f, 1.3f, 2.0f, 1.0f)),
        AutoEqHeadphoneProfile("oneplus_buds_z2", "OnePlus", "Buds Z2", "TWS", -4.4f, listOf(0.4f, -2.0f, -4.0f, -3.2f, 0.6f, 2.2f, 3.6f, 2.8f, -1.6f, 1.8f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.2f, 1.3f, 1.95f, 1.0f)),
        AutoEqHeadphoneProfile("oneplus_buds_3", "OnePlus", "Buds 3", "TWS", -3.8f, listOf(0.8f, -1.4f, -3.2f, -2.6f, 0.8f, 2.2f, 3.2f, 2.6f, -1.4f, 1.8f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.2f, 1.3f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("oneplus_nord_buds_2", "OnePlus", "Nord Buds 2", "TWS", -4.6f, listOf(-0.4f, -2.4f, -4.2f, -3.4f, 0.8f, 2.4f, 3.6f, 3.0f, -1.6f, 2.0f), q(0.9f, 1.15f, 1.25f, 1.35f, 1.4f, 1.25f, 1.2f, 1.3f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("oneplus_bullets_z2", "OnePlus", "Bullets Wireless Z2", "Neckband", -4.8f, listOf(-0.6f, -2.8f, -4.6f, -3.6f, 0.8f, 2.4f, 3.8f, 3.2f, -1.4f, 2.2f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.4f, 1.25f, 1.2f, 1.3f, 1.85f, 1.0f)),

        // 22-24: Nothing / CMF
        AutoEqHeadphoneProfile("nothing_ear_2", "Nothing", "Ear (2)", "TWS", -3.4f, listOf(1.0f, -1.0f, -2.8f, -2.4f, 0.6f, 2.0f, 2.8f, 2.2f, -1.8f, 1.6f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 2.0f, 1.05f)),
        AutoEqHeadphoneProfile("nothing_ear_a", "Nothing", "Ear (a)", "TWS", -3.8f, listOf(0.8f, -1.4f, -3.4f, -2.8f, 0.6f, 2.0f, 3.0f, 2.4f, -1.4f, 1.8f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.05f)),
        AutoEqHeadphoneProfile("cmf_buds_pro_2", "CMF", "Buds Pro 2", "TWS", -4.6f, listOf(-0.4f, -2.6f, -4.4f, -3.4f, 0.8f, 2.2f, 3.6f, 3.0f, -1.6f, 2.0f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.4f, 1.25f, 1.2f, 1.3f, 1.9f, 1.0f)),

        // 25-33: boAt, Noise, Boult, Realme, OPPO (Top Indian Sellers)
        AutoEqHeadphoneProfile("boat_airdopes_141", "boAt", "Airdopes 141", "TWS", -5.2f, listOf(-1.0f, -3.2f, -5.0f, -3.8f, 1.0f, 2.8f, 4.2f, 3.4f, -1.8f, 2.4f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.35f, 1.25f, 1.2f, 1.3f, 1.95f, 1.0f)),
        AutoEqHeadphoneProfile("boat_nirvana_ion", "boAt", "Nirvana Ion", "TWS", -5.0f, listOf(-0.8f, -2.8f, -4.6f, -3.6f, 0.8f, 2.6f, 4.0f, 3.4f, -1.6f, 2.2f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.35f, 1.25f, 1.2f, 1.3f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("boat_rockerz_255_pro_plus", "boAt", "Rockerz 255 Pro+", "Neckband", -5.2f, listOf(-1.2f, -3.4f, -5.2f, -4.0f, 1.0f, 2.8f, 4.2f, 3.6f, -1.4f, 2.4f), q(0.9f, 1.1f, 1.2f, 1.35f, 1.35f, 1.25f, 1.2f, 1.3f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("boat_rockerz_450", "boAt", "Rockerz 450 / 550", "Over-Ear", -5.4f, listOf(-1.0f, -3.2f, -5.0f, -4.0f, 1.0f, 2.8f, 4.2f, 3.6f, -1.2f, 2.4f), q(0.9f, 1.1f, 1.2f, 1.35f, 1.35f, 1.25f, 1.2f, 1.3f, 1.85f, 1.0f)),
        AutoEqHeadphoneProfile("noise_buds_vs104", "Noise", "Buds VS104", "TWS", -4.8f, listOf(-0.6f, -2.6f, -4.4f, -3.4f, 0.8f, 2.4f, 3.8f, 3.2f, -1.6f, 2.2f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.35f, 1.25f, 1.2f, 1.3f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("boult_z40_pro", "Boult", "Audio Z40 Pro", "TWS", -5.0f, listOf(-0.8f, -3.0f, -4.8f, -3.6f, 0.8f, 2.6f, 3.8f, 3.2f, -1.6f, 2.2f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.35f, 1.25f, 1.2f, 1.3f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("realme_buds_air_5_pro", "Realme", "Buds Air 5 Pro", "TWS", -3.8f, listOf(0.8f, -1.4f, -3.4f, -2.6f, 0.6f, 2.0f, 3.2f, 2.6f, -1.8f, 1.6f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.25f, 1.35f, 2.0f, 1.05f)),
        AutoEqHeadphoneProfile("realme_buds_wireless_3", "Realme", "Buds Wireless 3", "Neckband", -4.2f, listOf(0.4f, -2.0f, -3.8f, -2.8f, 0.6f, 2.2f, 3.4f, 2.8f, -1.6f, 1.8f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.25f, 1.35f, 1.95f, 1.0f)),
        AutoEqHeadphoneProfile("realme_buds_t300", "Realme", "Buds T300", "TWS", -4.2f, listOf(0.4f, -1.8f, -3.6f, -2.8f, 0.6f, 2.0f, 3.2f, 2.6f, -1.4f, 1.8f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.0f)),
        AutoEqHeadphoneProfile("oppo_enco_air3_pro", "OPPO", "Enco Air3 Pro", "TWS", -3.2f, listOf(1.6f, -0.4f, -2.4f, -2.2f, 0.4f, 1.6f, 2.6f, 2.0f, -1.6f, 1.4f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.95f, 1.05f)),

        // 34-39: JBL & Bose
        AutoEqHeadphoneProfile("jbl_tune_760nc", "JBL", "Tune 760NC", "Over-Ear", -3.0f, listOf(1.4f, -0.4f, -2.0f, -1.8f, 0.4f, 1.6f, 2.4f, 2.0f, -1.2f, 1.4f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.85f, 1.05f)),
        AutoEqHeadphoneProfile("jbl_live_pro_2", "JBL", "Live Pro 2 TWS", "TWS", -3.6f, listOf(1.0f, -1.2f, -3.0f, -2.4f, 0.4f, 1.8f, 2.8f, 2.2f, -1.6f, 1.6f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.95f, 1.05f)),
        AutoEqHeadphoneProfile("bose_qc_ultra", "Bose", "QuietComfort Ultra Headphones", "Over-Ear", -3.4f, listOf(1.0f, -1.2f, -2.8f, -2.2f, 0.4f, 1.8f, 2.8f, 2.6f, -1.2f, 1.8f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.85f, 1.05f)),
        AutoEqHeadphoneProfile("bose_qc45", "Bose", "QuietComfort 45", "Over-Ear", -3.8f, listOf(2.4f, 0.8f, -1.8f, -1.6f, 0.2f, 1.4f, 2.4f, -1.6f, -2.4f, 1.6f), q(0.9f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.6f, 2.0f, 1.0f)),
        AutoEqHeadphoneProfile("bose_qc_earbuds_2", "Bose", "QuietComfort Earbuds II", "TWS", -3.6f, listOf(0.8f, -1.4f, -3.2f, -2.6f, 0.6f, 2.0f, 3.0f, 2.4f, -1.0f, 1.8f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.85f, 1.05f)),

        // 40-44: Sennheiser
        AutoEqHeadphoneProfile("sennheiser_momentum_4", "Sennheiser", "Momentum 4", "Over-Ear", -4.2f, listOf(0.4f, -2.0f, -3.8f, -2.6f, 0.6f, 2.0f, 3.2f, 2.8f, -0.8f, 2.0f), q(0.95f, 1.15f, 1.3f, 1.4f, 1.4f, 1.3f, 1.2f, 1.3f, 1.8f, 1.0f)),
        AutoEqHeadphoneProfile("sennheiser_hd560s", "Sennheiser", "HD 560S", "Over-Ear", -3.2f, listOf(3.4f, 2.0f, 0.2f, -0.6f, 0.0f, 0.4f, -0.8f, -1.8f, 0.4f, 1.4f), q(0.85f, 1.1f, 1.4f, 1.5f, 1.4f, 1.4f, 1.5f, 1.8f, 1.5f, 1.0f)),
        AutoEqHeadphoneProfile("sennheiser_hd600", "Sennheiser", "HD 600", "Over-Ear", -4.8f, listOf(5.2f, 3.6f, 0.4f, -1.2f, -0.6f, 0.4f, 0.2f, -1.4f, 0.8f, 2.4f), q(0.82f, 1.05f, 1.4f, 1.5f, 1.4f, 1.4f, 1.4f, 1.7f, 1.5f, 0.95f)),
        AutoEqHeadphoneProfile("sennheiser_hd650", "Sennheiser", "HD 650 / HD 6XX", "Over-Ear", -4.6f, listOf(5.0f, 3.2f, -0.4f, -1.6f, -0.4f, 0.6f, 1.2f, 1.4f, 1.6f, 2.8f), q(0.82f, 1.05f, 1.4f, 1.5f, 1.4f, 1.35f, 1.3f, 1.35f, 1.4f, 0.95f)),
        AutoEqHeadphoneProfile("sennheiser_ie200", "Sennheiser", "IE 200", "IEM", -2.8f, listOf(2.4f, 1.2f, -1.0f, -1.2f, 0.4f, 1.4f, 2.2f, 1.6f, -2.0f, 1.4f), q(0.95f, 1.2f, 1.4f, 1.5f, 1.4f, 1.35f, 1.3f, 1.4f, 2.1f, 1.05f)),

        // 45-50: Studio & Chi-Fi IEMs
        AutoEqHeadphoneProfile("ath_m50x", "Audio-Technica", "ATH-M50x", "Over-Ear", -3.4f, listOf(1.4f, -0.8f, -2.6f, -1.8f, 0.8f, 1.4f, 2.2f, 1.6f, -2.0f, 1.2f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.35f, 1.3f, 1.25f, 1.35f, 2.05f, 1.05f)),
        AutoEqHeadphoneProfile("beyerdynamic_dt770_80", "Beyerdynamic", "DT 770 Pro (80 Ohm)", "Over-Ear", -3.6f, listOf(2.8f, 0.6f, -1.4f, 0.8f, 1.4f, 1.2f, 1.8f, -1.2f, -3.6f, -1.2f), q(0.9f, 1.15f, 1.35f, 1.4f, 1.35f, 1.3f, 1.3f, 1.7f, 2.4f, 1.1f)),
        AutoEqHeadphoneProfile("beyerdynamic_dt990_250", "Beyerdynamic", "DT 990 Pro (250 Ohm)", "Over-Ear", -4.2f, listOf(4.0f, 1.8f, -1.6f, -1.4f, 0.8f, 1.4f, 2.0f, -1.8f, -4.4f, -1.6f), q(0.85f, 1.1f, 1.35f, 1.45f, 1.35f, 1.3f, 1.3f, 1.8f, 2.5f, 1.1f)),
        AutoEqHeadphoneProfile("moondrop_chu_2", "Moondrop", "Chu II", "IEM", -2.2f, listOf(1.4f, 0.4f, -1.2f, -1.0f, 0.4f, 1.2f, 1.8f, 1.2f, -1.4f, 1.0f), q(0.95f, 1.2f, 1.4f, 1.5f, 1.4f, 1.35f, 1.3f, 1.4f, 1.95f, 1.1f)),
        AutoEqHeadphoneProfile("kz_zsn_pro_x", "KZ", "ZSN Pro X", "IEM", -4.4f, listOf(0.8f, -1.2f, -2.8f, -2.0f, 1.4f, 2.6f, 1.4f, -2.2f, -4.2f, 0.8f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.35f, 1.3f, 1.35f, 1.9f, 2.4f, 1.1f)),
        AutoEqHeadphoneProfile("kz_zs10_pro", "KZ", "ZS10 Pro", "IEM", -4.2f, listOf(1.2f, -1.0f, -2.6f, -1.8f, 1.2f, 2.4f, 1.6f, -1.4f, -3.4f, 1.2f), q(0.95f, 1.2f, 1.35f, 1.45f, 1.35f, 1.3f, 1.35f, 1.75f, 2.2f, 1.05f)),
        AutoEqHeadphoneProfile("sony_ult_wear", "Sony", "ULT Wear", "Over-Ear", -5.4f, listOf(-0.8f, -3.4f, -5.2f, -3.8f, 0.8f, 2.4f, 3.8f, 3.2f, -1.0f, 2.2f), q(0.9f, 1.1f, 1.25f, 1.35f, 1.4f, 1.3f, 1.2f, 1.3f, 1.8f, 1.0f)),
        AutoEqHeadphoneProfile("sennheiser_mtw4", "Sennheiser", "Momentum True Wireless 4", "TWS", -3.2f, listOf(1.0f, -0.8f, -2.4f, -2.0f, 0.4f, 1.8f, 2.6f, 2.2f, -1.4f, 1.8f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.9f, 1.05f)),
        AutoEqHeadphoneProfile("nothing_ear_2024", "Nothing", "Ear (2024)", "TWS", -3.4f, listOf(0.8f, -1.0f, -2.6f, -2.2f, 0.6f, 1.8f, 2.8f, 2.4f, -1.6f, 1.8f), q(0.95f, 1.15f, 1.35f, 1.45f, 1.4f, 1.3f, 1.25f, 1.35f, 1.95f, 1.05f)),
        AutoEqHeadphoneProfile("truthear_hexa", "Truthear", "HEXA", "IEM", -2.4f, listOf(2.2f, 1.2f, -0.4f, -0.6f, 0.2f, 0.8f, 1.4f, 1.0f, -0.8f, 1.2f), q(0.9f, 1.15f, 1.4f, 1.45f, 1.4f, 1.35f, 1.3f, 1.4f, 1.85f, 1.05f))
    )

    private val byId: Map<String, AutoEqHeadphoneProfile> by lazy {
        profiles.associateBy { it.id }
    }

    fun profileForId(id: String?): AutoEqHeadphoneProfile? {
        if (id.isNullOrBlank()) return null
        val canonical = LEGACY_ALIASES[id] ?: id
        return byId[canonical]
    }

    fun search(query: String): List<AutoEqHeadphoneProfile> {
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) return profiles
        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return profiles.filter { profile ->
            val haystack = "${profile.brand} ${profile.model} ${profile.category}".lowercase()
            tokens.all { haystack.contains(it) }
        }
    }

    fun suggestForDeviceName(deviceName: String?): AutoEqHeadphoneProfile? {
        val clean = normalizeMatchKey(deviceName ?: return null)
        if (clean.length < 3) return null
        return profiles.firstOrNull { profile ->
            val full = normalizeMatchKey("${profile.brand} ${profile.model}")
            val modelOnly = normalizeMatchKey(profile.model)
            clean.contains(modelOnly) || modelOnly.contains(clean) || clean.contains(full)
        } ?: profiles.firstOrNull { profile ->
            val tokens = profile.model.lowercase()
                .split(Regex("[\\s/()+]+"))
                .filter { it.length >= 3 && it !in setOf("pro", "buds", "air", "ear", "tws", "anc", "gen") }
            val lower = deviceName.lowercase()
            lower.contains(profile.brand.lowercase()) && tokens.any { lower.contains(it) }
        }
    }

    private fun normalizeMatchKey(raw: String): String {
        return raw.lowercase().replace(Regex("[^a-z0-9]"), "")
    }
}
