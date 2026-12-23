# ─── Targeted R8 Optimization Rules (v4.6) ─────────────────────────────
# Allow R8 to inline, devirtualize, and optimize com.webmini.app.* bytecode
# while keeping reflection targets (webview switcher hooks/proxies), Manifest
# components (kept automatically by AAPT2), and @JavascriptInterface methods.
-allowaccessmodification

# Strip verbose/debug log calls in release builds (saves CPU + string allocs)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# ─── @JavascriptInterface methods ─────────────────────────────────────
# WebView calls these by name from JavaScript. They must not be renamed.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ─── WebView Switcher Reflection Package ──────────────────────────────
-keep class com.webmini.app.webview.** { *; }

# ─── Material Components ──────────────────────────────────────────────
# Material3 themes reference many attributes by reflection. Keep the
# styleable arrays so theme inflation doesn't crash.
-keep class com.google.android.material.R$styleable { *; }
-keep class com.google.android.material.R$attr { *; }
