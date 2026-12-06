# Preserve Kotlin data classes & SQLite/Room models
-keep class com.sovereign.lexiforge.data.** { *; }
-keep class com.sovereign.lexiforge.ai.** { *; }
-keep class com.sovereign.lexiforge.ai.LocalGgufLlmProvider { *; }

# SE-P4 (SE-m2): strip Log.d / Log.v calls from release builds — the live
# second layer over the BuildConfig.DEBUG guards (the 5 Log.d calls are
# guarded; the strip rule covers anything that is not). Log.i is
# deliberately KEPT: stripping INFO removes release diagnostics (H-SE-6).
# Log.w is also kept: the 3 unguarded Log.w calls (LexiconRepository.kt:423,
# 443, AndroidVoiceEngines.kt:366) stay visible in release. Native LOGI/LOGW
# in jni.cpp cannot be stripped by R8; this rule covers the Kotlin/Java side
# only. Verification of the release DEX (no Log.d / Log.v strings) is a
# Glenn-side / release-job step (GD-P1 / SE-P5 territory).
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
