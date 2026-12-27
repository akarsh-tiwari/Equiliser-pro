import Foundation

/// Built-in 50-profile AutoEQ Headphone Calibration database (Harman-target 10-band ISO curves).
/// Applied in series before creative EQ so paired headphones/earbuds achieve studio-neutral response.
public enum AutoEqDatabase {

    public static let categories: [String] = [
        "All", "TWS", "Over-Ear", "IEM", "In-Ear", "Neckband"
    ]

    public static let profiles: [AutoEqHeadphoneProfile] = [
        // 1–6: Apple (6)
        AutoEqHeadphoneProfile(id: "apple_airpods_pro_2", brand: "Apple", model: "AirPods Pro 2 (USB-C / Lightning)", category: "TWS", preampDb: -2.5, bandGainsDb: [1.8, 0.6, -1.4, -1.8, 0.2, 1.4, 2.2, 2.0, -1.2, 1.4], bandQs: [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.25, 1.35, 1.95, 1.05]),
        AutoEqHeadphoneProfile(id: "apple_airpods_pro_3", brand: "Apple", model: "AirPods Pro 3 (H3 Adaptive)", category: "TWS", preampDb: -2.2, bandGainsDb: [1.5, 0.4, -1.1, -1.4, 0.2, 1.2, 1.9, 1.8, -0.9, 1.2], bandQs: [0.95, 1.20, 1.42, 1.52, 1.41, 1.35, 1.25, 1.35, 1.90, 1.05]),
        AutoEqHeadphoneProfile(id: "apple_airpods_pro_1", brand: "Apple", model: "AirPods Pro (1st Gen)", category: "TWS", preampDb: -3.2, bandGainsDb: [3.2, 1.4, -1.2, -1.6, 0.5, 1.8, 2.6, 2.2, -1.6, 1.8], bandQs: [0.90, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.00]),
        AutoEqHeadphoneProfile(id: "apple_airpods_4", brand: "Apple", model: "AirPods 4 (ANC)", category: "TWS", preampDb: -3.0, bandGainsDb: [3.4, 1.6, -1.8, -1.2, 0.4, 1.2, 2.4, 2.1, -1.0, 1.5], bandQs: [0.90, 1.15, 1.35, 1.50, 1.40, 1.35, 1.25, 1.35, 1.85, 1.00]),
        AutoEqHeadphoneProfile(id: "apple_airpods_max", brand: "Apple", model: "AirPods Max", category: "Over-Ear", preampDb: -3.6, bandGainsDb: [2.2, 0.8, -1.6, -1.4, 0.6, 1.6, 3.2, 3.4, -0.8, 2.0], bandQs: [0.90, 1.15, 1.35, 1.45, 1.40, 1.30, 1.20, 1.25, 1.70, 1.00]),
        AutoEqHeadphoneProfile(id: "apple_earpods", brand: "Apple", model: "EarPods (USB-C / 3.5mm)", category: "In-Ear", preampDb: -4.2, bandGainsDb: [4.6, 2.4, -1.4, -2.0, 0.8, 1.6, 2.8, 2.2, -1.4, 2.4], bandQs: [0.85, 1.10, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.80, 0.95]),

        // 7–13: Sony (7)
        AutoEqHeadphoneProfile(id: "sony_wh1000xm5", brand: "Sony", model: "WH-1000XM5", category: "Over-Ear", preampDb: -4.5, bandGainsDb: [1.2, -1.8, -4.2, -3.4, 0.6, 2.2, 3.8, 3.4, -0.6, 2.6], bandQs: [0.90, 1.10, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.70, 1.00]),
        AutoEqHeadphoneProfile(id: "sony_wh1000xm4", brand: "Sony", model: "WH-1000XM4", category: "Over-Ear", preampDb: -5.2, bandGainsDb: [0.6, -2.6, -5.0, -3.8, 0.8, 2.4, 4.2, 3.6, -1.0, 2.8], bandQs: [0.90, 1.10, 1.25, 1.35, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),
        AutoEqHeadphoneProfile(id: "sony_wf1000xm5", brand: "Sony", model: "WF-1000XM5", category: "TWS", preampDb: -3.8, bandGainsDb: [1.8, -0.6, -2.8, -2.4, 0.5, 1.8, 3.2, 3.0, -1.2, 2.2], bandQs: [0.95, 1.20, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
        AutoEqHeadphoneProfile(id: "sony_wf1000xm4", brand: "Sony", model: "WF-1000XM4", category: "TWS", preampDb: -4.0, bandGainsDb: [1.4, -1.2, -3.2, -2.6, 0.4, 1.6, 3.6, 3.4, -0.8, 2.4], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),
        AutoEqHeadphoneProfile(id: "sony_linkbuds_s", brand: "Sony", model: "LinkBuds S", category: "TWS", preampDb: -3.4, bandGainsDb: [1.6, -0.8, -2.6, -2.2, 0.6, 1.8, 2.8, 2.4, -1.4, 1.8], bandQs: [0.95, 1.20, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
        AutoEqHeadphoneProfile(id: "sony_wh_ch720n", brand: "Sony", model: "WH-CH720N", category: "Over-Ear", preampDb: -4.4, bandGainsDb: [0.8, -2.0, -4.0, -3.0, 0.6, 2.0, 3.4, 3.0, -1.2, 2.0], bandQs: [0.90, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 1.80, 1.00]),
        AutoEqHeadphoneProfile(id: "sony_ult_wear", brand: "Sony", model: "ULT Wear", category: "Over-Ear", preampDb: -5.4, bandGainsDb: [-0.8, -3.4, -5.2, -3.8, 0.8, 2.4, 3.8, 3.2, -1.0, 2.2], bandQs: [0.90, 1.10, 1.25, 1.35, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),

        // 14–17: Samsung (4)
        AutoEqHeadphoneProfile(id: "samsung_buds2_pro", brand: "Samsung", model: "Galaxy Buds2 Pro", category: "TWS", preampDb: -2.6, bandGainsDb: [1.6, 0.4, -1.4, -1.6, 0.4, 1.4, 2.0, 1.2, -2.2, 1.2], bandQs: [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.30, 1.40, 2.10, 1.05]),
        AutoEqHeadphoneProfile(id: "samsung_buds3_pro", brand: "Samsung", model: "Galaxy Buds3 Pro", category: "TWS", preampDb: -2.8, bandGainsDb: [1.2, 0.2, -1.8, -1.8, 0.4, 1.6, 2.4, 1.8, -1.6, 1.4], bandQs: [0.95, 1.20, 1.40, 1.50, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),
        AutoEqHeadphoneProfile(id: "samsung_buds_fe", brand: "Samsung", model: "Galaxy Buds FE", category: "TWS", preampDb: -3.2, bandGainsDb: [1.2, -0.8, -2.4, -2.2, 0.4, 1.6, 2.8, 2.4, -1.6, 1.6], bandQs: [0.95, 1.20, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
        AutoEqHeadphoneProfile(id: "samsung_buds2", brand: "Samsung", model: "Galaxy Buds2", category: "TWS", preampDb: -3.0, bandGainsDb: [1.8, 0.2, -1.8, -2.0, 0.4, 1.4, 2.4, 1.6, -1.8, 1.6], bandQs: [0.95, 1.20, 1.40, 1.45, 1.40, 1.30, 1.25, 1.35, 2.00, 1.05]),

        // 18–23: Sennheiser (6)
        AutoEqHeadphoneProfile(id: "sennheiser_momentum_4", brand: "Sennheiser", model: "Momentum 4 Wireless", category: "Over-Ear", preampDb: -4.2, bandGainsDb: [0.4, -2.0, -3.8, -2.6, 0.6, 2.0, 3.2, 2.8, -0.8, 2.0], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.80, 1.00]),
        AutoEqHeadphoneProfile(id: "sennheiser_mtw4", brand: "Sennheiser", model: "Momentum True Wireless 4", category: "TWS", preampDb: -3.2, bandGainsDb: [1.0, -0.8, -2.4, -2.0, 0.4, 1.8, 2.6, 2.2, -1.4, 1.8], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
        AutoEqHeadphoneProfile(id: "sennheiser_hd560s", brand: "Sennheiser", model: "HD 560S", category: "Over-Ear", preampDb: -3.2, bandGainsDb: [3.4, 2.0, 0.2, -0.6, 0.0, 0.4, -0.8, -1.8, 0.4, 1.4], bandQs: [0.85, 1.10, 1.40, 1.50, 1.40, 1.40, 1.50, 1.80, 1.50, 1.00]),
        AutoEqHeadphoneProfile(id: "sennheiser_hd600", brand: "Sennheiser", model: "HD 600", category: "Over-Ear", preampDb: -4.8, bandGainsDb: [5.2, 3.6, 0.4, -1.2, -0.6, 0.4, 0.2, -1.4, 0.8, 2.4], bandQs: [0.82, 1.05, 1.40, 1.50, 1.40, 1.40, 1.40, 1.70, 1.50, 0.95]),
        AutoEqHeadphoneProfile(id: "sennheiser_hd650", brand: "Sennheiser", model: "HD 650 / HD 6XX", category: "Over-Ear", preampDb: -4.6, bandGainsDb: [5.0, 3.2, -0.4, -1.6, -0.4, 0.6, 1.2, 1.4, 1.6, 2.8], bandQs: [0.82, 1.05, 1.40, 1.50, 1.40, 1.35, 1.30, 1.35, 1.40, 0.95]),
        AutoEqHeadphoneProfile(id: "sennheiser_ie200", brand: "Sennheiser", model: "IE 200", category: "IEM", preampDb: -2.8, bandGainsDb: [2.4, 1.2, -1.0, -1.2, 0.4, 1.4, 2.2, 1.6, -2.0, 1.4], bandQs: [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.30, 1.40, 2.10, 1.05]),

        // 24–29: Bose, JBL & Beats (6)
        AutoEqHeadphoneProfile(id: "bose_qc_ultra", brand: "Bose", model: "QuietComfort Ultra Headphones", category: "Over-Ear", preampDb: -3.4, bandGainsDb: [1.0, -1.2, -2.8, -2.2, 0.4, 1.8, 2.8, 2.6, -1.2, 1.8], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
        AutoEqHeadphoneProfile(id: "bose_qc45", brand: "Bose", model: "QuietComfort 45", category: "Over-Ear", preampDb: -3.8, bandGainsDb: [2.4, 0.8, -1.8, -1.6, 0.2, 1.4, 2.4, -1.6, -2.4, 1.6], bandQs: [0.90, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.60, 2.00, 1.00]),
        AutoEqHeadphoneProfile(id: "bose_qc_earbuds_2", brand: "Bose", model: "QuietComfort Earbuds II", category: "TWS", preampDb: -3.6, bandGainsDb: [0.8, -1.4, -3.2, -2.6, 0.6, 2.0, 3.0, 2.4, -1.0, 1.8], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
        AutoEqHeadphoneProfile(id: "jbl_tune_760nc", brand: "JBL", model: "Tune 760NC / 770NC", category: "Over-Ear", preampDb: -3.0, bandGainsDb: [1.4, -0.4, -2.0, -1.8, 0.4, 1.6, 2.4, 2.0, -1.2, 1.4], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),
        AutoEqHeadphoneProfile(id: "jbl_live_pro_2", brand: "JBL", model: "Live Pro 2 TWS", category: "TWS", preampDb: -3.6, bandGainsDb: [1.0, -1.2, -3.0, -2.4, 0.4, 1.8, 2.8, 2.2, -1.6, 1.6], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),
        AutoEqHeadphoneProfile(id: "beats_studio_pro", brand: "Beats", model: "Studio Pro", category: "Over-Ear", preampDb: -3.2, bandGainsDb: [1.8, 0.4, -1.8, -1.6, 0.6, 1.8, 2.8, 2.4, -0.8, 1.6], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.85, 1.05]),

        // 30–32: Audio-Technica & Beyerdynamic (3)
        AutoEqHeadphoneProfile(id: "ath_m50x", brand: "Audio-Technica", model: "ATH-M50x", category: "Over-Ear", preampDb: -3.4, bandGainsDb: [1.4, -0.8, -2.6, -1.8, 0.8, 1.4, 2.2, 1.6, -2.0, 1.2], bandQs: [0.95, 1.20, 1.35, 1.45, 1.35, 1.30, 1.25, 1.35, 2.05, 1.05]),
        AutoEqHeadphoneProfile(id: "beyerdynamic_dt770_80", brand: "Beyerdynamic", model: "DT 770 Pro (80 Ohm)", category: "Over-Ear", preampDb: -3.6, bandGainsDb: [2.8, 0.6, -1.4, 0.8, 1.4, 1.2, 1.8, -1.2, -3.6, -1.2], bandQs: [0.90, 1.15, 1.35, 1.40, 1.35, 1.30, 1.30, 1.70, 2.40, 1.10]),
        AutoEqHeadphoneProfile(id: "beyerdynamic_dt990_250", brand: "Beyerdynamic", model: "DT 990 Pro (250 Ohm)", category: "Over-Ear", preampDb: -4.2, bandGainsDb: [4.0, 1.8, -1.6, -1.4, 0.8, 1.4, 2.0, -1.8, -4.4, -1.6], bandQs: [0.85, 1.10, 1.35, 1.45, 1.35, 1.30, 1.30, 1.80, 2.50, 1.10]),

        // 33–37: OnePlus (5)
        AutoEqHeadphoneProfile(id: "oneplus_buds_pro_2", brand: "OnePlus", model: "Buds Pro 2", category: "TWS", preampDb: -4.0, bandGainsDb: [0.6, -1.6, -3.6, -2.8, 0.6, 2.0, 3.4, 2.8, -1.8, 1.6], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 2.00, 1.00]),
        AutoEqHeadphoneProfile(id: "oneplus_buds_3", brand: "OnePlus", model: "Buds 3", category: "TWS", preampDb: -3.8, bandGainsDb: [0.8, -1.4, -3.2, -2.6, 0.8, 2.2, 3.2, 2.6, -1.4, 1.8], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.90, 1.00]),
        AutoEqHeadphoneProfile(id: "oneplus_buds_z2", brand: "OnePlus", model: "Buds Z2", category: "TWS", preampDb: -4.4, bandGainsDb: [0.4, -2.0, -4.0, -3.2, 0.6, 2.2, 3.6, 2.8, -1.6, 1.8], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.20, 1.30, 1.95, 1.00]),
        AutoEqHeadphoneProfile(id: "oneplus_nord_buds_2", brand: "OnePlus", model: "Nord Buds 2", category: "TWS", preampDb: -4.6, bandGainsDb: [-0.4, -2.4, -4.2, -3.4, 0.8, 2.4, 3.6, 3.0, -1.6, 2.0], bandQs: [0.90, 1.15, 1.25, 1.35, 1.40, 1.25, 1.20, 1.30, 1.90, 1.00]),
        AutoEqHeadphoneProfile(id: "oneplus_bullets_z2", brand: "OnePlus", model: "Bullets Wireless Z2", category: "Neckband", preampDb: -4.8, bandGainsDb: [-0.6, -2.8, -4.6, -3.6, 0.8, 2.4, 3.8, 3.2, -1.4, 2.2], bandQs: [0.90, 1.10, 1.25, 1.35, 1.40, 1.25, 1.20, 1.30, 1.85, 1.00]),

        // 38–41: Nothing & CMF (4)
        AutoEqHeadphoneProfile(id: "nothing_ear_2024", brand: "Nothing", model: "Ear (2024)", category: "TWS", preampDb: -3.4, bandGainsDb: [0.8, -1.0, -2.6, -2.2, 0.6, 1.8, 2.8, 2.4, -1.6, 1.8], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 1.95, 1.05]),
        AutoEqHeadphoneProfile(id: "nothing_ear_2", brand: "Nothing", model: "Ear (2)", category: "TWS", preampDb: -3.4, bandGainsDb: [1.0, -1.0, -2.8, -2.4, 0.6, 2.0, 2.8, 2.2, -1.8, 1.6], bandQs: [0.95, 1.15, 1.35, 1.45, 1.40, 1.30, 1.25, 1.35, 2.00, 1.05]),
        AutoEqHeadphoneProfile(id: "nothing_ear_a", brand: "Nothing", model: "Ear (a)", category: "TWS", preampDb: -3.8, bandGainsDb: [0.8, -1.4, -3.4, -2.8, 0.6, 2.0, 3.0, 2.4, -1.4, 1.8], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 1.90, 1.05]),
        AutoEqHeadphoneProfile(id: "cmf_buds_pro_2", brand: "CMF", model: "Buds Pro 2", category: "TWS", preampDb: -4.6, bandGainsDb: [-0.4, -2.6, -4.4, -3.4, 0.8, 2.2, 3.6, 3.0, -1.6, 2.0], bandQs: [0.90, 1.10, 1.25, 1.35, 1.40, 1.25, 1.20, 1.30, 1.90, 1.00]),

        // 42–46: boAt, Noise & Realme (5)
        AutoEqHeadphoneProfile(id: "boat_nirvana_ion", brand: "boAt", model: "Nirvana Ion", category: "TWS", preampDb: -5.0, bandGainsDb: [-0.8, -2.8, -4.6, -3.6, 0.8, 2.6, 4.0, 3.4, -1.6, 2.2], bandQs: [0.90, 1.10, 1.25, 1.35, 1.35, 1.25, 1.20, 1.30, 1.90, 1.00]),
        AutoEqHeadphoneProfile(id: "boat_airdopes_141", brand: "boAt", model: "Airdopes 141", category: "TWS", preampDb: -5.2, bandGainsDb: [-1.0, -3.2, -5.0, -3.8, 1.0, 2.8, 4.2, 3.4, -1.8, 2.4], bandQs: [0.90, 1.10, 1.25, 1.35, 1.35, 1.25, 1.20, 1.30, 1.95, 1.00]),
        AutoEqHeadphoneProfile(id: "boat_rockerz_450", brand: "boAt", model: "Rockerz 450 / 550", category: "Over-Ear", preampDb: -5.4, bandGainsDb: [-1.0, -3.2, -5.0, -4.0, 1.0, 2.8, 4.2, 3.6, -1.2, 2.4], bandQs: [0.90, 1.10, 1.20, 1.35, 1.35, 1.25, 1.20, 1.30, 1.85, 1.00]),
        AutoEqHeadphoneProfile(id: "noise_buds_vs104", brand: "Noise", model: "Buds VS104", category: "TWS", preampDb: -4.8, bandGainsDb: [-0.6, -2.6, -4.4, -3.4, 0.8, 2.4, 3.8, 3.2, -1.6, 2.2], bandQs: [0.90, 1.10, 1.25, 1.35, 1.35, 1.25, 1.20, 1.30, 1.90, 1.00]),
        AutoEqHeadphoneProfile(id: "realme_buds_air_5_pro", brand: "Realme", model: "Buds Air 5 Pro", category: "TWS", preampDb: -3.8, bandGainsDb: [0.8, -1.4, -3.4, -2.6, 0.6, 2.0, 3.2, 2.6, -1.8, 1.6], bandQs: [0.95, 1.15, 1.30, 1.40, 1.40, 1.30, 1.25, 1.35, 2.00, 1.05]),

        // 47–50: Audiophile & Chi-Fi IEMs (4)
        AutoEqHeadphoneProfile(id: "moondrop_chu_2", brand: "Moondrop", model: "Chu II", category: "IEM", preampDb: -2.2, bandGainsDb: [1.4, 0.4, -1.2, -1.0, 0.4, 1.2, 1.8, 1.2, -1.4, 1.0], bandQs: [0.95, 1.20, 1.40, 1.50, 1.40, 1.35, 1.30, 1.40, 1.95, 1.10]),
        AutoEqHeadphoneProfile(id: "moondrop_blessing_3", brand: "Moondrop", model: "Blessing 3", category: "IEM", preampDb: -2.4, bandGainsDb: [2.2, 1.2, -0.4, -0.6, 0.2, 0.8, 1.2, 0.6, -1.2, 1.0], bandQs: [0.90, 1.15, 1.40, 1.45, 1.40, 1.35, 1.30, 1.40, 1.85, 1.05]),
        AutoEqHeadphoneProfile(id: "truthear_hexa", brand: "Truthear", model: "HEXA", category: "IEM", preampDb: -2.4, bandGainsDb: [2.2, 1.2, -0.4, -0.6, 0.2, 0.8, 1.4, 1.0, -0.8, 1.2], bandQs: [0.90, 1.15, 1.40, 1.45, 1.40, 1.35, 1.30, 1.40, 1.85, 1.05]),
        AutoEqHeadphoneProfile(id: "kz_zs10_pro", brand: "KZ", model: "ZS10 Pro", category: "IEM", preampDb: -4.2, bandGainsDb: [1.2, -1.0, -2.6, -1.8, 1.2, 2.4, 1.6, -1.4, -3.4, 1.2], bandQs: [0.95, 1.20, 1.35, 1.45, 1.35, 1.30, 1.35, 1.75, 2.20, 1.05])
    ]

    private static let byId: [String: AutoEqHeadphoneProfile] = {
        Dictionary(uniqueKeysWithValues: profiles.map { ($0.id, $0) })
    }()

    public static func profile(forId id: String?) -> AutoEqHeadphoneProfile? {
        guard let id = id, !id.isEmpty else { return nil }
        return byId[id]
    }

    public static func search(_ query: String, category: String = "All") -> [AutoEqHeadphoneProfile] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let tokens = trimmed.isEmpty ? [] : trimmed.split(separator: " ").map(String.init)
        return profiles.filter { profile in
            let matchesCategory = (category == "All") || (profile.category.caseInsensitiveCompare(category) == .orderedSame)
            guard matchesCategory else { return false }
            if tokens.isEmpty { return true }
            let haystack = "\(profile.brand) \(profile.model) \(profile.category)".lowercased()
            return tokens.allSatisfy { haystack.contains($0) }
        }
    }

    public static func suggestForDeviceName(_ rawName: String?) -> AutoEqHeadphoneProfile? {
        guard let rawName = rawName else { return nil }
        let clean = normalizeKey(rawName)
        guard clean.count >= 3 else { return nil }
        if let exact = profiles.first(where: { profile in
            let full = normalizeKey("\(profile.brand) \(profile.model)")
            let baseModel = normalizeKey(profile.model.components(separatedBy: "(").first ?? profile.model)
            return (!baseModel.isEmpty && clean.contains(baseModel)) || clean.contains(full)
        }) {
            return exact
        }
        let lower = rawName.lowercased()
        if lower.contains("airpods pro") {
            return lower.contains("3") ? profile(forId: "apple_airpods_pro_3") : profile(forId: "apple_airpods_pro_2")
        }
        if lower.contains("airpods max") { return profile(forId: "apple_airpods_max") }
        if lower.contains("airpods") { return profile(forId: "apple_airpods_4") }
        if lower.contains("1000xm5") || lower.contains("xm5") {
            return lower.contains("wf") ? profile(forId: "sony_wf1000xm5") : profile(forId: "sony_wh1000xm5")
        }
        if lower.contains("1000xm4") || lower.contains("xm4") {
            return lower.contains("wf") ? profile(forId: "sony_wf1000xm4") : profile(forId: "sony_wh1000xm4")
        }
        if lower.contains("buds2 pro") { return profile(forId: "samsung_buds2_pro") }
        if lower.contains("buds3 pro") { return profile(forId: "samsung_buds3_pro") }
        if lower.contains("momentum 4") { return profile(forId: "sennheiser_momentum_4") }
        if lower.contains("hd 560") || lower.contains("hd560") { return profile(forId: "sennheiser_hd560s") }
        if lower.contains("m50x") { return profile(forId: "ath_m50x") }
        if lower.contains("nothing") { return profile(forId: "nothing_ear_2024") }
        if lower.contains("oneplus") { return profile(forId: "oneplus_buds_pro_2") }
        if lower.contains("boat") || lower.contains("airdopes") || lower.contains("rockerz") {
            return profile(forId: "boat_nirvana_ion")
        }
        return nil
    }

    public static func toEqPreset(_ profile: AutoEqHeadphoneProfile) -> EqPreset {
        let bands = DspConstants.isoFrequencies.enumerated().map { idx, hz in
            EqBandConfig(
                index: idx,
                frequencyHz: hz,
                gainDb: idx < profile.bandGainsDb.count ? profile.bandGainsDb[idx] : 0.0,
                qFactor: idx < profile.bandQs.count ? profile.bandQs[idx] : DspConstants.defaultQFactor,
                enabled: true
            ).clamped()
        }
        return EqPreset(
            id: "autoeq_\(profile.id)",
            name: "\(profile.displayName) (AutoEQ)",
            subtitle: "Harman-target \(profile.category) calibration curve",
            category: "Custom",
            isBuiltIn: false,
            bands: bands,
            preampDb: profile.preampDb,
            autoPreamp: true,
            bassBoostPercent: 0,
            virtualizerPercent: 0,
            limiterEnabled: true,
            stageMode: .POST_EQ_ONLY
        )
    }

    private static func normalizeKey(_ raw: String) -> String {
        raw.lowercased().filter { $0.isLetter || $0.isNumber }
    }
}
