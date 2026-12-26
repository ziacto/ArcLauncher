# Vosk talks to its native library through JNA, which looks classes and methods up by name.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# sherpa-onnx (Kokoro voice): its native code reads the config classes' fields and calls back by name over JNI.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# sherpa-onnx calls the per-chunk Kotlin callback back from C++ by its JVM name and exact signature,
# invoke([F)Ljava/lang/Integer;. R8 otherwise renames or merges it away and the engine aborts the app.
-keep class dev.arc.launcher.data.voice.KokoroChunkSink { *; }
-keepclassmembers class * implements kotlin.jvm.functions.Function1 {
    public java.lang.Integer invoke(float[]);
}

# Release builds drop verbose/debug/info logging (latency traces, flow tracing) so nothing the user says or sees
# reaches logcat from a shipped build. Warnings and errors stay. R8 removes only the call; its arguments are still
# evaluated when they have side effects. No code uses the int these methods return.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Usage metering (UsageFeature.infer) tells which feature made an AI call from the caller's class and method names.
-keepnames class dev.arc.launcher.data.agent.AgentController { *** start(...); *** explain(...); }
-keepnames class dev.arc.launcher.data.agent.AgentController$*
-keepnames class dev.arc.launcher.data.vision.CameraExplainer*
-keepnames class dev.arc.launcher.data.learn.LearnSummarizer*
-keepnames class dev.arc.launcher.data.ai.Muse*
-keepnames class dev.arc.launcher.ui.muse.AiSettingsScreenKt*
