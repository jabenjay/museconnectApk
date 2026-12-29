-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.museconnect.shell.MainActivity { *; }
-keep class com.museconnect.shell.MainActivity$ImageBridge { *; }
-keep class com.museconnect.shell.ImageContentProvider { *; }
-keep class com.museconnect.shell.SiteConfig { *; }
-keep class com.museconnect.shell.SiteConfig$Bookmark { *; }
-keep class com.museconnect.shell.SiteStore { *; }
-keep class com.museconnect.shell.UpdateChecker { *; }
-keep class com.museconnect.shell.KeepAliveService { *; }
-keep class com.museconnect.shell.MainActivity$ShellBridge { *; }
-keep class com.museconnect.shell.ImageViewerDialog { *; }
