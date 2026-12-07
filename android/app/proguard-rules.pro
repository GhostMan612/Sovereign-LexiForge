# Preserve Kotlin data classes & SQLite/Room models
-keep class com.sovereign.lexiforge.data.** { *; }
-keep class com.sovereign.lexiforge.ai.** { *; }

# P10: the four ViewModels are constructed via ViewModelProvider (reflection
# on the constructor), so they are named explicitly — the three ui.** ones
# were covered by NO blanket keep before this (only ai.** and data.** were
# kept). AiVoiceViewModel is inside ai.** but is named here so the
# reflection-adjacent classes are explicit in one place.
-keep class com.sovereign.lexiforge.ai.AiVoiceViewModel { *; }
-keep class com.sovereign.lexiforge.ui.dossier.DossierViewModel { *; }
-keep class com.sovereign.lexiforge.ui.etymology.EtymologyViewModel { *; }
-keep class com.sovereign.lexiforge.ui.mindmap.StudioViewModel { *; }

# P10: the old `-keep class ...ai.LocalGgufLlmProvider` line was removed —
# it was a pure subset of the ai.** blanket above. The blanket keeps
# (data.**, ai.**) are NOT trimmed further here: trimming them to named
# classes is only safe once a minified release build proves the keeps (P2's
# release job, which does not exist yet) — the trim is P2-gated, recorded
# in the P10 PR body.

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
