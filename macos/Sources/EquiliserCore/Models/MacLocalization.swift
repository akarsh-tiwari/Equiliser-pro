import Foundation

public enum AppLanguage: String, Codable, CaseIterable, Identifiable, Sendable {
    case english = "en"
    case hindi = "hi"

    public var id: String { rawValue }

    public var displayLabel: String {
        switch self {
        case .english: return "English"
        case .hindi: return "हिंदी (Hindi)"
        }
    }

    public var shortBadge: String {
        switch self {
        case .english: return "EN"
        case .hindi: return "हिंदी"
        }
    }
}

public enum MacL10n {

    private static let enTable: [String: String] = [
        "app_title": "Equiliser Pro v1.1.3",
        "version_label": "v1.1.3",
        "about_subtitle": "Equiliser Pro for macOS • v1.1.3 • 64-Bit Apple Silicon vDSP",
        "status_dsp_on": "● DSP ACTIVE",
        "status_bypassed": "BYPASSED",
        "status_app_nap": "IDLE 0.0% CPU",
        "status_auto_suspend": "15m IDLE SUSPENDED",
        "status_live_stream": "LIVE STREAM",
        "status_call_clarity": "CALL CLARITY ON",
        "status_karaoke": "KARAOKE ON",
        "status_bt_auto": "BT AUTO-PRESET",
        "status_per_app": "PER-APP EQ",
        "status_boost_active": "VOLUME BOOST",

        "auto_route": "Auto-Route",
        "system_dsp_on": "System DSP ON",
        "start_system_dsp": "Start System DSP",
        "stop_system_dsp": "Stop System DSP",
        "quick_guide": "? Quick Guide",
        "dsp_on": "DSP ON",
        "dsp_off": "Bypassed",
        "tab_home": "Home",
        "tab_presets": "Presets",
        "tab_speakers": "Speakers",
        "tab_per_app": "Per-App",
        "tab_settings": "Settings",

        "sidebar_presets_title": "Audiophile Presets",
        "save_custom_preset": "Save Custom Preset",
        "edit_custom_preset": "Edit Custom Preset",
        "preset_name_placeholder": "Preset Name",
        "preset_subtitle_placeholder": "Notes / Subtitle",
        "search_presets_hint": "Search Bollywood, Rock, Pop, EDM, Gaming, Podcast…",
        "smart_auto_title": "Smart Auto Mode (4.0s Stability • 650ms Ramp)",
        "smart_auto_sub": "RMS loudness-matched EQ switching with >= 0.72 confidence",
        "btn_import_eqpro": "Import .eqpro / AutoEQ",
        "btn_export_eqpro": "Share .eqpro",
        "btn_backup_json": "Full JSON Backup",
        "btn_restore_json": "Restore JSON Backup",
        "btn_community_hub": "Community Presets Hub",
        "btn_save": "Save",
        "btn_update": "Update Curve & Name",
        "btn_cancel": "Cancel",
        "btn_delete": "Delete",
        "btn_close": "Close",
        "btn_got_it": "Got It",

        "header_quick_controls": "QUICK BASS BOOST, PREAMP GAIN & SLEEP TIMER",
        "bass_boost": "Bass Boost",
        "bass_boost_sub": "< 90 Hz sub-bass shelf + harmonic punch",
        "preamp_gain": "Preamp Gain",
        "auto_preamp_short": "Auto RMS",
        "sleep_timer": "Sleep Timer",
        "sleep_off": "Off",
        "sleep_fading": "15s Smooth Fade-Out…",
        "sleep_custom_min": "Custom min",
        "sleep_start": "Start",
        "sleep_extend_5m": "+5m",
        "sleep_cancel": "Cancel",

        "header_freq_response": "10-BAND PARAMETRIC EQ (32 Hz – 16 kHz • 650ms SMOOTH RAMP)",
        "header_10_band": "MASTER CONTROLS & 10-BAND VERTICAL FADERS",
        "btn_reset_flat": "Reset Flat",
        "limiter_safe": "VOLUME GUARD • -0.5 dBFS SAFE",
        "clip_risk": "CLIP RISK",
        "headroom_ok": "HEADROOM OK",

        "header_themes": "BACKGROUND THEMES & ADAPTIVE ACCENTS",
        "header_visualizer": "PROMOTION 8-MODE LIVE SPECTRUM & HI-RES ENGINE",
        "open_audio_file": "Open FLAC / ALAC / MP3",

        "header_dynamics_spatial": "DYNAMICS, KARAOKE VOCAL REMOVER & SAFE VOLUME BOOSTER",
        "karaoke_title": "Karaoke / Vocal Remover (300 Hz – 3.5 kHz Mid Cut)",
        "karaoke_sub": "Attenuates center-panned lead vocals while preserving stereo instruments & sub-bass",
        "karaoke_depth": "Vocal Attenuation Depth",
        "volume_booster_title": "Volume Booster (100% – 200%)",
        "volume_booster_sub": "Clean post-EQ gain boost protected by a -0.5 dBFS true-peak Volume Guard",
        "volume_warning_title": "High Volume Booster Safety Warning",
        "volume_warning_body": "Boosting output above 100% increases loudness beyond standard macOS reference levels. Prolonged listening at high volume may damage hearing or cause small laptop speakers to distort. Equiliser Pro keeps the -0.5 dBFS true-peak Volume Guard active, with a soft knee above -3 dBFS.",
        "volume_warning_accept": "I Understand — Enable Safe Boost",

        "header_menubar_lifecycle": "MENU BAR PERSISTENCE, 15m IDLE SUSPEND & EDGE GLOW",
        "keep_in_menubar": "Run in Menu Bar When Window Closes (Hide Dock Icon)",
        "launch_at_login": "Launch at Login (SMAppService)",
        "idle_suspend_title": "Smart Idle Auto-Suspend (15 min Silence Battery Saver)",
        "idle_suspend_sub": "Suspends CoreAudio DSP after 15 minutes of silence (0.0% CPU) and resumes instantly on audio",

        "header_autoeq": "50 AUTOEQ HEADPHONE PROFILES & BLUETOOTH AUTO-PRESET",
        "search_autoeq_hint": "Search Sony XM5, AirPods Pro 2/3, Buds2 Pro, Momentum 4, boAt, Nothing…",
        "bt_auto_toggle": "Bluetooth Auto-Preset (Auto-Apply on Connect & Revert on Disconnect)",
        "bt_bind_current": "Bind Current Preset & AutoEQ to Connected Bluetooth Device",
        "bt_linked_devices": "Linked Bluetooth Headphones",

        "header_per_app": "PER-APP EQ PROFILES, MIXER & AUTO CALL CLARITY",
        "call_clarity_title": "Auto Call Clarity (Zoom, FaceTime, Meet, Teams)",
        "call_clarity_sub": "Detects active call/mic sessions, boosts 1–4 kHz speech clarity & restores music preset after call",
        "per_app_quick_bind": "Quick App Preset Bindings (Spotify, Apple Music, Safari, Chrome, VLC, Zoom, FaceTime)",

        "header_community": "COMMUNITY PRESETS HUB & .EQPRO SHARE / BACKUP",
        "community_refresh": "Refresh Feed",
        "community_apply": "Apply",
        "community_save": "Save Custom",
        "community_submit": "Copy Submission JSON",
        "share_code_placeholder": "Paste eqpro:// link, EQPRO1: code, or AutoEQ GraphicEQ…",
        "btn_import_code": "Import Code",
        "btn_copy_eqpro_link": "Copy .eqpro Share Link",

        "header_about": "LANGUAGE (EN / हिंदी) & ABOUT EQUILISER PRO",
        "app_language": "App Language / ऐप की भाषा",
        "btn_whats_new": "What's New in v1.1.3",
        "btn_onboarding": "3-Step Setup Tour",
        "btn_rate_feedback": "Rate & Feedback ★",

        "ob_skip": "Skip",
        "ob_back": "Back",
        "ob_next": "Next",
        "ob_finish": "Start Using Equiliser Pro",
        "ob_step1_badge": "STEP 1 OF 3 • STUDIO 64-BIT vDSP ENGINE",
        "ob_step1_title": "Transform Mac Audio Across Every App",
        "ob_step1_desc": "Driverless macOS 14.2+ CoreAudio Process Tap with 10-band draggable spline EQ, 650ms click-free RMS-matched ramps, 4.0s Smart Auto stability, 825+ AutoEq headphone profiles, and True-Peak Volume Guard.",
        "ob_step2_badge": "STEP 2 OF 3 • INTERACTIVE LIVE SOUND TEST",
        "ob_step2_title": "Audition Presets & Animated Spline EQ Live",
        "ob_step2_desc": "Click any preset below to watch the 60/120Hz EQ curve morph and play a 2.5-second studio harmonic chord directly through the 64-bit vDSP engine.",
        "ob_play_sample": "Play 2.5s Studio Test Chord",
        "ob_stop_sample": "Stop Test Chord",
        "ob_step3_badge": "STEP 3 OF 3 • MENU BAR, PERMISSION & BLUETOOTH",
        "ob_step3_title": "Enable Driverless System DSP & Smart Automation",
        "ob_step3_desc": "Equiliser Pro uses macOS System Audio Recording Only (zero microphone access, zero virtual drivers) and runs persistently in the Menu Bar with 15-minute silence auto-suspend.",

        "wn_badge": "VERSION 1.1.3 • AI ADAPTIVE RELEASE",
        "wn_title": "What's New in Equiliser Pro — v1.1.3",
        "wn_subtitle": "On-device AI Adaptive EQ, real-PCM live visualizer, 3.0s Smart Auto classifier, true sleep lifecycle, and -0.5 dBFS True-Peak Volume Guard.",
        "wn_1_title": "On-Device AI Adaptive EQ & Personalization",
        "wn_1_desc": "New Accelerate vDSP feature extractor + 8-genre AI audio classifier learns your EQ taste per genre and smoothly blends adaptive curves with unity-gain headroom.",
        "wn_2_title": "Real-PCM Live Visualizer & Upgraded Smart Auto",
        "wn_2_desc": "Live spectrum analysis driven by real-time CoreAudio PCM frames, paired with a 3.0s stability-debounced Smart Auto Preset classifier across 8 acoustic classes.",
        "wn_3_title": "True Sleep Mode & 15m Idle Auto-Suspend",
        "wn_3_desc": "Hardened App Nap lifecycle drops CPU to 0.0% during silence, wakes instantaneously on playback, and pairs with the 15s cosine fade-out Sleep Timer.",
        "wn_4_title": "Unity-Gain Earphone Loudness & Auto Call Clarity",
        "wn_4_desc": "Recalibrated auto-preamp eliminates volume drops when DSP is enabled, with automatic 1–4 kHz speech clarity boost during Zoom, FaceTime, Meet & Teams calls.",
        "wn_5_title": "Full-DSP Speaker Presets & 825+ AutoEq Profiles",
        "wn_5_desc": "Unified Speaker, Home Theater, Party & Small Clarity modes with Bass Boost, Spatial Width, MBC & Rumble Filter, plus 825+ Harman AutoEq profiles & BT Auto-Preset.",
        "wn_6_title": "60/120Hz Spline EQ, Karaoke & Instant EN / हिंदी",
        "wn_6_desc": "Draggable 10-band spline EQ, Vocal Remover, Community Hub, .eqpro share/backup, and instant bilingual English / Hindi localization.",
        "wn_cta": "Explore Equiliser Pro — v1.1.3",

        "rate_title": "Enjoying Equiliser Pro v1.1.3?",
        "rate_body": "You've used Equiliser Pro across multiple listening sessions! Your rating or feedback helps us keep building driverless audiophile tools for macOS.",
        "rate_now": "Rate 5★ / Send Feedback",
        "rate_later": "Remind Me Later",
        "rate_never": "No Thanks",
        "theme_studio_obsidian": "Studio Obsidian",
        "power_modes_header": "DAILY POWER MODES (GAMING FPS • CAR / METRO • BIKE)",
        "bike_mode_title": "Bike / Wind-Cut Mode",
        "ambient_mixer_header": "AMBIENT FOCUS & SLEEP MIXER",
        "ear_health_header": "EAR HEALTH & WHO 85 dB(A) SAFETY GUARD",
        "ecosystem_sync_header": "QR PRESETS • LAN REMOTE • WATCH PARTY • AES-256 CLOUD SYNC"
    ]

    private static let hiTable: [String: String] = [
        "app_title": "इक्वलाइज़र प्रो v1.1.3",
        "version_label": "v1.1.3 (संस्करण 1.1.3)",
        "about_subtitle": "macOS के लिए Equiliser Pro • v1.1.3 • 64-बिट Apple Silicon vDSP",
        "status_dsp_on": "● DSP सक्रिय",
        "status_bypassed": "बंद (बायपास)",
        "status_app_nap": "आइडल 0.0% CPU",
        "status_auto_suspend": "15 मि. आइडल सस्पेंड",
        "status_live_stream": "लाइव स्ट्रीम",
        "status_call_clarity": "कॉल क्लैरिटी चालू",
        "status_karaoke": "कराओके चालू",
        "status_bt_auto": "ब्लूटूथ ऑटो-प्रीसेट",
        "status_per_app": "प्रति-ऐप EQ",
        "status_boost_active": "वॉल्यूम बूस्ट",

        "auto_route": "ऑटो-रूट",
        "system_dsp_on": "सिस्टम DSP चालू",
        "start_system_dsp": "सिस्टम DSP शुरू करें",
        "stop_system_dsp": "सिस्टम DSP रोकें",
        "quick_guide": "? त्वरित गाइड",
        "dsp_on": "DSP चालू",
        "dsp_off": "बायपास",
        "tab_home": "होम",
        "tab_presets": "प्रीसेट",
        "tab_speakers": "स्पीकर",
        "tab_per_app": "प्रति-ऐप",
        "tab_settings": "सेटिंग्स",

        "sidebar_presets_title": "ऑडियोफ़ाइल प्रीसेट",
        "save_custom_preset": "कस्टम प्रीसेट सेव करें",
        "edit_custom_preset": "कस्टम प्रीसेट संपादित करें",
        "preset_name_placeholder": "प्रीसेट का नाम",
        "preset_subtitle_placeholder": "विवरण / नोट्स",
        "search_presets_hint": "बॉलीवुड, रॉक, पॉप, EDM, गेमिंग, पॉडकास्ट खोजें…",
        "smart_auto_title": "स्मार्ट ऑटो मोड (4.0s स्थिरता • 650ms रैंप)",
        "smart_auto_sub": ">= 0.72 विश्वास स्तर और RMS लाउडनेस संतुलन के साथ स्मूद EQ",
        "btn_import_eqpro": ".eqpro / AutoEQ इम्पोर्ट",
        "btn_export_eqpro": ".eqpro शेयर करें",
        "btn_backup_json": "पूर्ण JSON बैकअप",
        "btn_restore_json": "JSON बैकअप रीस्टोर",
        "btn_community_hub": "कम्युनिटी प्रीसेट हब",
        "btn_save": "सेव करें",
        "btn_update": "कर्व और नाम अपडेट करें",
        "btn_cancel": "रद्द करें",
        "btn_delete": "हटाएं",
        "btn_close": "बंद करें",
        "btn_got_it": "समझ गया",

        "header_quick_controls": "त्वरित बेस बूस्ट, प्रीएम्प गेन और स्लीप टाइमर",
        "bass_boost": "बेस बूस्ट (Bass Boost)",
        "bass_boost_sub": "< 90 Hz गहरा सब-बेस शेल्फ़ और हार्मोनिक पंच",
        "preamp_gain": "प्रीएम्प गेन (Preamp)",
        "auto_preamp_short": "ऑटो RMS",
        "sleep_timer": "स्लीप टाइमर",
        "sleep_off": "बंद",
        "sleep_fading": "15 सेकंड स्मूद फ़ेड-आउट…",
        "sleep_custom_min": "कस्टम मिनट",
        "sleep_start": "शुरू करें",
        "sleep_extend_5m": "+5 मि.",
        "sleep_cancel": "रद्द करें",

        "header_freq_response": "10-बैंड पैरामेट्रिक EQ (32 Hz – 16 kHz • 650ms स्मूद रैंप)",
        "header_10_band": "मास्टर कंट्रोल और 10-बैंड वर्टिकल फ़ेडर्स",
        "btn_reset_flat": "फ़्लैट रीसेट",
        "limiter_safe": "वॉल्यूम गार्ड • -0.5 dBFS सुरक्षित",
        "clip_risk": "क्लिपिंग जोखिम",
        "headroom_ok": "हेडरूम ठीक",

        "header_themes": "बैकग्राउंड थीम्स और अडैप्टिव कलर्स",
        "header_visualizer": "प्रो-मोशन 8-मोड लाइव स्पेक्ट्रम और हाई-रेज़ इंजन",
        "open_audio_file": "FLAC / ALAC / MP3 खोलें",

        "header_dynamics_spatial": "डायनामिक्स, कराओके वोकल रिमूवर और सेफ़ वॉल्यूम बूस्टर",
        "karaoke_title": "कराओके / वोकल रिमूवर (300 Hz – 3.5 kHz वोकल कट)",
        "karaoke_sub": "स्टीरियो म्यूज़िक और बेस बचाते हुए सेंटर वोकल्स को कम करता है",
        "karaoke_depth": "वोकल कट गहराई",
        "volume_booster_title": "वॉल्यूम बूस्टर (100% – 200%)",
        "volume_booster_sub": "-0.5 dBFS ट्रू-पीक वॉल्यूम गार्ड सुरक्षा के साथ साफ़ आवाज़ बूस्ट",
        "volume_warning_title": "उच्च वॉल्यूम बूस्टर सुरक्षा चेतावनी",
        "volume_warning_body": "100% से अधिक वॉल्यूम बूस्ट करने पर आवाज़ सामान्य macOS स्तर से तेज़ हो जाती है। अधिक समय तक तेज़ आवाज़ में सुनना कानों या MacBook स्पीकर को नुकसान पहुँचा सकता है। सुरक्षा के लिए -3 dBFS से ऊपर सॉफ्ट-नी के साथ -0.5 dBFS ट्रू-पीक वॉल्यूम गार्ड चालू रहेगा।",
        "volume_warning_accept": "मैं समझता हूँ — सेफ़ बूस्ट चालू करें",

        "header_menubar_lifecycle": "मेनू बार बैकग्राउंड मोड, 15 मि. आइडल सस्पेंड और एज ग्लो",
        "keep_in_menubar": "विंडो बंद होने पर मेनू बार में चालू रखें (Dock आइकन छुपाएं)",
        "launch_at_login": "लॉगिन पर स्वतः शुरू करें (SMAppService)",
        "idle_suspend_title": "स्मार्ट आइडल ऑटो-सस्पेंड (15 मिनट सन्नाटे पर बैटरी सेवर)",
        "idle_suspend_sub": "15 मिनट कोई ऑडियो न चलने पर DSP स्वतः रुक जाता है और आवाज़ शुरू होते ही तुरंत चालू हो जाता है",

        "header_autoeq": "50 AUTOEQ हेडफ़ोन प्रोफ़ाइल और ब्लूटूथ ऑटो-प्रीसेट",
        "search_autoeq_hint": "Sony XM5, AirPods Pro 2/3, Buds2 Pro, Momentum 4, boAt, Nothing खोजें…",
        "bt_auto_toggle": "ब्लूटूथ ऑटो-प्रीसेट (कनेक्ट होने पर लागू करें और हटने पर पूर्ववत करें)",
        "bt_bind_current": "वर्तमान प्रीसेट और AutoEQ को जुड़े ब्लूटूथ हेडफ़ोन से जोड़ें",
        "bt_linked_devices": "जुड़े हुए ब्लूटूथ हेडफ़ोन",

        "header_per_app": "प्रति-ऐप EQ प्रोफ़ाइल, मिक्सर और ऑटो कॉल क्लैरिटी",
        "call_clarity_title": "ऑटो कॉल क्लैरिटी (Zoom, FaceTime, Meet, Teams)",
        "call_clarity_sub": "कॉल शुरू होते ही 1–4 kHz आवाज़ स्पष्टता बढ़ाता है और कॉल समाप्त होने पर म्यूज़िक प्रीसेट वापस लाता है",
        "per_app_quick_bind": "त्वरित ऐप प्रीसेट बाइंडिंग (Spotify, Apple Music, Safari, Chrome, VLC, Zoom, FaceTime)",

        "header_community": "कम्युनिटी प्रीसेट हब और .EQPRO शेयर / बैकअप",
        "community_refresh": "फ़ीड रीफ़्रेश करें",
        "community_apply": "लागू करें",
        "community_save": "कस्टम सेव",
        "community_submit": "सबमिशन JSON कॉपी करें",
        "share_code_placeholder": "eqpro:// लिंक, EQPRO1: कोड या AutoEQ टेक्स्ट पेस्ट करें…",
        "btn_import_code": "कोड इम्पोर्ट करें",
        "btn_copy_eqpro_link": ".eqpro शेयर लिंक कॉपी करें",

        "header_about": "भाषा (EN / हिंदी) और EQUILISER PRO जानकारी",
        "app_language": "ऐप की भाषा / App Language",
        "btn_whats_new": "v1.1.3 में नया क्या है",
        "btn_onboarding": "3-चरण सेटअप गाइड",
        "btn_rate_feedback": "रेटिंग और सुझाव ★",

        "ob_skip": "छोड़ें",
        "ob_back": "पीछे",
        "ob_next": "आगे",
        "ob_finish": "Equiliser Pro शुरू करें",
        "ob_step1_badge": "चरण 1 / 3 • स्टूडियो 64-बिट vDSP इंजन",
        "ob_step1_title": "हर Mac ऐप के साउंड को नया रूप दें",
        "ob_step1_desc": "बिना वर्चुअल ड्राइवर के macOS 14.2+ CoreAudio Process Tap, 10-बैंड ड्रैगेबल स्प्लाइन EQ, 650ms स्मूद रैंप, 4.0s Smart Auto स्थिरता, 825+ AutoEq प्रोफ़ाइल और ट्रू-पीक वॉल्यूम गार्ड।",
        "ob_step2_badge": "चरण 2 / 3 • इंटरैक्टिव लाइव साउंड टेस्ट",
        "ob_step2_title": "लाइव प्रीसेट और स्प्लाइन EQ कर्व अभी सुनें",
        "ob_step2_desc": "नीचे किसी भी प्रीसेट पर क्लिक करें, 60/120Hz एनीमेटेड EQ कर्व देखें और 2.5 सेकंड का स्टूडियो कॉर्ड सैंपल सुनें।",
        "ob_play_sample": "2.5s स्टूडियो टेस्ट साउंड चलाएं",
        "ob_stop_sample": "टेस्ट साउंड रोकें",
        "ob_step3_badge": "चरण 3 / 3 • मेनू बार, अनुमति और ब्लूटूथ",
        "ob_step3_title": "ड्राइवर-रहित सिस्टम DSP और स्मार्ट ऑटोमेशन चालू करें",
        "ob_step3_desc": "Equiliser Pro केवल macOS System Audio Recording का उपयोग करता है (माइक्रोफ़ोन का कभी नहीं) और मेनू बार में बैकग्राउंड सेवा के रूप में चलता है।",

        "wn_badge": "संस्करण 1.1.3 • AI एडैप्टिव रिलीज़",
        "wn_title": "Equiliser Pro — v1.1.3 में नया क्या है",
        "wn_subtitle": "ऑन-डिवाइस AI एडैप्टिव EQ, रियल-PCM लाइव विज़ुअलाइज़र, 3.0s स्मार्ट ऑटो क्लासिफायर, ट्रू स्लीप मोड और -0.5 dBFS वॉल्यूम गार्ड।",
        "wn_1_title": "ऑन-डिवाइस AI एडैप्टिव EQ और पर्सनलाइज़ेशन",
        "wn_1_desc": "नया Accelerate vDSP फीचर एक्सट्रैक्टर + 8-जेनर AI ऑडियो क्लासिफायर आपकी पसंद सीखता है और यूनिटी-गेन हेडरूम के साथ कर्व को स्मूदली ब्लेंड करता है।",
        "wn_2_title": "रियल-PCM लाइव विज़ुअलाइज़र और स्मार्ट ऑटो",
        "wn_2_desc": "रियल-टाइम CoreAudio PCM फ्रेम पर आधारित लाइव स्पेक्ट्रम और 8 ऑडियो कैटेगरी में 3.0s स्टेबिलिटी-डिबाउंस्ड स्मार्ट ऑटो प्रीसेट स्विचिंग।",
        "wn_3_title": "ट्रू स्लीप मोड और 15m आइडल ऑटो-सस्पेंड",
        "wn_3_desc": "साइलेंस के दौरान CPU 0.0% तक गिरता है, प्लेबैक पर तुरंत जागता है, और 15s कोसाइन फेड-आउट स्लीप टाइमर के साथ काम करता है।",
        "wn_4_title": "यूनिटी-गेन लाउडनेस और ऑटो कॉल क्लैरिटी",
        "wn_4_desc": "DSP चालू करने पर वॉल्यूम ड्रॉप खत्म, साथ ही Zoom, FaceTime, Meet व Teams कॉल पर 1–4 kHz वॉयस क्लैरिटी बूस्ट।",
        "wn_5_title": "फुल-DSP स्पीकर प्रीसेट्स और 825+ AutoEq प्रोफाइल्स",
        "wn_5_desc": "यूनिफाइड स्पीकर, होम थिएटर, पार्टी व स्मॉल क्लैरिटी मोड्स, साथ ही 825+ AutoEq प्रोफाइल्स और ब्लूटूथ ऑटो-प्रीसेट।",
        "wn_6_title": "60/120Hz स्प्लाइन EQ, कराओके और हिंदी / English",
        "wn_6_desc": "ड्रैगेबल 10-बैंड स्प्लाइन EQ, वोकल रिमूवर, कम्युनिटी हब, .eqpro शेयर/बैकअप और इंस्टेंट हिंदी / अंग्रेज़ी स्विचर।",
        "wn_cta": "Equiliser Pro — v1.1.3 देखें",

        "rate_title": "क्या आपको Equiliser Pro v1.1.3 पसंद आ रहा है?",
        "rate_body": "आप कई सेशन से Equiliser Pro पर अपना साउंड ट्यून कर रहे हैं! आपकी रेटिंग और फ़ीडबैक हमें macOS के लिए और बेहतरीन ऑडियो टूल बनाने में मदद करते हैं।",
        "rate_now": "5★ रेट करें / सुझाव भेजें",
        "rate_later": "बाद में याद दिलाएं",
        "rate_never": "नहीं, धन्यवाद",
        "theme_studio_obsidian": "स्टूडियो ऑब्सीडियन",
        "power_modes_header": "दैनिक पावर मोड्स (गेमिंग FPS • कार / मेट्रो • बाइक)",
        "bike_mode_title": "बाइक / विंड-कट मोड",
        "ambient_mixer_header": "एम्बिएंट फ़ोकस और स्लीप मिक्सर",
        "ear_health_header": "कान सुरक्षा और WHO 85 dB(A) गार्ड",
        "ecosystem_sync_header": "QR प्रीसेट • LAN रिमोट • वॉच पार्टी • AES-256 क्लाउड सिंक"
    ]

    public static func tr(_ key: String, language: AppLanguage) -> String {
        switch language {
        case .english:
            return enTable[key] ?? key
        case .hindi:
            return hiTable[key] ?? enTable[key] ?? key
        }
    }

    public static var allKeys: Set<String> {
        Set(enTable.keys)
    }

    public static func hasCompleteParity() -> Bool {
        Set(enTable.keys) == Set(hiTable.keys) &&
        enTable.values.allSatisfy { !$0.isEmpty } &&
        hiTable.values.allSatisfy { !$0.isEmpty }
    }
}
