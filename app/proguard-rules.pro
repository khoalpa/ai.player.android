# ONNX Runtime's JNI code resolves Java classes and members by name.
-keep class ai.onnxruntime.** { *; }

# JNA registers Vosk methods by name and reflectively constructs their handle types.
-keep class org.vosk.LibVosk { *; }
-keep class org.vosk.** extends com.sun.jna.PointerType { *; }
-keep class com.sun.jna.** { *; }
# JNA ships desktop window helpers. Vosk only uses its Android native bindings.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window

# Native code looks these callbacks up on the concrete instance.
-keepclassmembers class * implements com.aiplayer.android.ContextTranslationClient$ResponseProgress {
    void update(byte[], int);
}
-keepclassmembers class * implements org.drinkless.tdlib.JsonClient$LogMessageHandler {
    void onLogMessage(int, java.lang.String);
}
# TDLib registers every JsonClient native method at library load, including unused methods.
-keep class org.drinkless.tdlib.JsonClient {
    native <methods>;
}
-keep interface org.drinkless.tdlib.JsonClient$LogMessageHandler {
    void onLogMessage(int, java.lang.String);
}
