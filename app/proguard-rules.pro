# R8 Release Shrinking Rules (preserve stack traces & prevent aggressive R8 full-mode/dictionary breakage)
-optimizationpasses 1
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep,allowobfuscation class * extends com.google.gson.reflect.TypeToken
-keep class com.google.gson.reflect.TypeToken { *; }

# Strip verbose, debug, info, and warning log statements from release bytecode
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Allow class and method obfuscation on Gson models while preserving @SerializedName bindings
-keep,allowobfuscation class com.equiliser.dsp.model.**
-keepclassmembers,allowobfuscation class com.equiliser.dsp.model.** {
    @com.google.gson.annotations.SerializedName <fields>;
    <init>(...);
}

-keep,allowobfuscation class com.equiliser.dsp.community.**
-keepclassmembers,allowobfuscation class com.equiliser.dsp.community.** {
    @com.google.gson.annotations.SerializedName <fields>;
    <init>(...);
}

-keepclassmembers,allowobfuscation enum com.equiliser.dsp.model.** {
    @com.google.gson.annotations.SerializedName <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve Android manifest entry points
-keep class com.equiliser.dsp.EquiliserApp { public <init>(); }
-keep class com.equiliser.dsp.MainActivity { public <init>(); }
-keep class com.equiliser.dsp.crash.CrashReportActivity { public <init>(); }
-keep class com.equiliser.dsp.crash.CrashReporter { *; }
-keep class com.equiliser.dsp.service.EquiliserDspService { public <init>(); }
-keep class com.equiliser.dsp.receiver.AudioSessionReceiver { public <init>(); }
-keep class com.equiliser.dsp.tile.EquiliserTileService { public <init>(); }
-keep class com.equiliser.dsp.widget.EquiliserWidgetProvider { public <init>(); }
-keep class com.equiliser.dsp.wear.WearableControlListenerService { public <init>(); }
-keep class androidx.appcompat.app.AppLocalesMetadataHolderService { public <init>(); }
-keep class androidx.core.content.FileProvider { public <init>(); }
-keep class com.equiliser.dsp.viewmodel.EquiliserViewModel { public <init>(android.app.Application); }

# Keep DataStore protobuf and Coroutines service-loaded dispatchers/handlers intact
-keep class androidx.datastore.preferences.protobuf.** { *; }
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class * implements kotlinx.coroutines.CoroutineExceptionHandler { *; }
