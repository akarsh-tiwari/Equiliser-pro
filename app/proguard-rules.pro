# R8 Full Mode Release Optimization & Keep Rules
-optimizationpasses 2
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# Strip verbose, debug, info, and warning log statements from release bytecode
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Gson serialization / deserialization (safe under R8 Full Mode)
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
-keep class * extends com.google.gson.TypeAdapter
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Keep all persistence & serialization models intact (constructors, fields, enums, generic signatures)
-keep class com.equiliser.dsp.model.** { *; }
-keep class com.equiliser.dsp.community.** { *; }
-keepclassmembers enum com.equiliser.dsp.model.** {
    @com.google.gson.annotations.SerializedName <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.equiliser.dsp.community.** {
    @com.google.gson.annotations.SerializedName <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep Gson-serialized power mode, spatial FX, calibration, and ecosystem models/enums intact
-keep class com.equiliser.dsp.audio.power.GamingFpsModeState { *; }
-keep class com.equiliser.dsp.audio.power.CarModeState { *; }
-keep class com.equiliser.dsp.audio.power.BikeModeState { *; }
-keep class com.equiliser.dsp.audio.power.AmbientMixerState { *; }
-keep class com.equiliser.dsp.audio.power.EarHealthSnapshot { *; }
-keep class com.equiliser.dsp.audio.power.GamingFpsGameProfile { *; }
-keep class com.equiliser.dsp.audio.power.CarRoadNoiseLevel { *; }
-keep class com.equiliser.dsp.audio.power.EarHealthRiskLevel { *; }
-keepclassmembers enum com.equiliser.dsp.audio.power.** {
    @com.google.gson.annotations.SerializedName <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep class com.equiliser.dsp.audio.dsp.spatial.StudioSpatialFxState { *; }
-keep class com.equiliser.dsp.audio.HearingProfile { *; }
-keep class com.equiliser.dsp.audio.EqProPresetFile { *; }
-keep class com.equiliser.dsp.audio.AiRulesProfile { *; }
-keep class com.equiliser.dsp.ecosystem.CloudSyncBackendType { *; }
-keep class com.equiliser.dsp.ecosystem.EncryptedSyncEnvelope { *; }
-keep class com.equiliser.dsp.ecosystem.LanStudioProtocol$MessageType { *; }
-keep class com.equiliser.dsp.ecosystem.LanStudioProtocol$LanMessage { *; }
-keep class com.equiliser.dsp.ecosystem.QrEqProCodec$CompactQrPresetPayload { *; }
-keepclassmembers enum com.equiliser.dsp.ecosystem.CloudSyncBackendType {
    @com.google.gson.annotations.SerializedName <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers enum com.equiliser.dsp.ecosystem.LanStudioProtocol$MessageType {
    @com.google.gson.annotations.SerializedName <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# TensorFlow Lite / Google AI Edge LiteRT & JNI native methods
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep @org.tensorflow.lite.annotations.UsedByReflection class *
-keepclassmembers class * {
    @org.tensorflow.lite.annotations.UsedByReflection *;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-dontwarn org.tensorflow.lite.**
-dontwarn com.google.ai.edge.litert.**

# Preserve Android manifest entry points, Quick Settings Tile, App Widgets, Services & ViewModel
-keep class com.equiliser.dsp.EquiliserApp { public <init>(); }
-keep class com.equiliser.dsp.MainActivity { public <init>(); }
-keep class com.equiliser.dsp.crash.CrashReportActivity { public <init>(); }
-keep class com.equiliser.dsp.crash.CrashReporter { *; }
-keep class com.equiliser.dsp.service.EquiliserDspService { public <init>(); }
-keep class com.equiliser.dsp.service.LiveMicForegroundService { public <init>(); }
-keep class com.equiliser.dsp.ui.livemic.LiveMicLockScreenActivity { public <init>(); }
-keep class com.equiliser.dsp.audio.mic.LiveMicNativeBridge { *; }
-keep interface com.equiliser.dsp.audio.mic.LiveMicNativeBridge$SpeakingListener { *; }
-keepclassmembers class * implements com.equiliser.dsp.audio.mic.LiveMicNativeBridge$SpeakingListener {
    public void onHumanSpeakingChanged(boolean);
}
-keep class com.equiliser.dsp.receiver.AudioSessionReceiver { public <init>(); }
-keep class com.equiliser.dsp.tile.EquiliserTileService { *; }
-keep class com.equiliser.dsp.widget.EquiliserWidgetProvider { *; }
-keep class com.equiliser.dsp.wear.WearableControlListenerService { *; }
-keep class androidx.appcompat.app.AppLocalesMetadataHolderService { public <init>(); }
-keep class androidx.core.content.FileProvider { public <init>(); }
-keep class com.equiliser.dsp.viewmodel.EquiliserViewModel { public <init>(android.app.Application); }

# Keep AndroidX DataStore protobuf and Kotlin Coroutines service-loaded dispatchers/handlers intact
-keep class androidx.datastore.** { *; }
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class * implements kotlinx.coroutines.CoroutineExceptionHandler { *; }
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
