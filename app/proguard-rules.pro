-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.museconnect.shell.MainActivity { *; }
-keep class com.museconnect.shell.MainActivity$ImageBridge { *; }
-keep class com.museconnect.shell.ImageContentProvider { *; }
