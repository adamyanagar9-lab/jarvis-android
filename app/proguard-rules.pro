# Keep Vosk / JNA native bindings
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }

# Keep WebView JavascriptInterface methods
-keepclassmembers class com.jarvis.assistant.ui.JarvisWebBridge {
    @android.webkit.JavascriptInterface <methods>;
}
