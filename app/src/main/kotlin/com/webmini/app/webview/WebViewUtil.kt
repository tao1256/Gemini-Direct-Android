package com.webmini.app.webview

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.WebViewFeature
import com.webmini.app.R
import com.webmini.app.appPrefs

/**
 * WebView provider registry and selection logic.
 *
 * On API 26+ Android lets an app ask which WebView package the system would
 * load right now ([WebView.getCurrentWebViewPackage]). This object captures
 * that as [defaultProvider], then scans [ALLOWED_PROVIDERS] to discover what
 * else is installed ([availableProviders]).
 *
 * The user's choice is stored in SharedPreferences under [PREF_WEBVIEW_IMPL].
 * When a non-default provider is selected, [Hooker.hookServiceManagerService]
 * swaps the cached "webviewupdate" binder so that
 * `IWebViewUpdateService.waitForAndGetProvider()` returns the chosen package.
 *
 * The hook is process-scoped and does not affect any other app on the device.
 */
object WebViewUtil {

    private const val TAG = "WebViewUtil"

    /** SharedPreferences key for the user's chosen WebView package name. */
    const val PREF_WEBVIEW_IMPL = "webview_implementation"

    /**
     * SharedPreferences key holding the SDK level of the last failed WebView switch.
     * Non-zero means the last attempt to switch to a custom provider failed and the
     * app fell back to the system default. Shown once in WebViewManagerDialog and
     * cleared when the dialog is dismissed (or when a later switch succeeds).
     */
    const val PREF_WEBVIEW_FALLBACK_SDK = "webview_fallback_sdk"

    /** Meta-data key Android itself uses to recognise a WebView provider. */
    private const val WEBVIEW_LIBRARY_META = "com.android.webview.WebViewLibrary"

    /**
     * Packages recognised as WebView providers. MUST be kept in sync with the
     * `<queries>` block in AndroidManifest.xml, otherwise `getPackageInfo()`
     * throws NameNotFoundException on Android 11+.
     */
    val ALLOWED_PROVIDERS = listOf(
        "com.google.android.webview",
        "com.google.android.webview.beta",
        "com.google.android.webview.dev",
        "com.google.android.webview.canary",
        "com.android.webview",
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "com.amazon.webview.chromium",
        "com.huawei.webview",
        "us.spotco.mulch_wv",
        "com.thorium.webview",
    )

    /**
     * Flags for `getPackageInfo` (value 1216, same as BetterXC):
     *  - GET_META_DATA: needed to read the `com.android.webview.WebViewLibrary`
     *    meta-data that marks a package as a WebView provider.
     *  - GET_SHARED_LIBRARY_FILES: CRITICAL. `WebViewFactory.getProviderByPath()`
     *    builds the WebView ClassLoader from `applicationInfo.sourceDir` plus
     *    `applicationInfo.sharedLibraryFiles`. Without the flag that field is
     *    null and loading fails with a ClassNotFoundException.
     *  - GET_SIGNATURES: kept for parity with BetterXC; some framework paths
     *    may verify the WebView signature before loading.
     */
    @Suppress("DEPRECATION")
    private val PROVIDER_QUERY_FLAGS = PackageManager.GET_META_DATA or
        PackageManager.GET_SHARED_LIBRARY_FILES or
        PackageManager.GET_SIGNATURES

    /** LinkedHashMap so the order shown in the picker is stable. */
    private val providers = LinkedHashMap<String, PackageInfo>()
    private var initialized = false

    /** What Android would use by default. */
    @JvmStatic
    var defaultProvider: PackageInfo? = null
        private set

    /** The user's choice, or null when the default is used. */
    @JvmStatic
    var customProvider: PackageInfo? = null
        private set

    /** What is actually in use right now. */
    @JvmStatic
    val currentProvider: PackageInfo?
        get() = customProvider ?: defaultProvider

    @JvmStatic
    val availableProviders: Map<String, PackageInfo>
        get() = providers

    /**
     * Captures the default provider, scans for installed alternatives, reads
     * the user's selection and, if a non-default provider was chosen, installs
     * the ServiceManager hook.
     *
     * Must run in Application.onCreate() before any WebView is constructed.
     * No-op below API 26, where `getCurrentWebViewPackage` does not exist.
     */
    @JvmStatic
    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        initialized = true

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Log.i(TAG, "API < 26; WebView switcher disabled.")
            return
        }

        val default = WebView.getCurrentWebViewPackage()
        if (default == null) {
            Log.w(TAG, "WebView.getCurrentWebViewPackage() returned null")
            return
        }
        defaultProvider = default
        providers.clear()
        providers[default.packageName] = default

        var selected = context.appPrefs.getString(PREF_WEBVIEW_IMPL, default.packageName)
        if (selected == "default") selected = default.packageName

        // Cold-start optimization: only query the single selected custom provider (0 IPCs when default;
        // full 13-provider scan is deferred until the user actually opens WebViewManagerDialog).
        val custom = selected
            ?.takeIf { it != default.packageName && it in ALLOWED_PROVIDERS }
            ?.let { pkg -> queryProvider(context, pkg)?.also { providers[pkg] = it } }
        if (custom != null) {
            customProvider = custom
            val hooked = Hooker.hookServiceManagerService()
            if (!hooked) {
                Log.w(
                    TAG,
                    "WebView switch to ${custom.packageName} unsupported on SDK ${Build.VERSION.SDK_INT}; " +
                        "falling back to ${default.packageName}",
                )
                customProvider = null
                context.appPrefs.edit()
                    .putString(PREF_WEBVIEW_IMPL, default.packageName)
                    .putInt(PREF_WEBVIEW_FALLBACK_SDK, Build.VERSION.SDK_INT)
                    .apply()
                // One-time lightweight toast on the cold start where the fallback happens.
                // The selection is reset to default, so later cold starts never re-enter this branch.
                runCatching {
                    Toast.makeText(context, R.string.webview_switch_fallback_toast, Toast.LENGTH_SHORT).show()
                }
            } else {
                context.appPrefs.edit().remove(PREF_WEBVIEW_FALLBACK_SDK).apply()
            }
        }
        Log.i(TAG, "Selected WebView: ${currentProvider?.packageName ?: "?"}")
    }

    @Suppress("DEPRECATION")
    private fun queryProvider(context: Context, pkg: String): PackageInfo? {
        val info = try {
            context.packageManager.getPackageInfo(pkg, PROVIDER_QUERY_FLAGS)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        val app = info.applicationInfo ?: return null
        if (!app.enabled) return null
        if (app.metaData?.getString(WEBVIEW_LIBRARY_META) == null) return null
        return info
    }

    /** Rescans installed providers. Call when the user may have installed or removed one. */
    @JvmStatic
    fun reloadProviderList(context: Context) {
        providers.clear()
        defaultProvider?.let { providers[it.packageName] = it }
        for (pkg in ALLOWED_PROVIDERS) {
            queryProvider(context, pkg)?.let { providers[pkg] = it }
        }
    }

    /** True if the current WebView supports DOCUMENT_START_SCRIPT (a proxy for "new enough"). */
    @JvmStatic
    fun isSupported(): Boolean =
        try {
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        } catch (t: Throwable) {
            false
        }

    /** The provider's app label, or its package name if the label cannot be read. */
    @JvmStatic
    fun label(context: Context, info: PackageInfo): CharSequence =
        runCatching { info.applicationInfo?.let { context.packageManager.getApplicationLabel(it) } }
            .getOrNull() ?: info.packageName
}
