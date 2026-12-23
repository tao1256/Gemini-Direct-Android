package com.webmini.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/** Opens [url] in the user's default browser, or shows a toast if nothing can handle it. */
internal fun Context.openInBrowser(url: String) {
    try {
        val parsed = Uri.parse(url)
        val scheme = parsed.scheme?.lowercase(java.util.Locale.ROOT)
        if (scheme !in setOf("http", "https", "mailto", "tel", "sms", "geo", "market")) {
            Log.w(TAG, "openInBrowser blocked unsupported scheme: $scheme")
            return
        }
        startActivity(Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Applies the page zoom chosen in Settings to this WebView's text zoom.
 * Safe to call repeatedly (for example from onResume) so changes take effect
 * without restarting the app.
 */
internal fun WebView.applyPageZoomFromPrefs() {
    try {
        settings.textZoom = context.getPageZoomPercent()
    } catch (t: Throwable) {
        Log.e(TAG, "applyPageZoom failed", t)
    }
}

/**
 * Applies AndroidX WebKit enhancements to the main WebView:
 *  - algorithmic darkening on API 29+ when the installed WebView supports it;
 *  - media playback without a user gesture, preparing for voice input / TTS.
 *
 * Every WebKit call is guarded: OEM WebViews and builds without GMS must never crash here.
 */
internal fun WebView.applyWebKitEnhancements() {
    val webSettings: WebSettings = settings
    applyPageZoomFromPrefs()

    try {
        webSettings.mediaPlaybackRequiresUserGesture = false
    } catch (t: Throwable) {
        Log.w(TAG, "mediaPlaybackRequiresUserGesture failed", t)
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(webSettings, true)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "algorithmic darkening unavailable", t)
        }
    }

    // Enable Chromium Back-Forward Cache (BFCache) when supported for instant 0ms back/forward navigation.
    try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            WebSettingsCompat.setBackForwardCacheEnabled(webSettings, true)
        }
    } catch (t: Throwable) {
        Log.w(TAG, "BFCache unavailable", t)
    }
}

private const val TAG = SiteConfig.LOG_TAG
