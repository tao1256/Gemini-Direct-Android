package com.webmini.app.webview

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.os.IBinder
import android.util.Log
import com.webmini.app.BuildConfig
import java.lang.reflect.Proxy

/**
 * The three runtime hooks that make the in-app WebView switcher work.
 *
 *  1. [hookServiceManagerService] is THE SWITCH. It replaces the cached IBinder for
 *     "webviewupdate" in `android.os.ServiceManager.sCache` with a Proxy. When
 *     WebViewFactory asks for `android.webkit.IWebViewUpdateService`, the proxy
 *     returns another Proxy that swaps the `packageInfo` returned by
 *     `waitForAndGetProvider()` with the user's chosen PackageInfo.
 *  2. [hookPackageManager] is always installed. It replaces
 *     `ActivityThread.sPackageManager` with a Proxy (see [IPackageManagerProxy]).
 *  3. [hookInstallContentProviders] is optional. It installs a synthetic provider
 *     with authority `<webview-package>.DeveloperModeContentProvider`, which
 *     Chromium WebView queries for developer-mode flag overrides.
 *
 * All hooks are process-scoped and do not affect any other app.
 *
 * All three hooks never throw: they return `true` on success and `false` when the
 * hook is unsupported on the current OS build, a required framework object is
 * missing, or reflection fails. Callers can therefore degrade safely instead of
 * crashing the process.
 */
object Hooker {

    private const val TAG = "Hooker"
    private const val WEBVIEW_UPDATE_SERVICE_NAME = "webviewupdate"
    private const val ACTIVITY_THREAD = "android.app.ActivityThread"

    // 1. The WebView switch

    @JvmStatic
    fun hookServiceManagerService(): Boolean {
        try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val originalBinder = serviceManager.getMethod("getService", String::class.java)
                .invoke(null, WEBVIEW_UPDATE_SERVICE_NAME) as IBinder?
            if (originalBinder == null) {
                Log.w(TAG, "getService($WEBVIEW_UPDATE_SERVICE_NAME) returned null; not hooking (SDK=${android.os.Build.VERSION.SDK_INT})")
                return false
            }
            val binderProxy = Proxy.newProxyInstance(
                serviceManager.classLoader,
                arrayOf(IBinder::class.java),
                IServiceManagerProxy(originalBinder)
            )
            val cacheField = serviceManager.getDeclaredField("sCache")
                .apply { isAccessible = true }
            val rawCache = cacheField.get(null)
            if (rawCache !is MutableMap<*, *>) {
                Log.w(TAG, "ServiceManager.sCache is not a MutableMap; not hooking (SDK=${android.os.Build.VERSION.SDK_INT})")
                return false
            }
            @Suppress("UNCHECKED_CAST")
            val cache = rawCache as MutableMap<String, Any>
            cache[WEBVIEW_UPDATE_SERVICE_NAME] = binderProxy
            Log.i(TAG, "ServiceManager hooked for $WEBVIEW_UPDATE_SERVICE_NAME")
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "hookServiceManagerService failed (SDK=${android.os.Build.VERSION.SDK_INT})", t)
            return false
        }
    }

    // 2. PackageManager proxy

    @JvmStatic
    fun hookPackageManager(context: Context): Boolean {
        try {
            val activityThreadClass = Class.forName(ACTIVITY_THREAD)
            val activityThread = activityThreadClass.getDeclaredMethod("currentActivityThread").invoke(null)

            val sPackageManager = activityThreadClass.getDeclaredField("sPackageManager")
                .apply { isAccessible = true }
            val originalPM = sPackageManager.get(activityThread)
            if (originalPM == null) {
                Log.w(TAG, "sPackageManager is null; not hooking (SDK=${android.os.Build.VERSION.SDK_INT})")
                return false
            }

            val iPackageManager = Class.forName("android.content.pm.IPackageManager")
            val pmProxy = Proxy.newProxyInstance(
                iPackageManager.classLoader,
                arrayOf(iPackageManager),
                IPackageManagerProxy(context, originalPM)
            )
            sPackageManager.set(activityThread, pmProxy)

            // Also overwrite mPM on the ApplicationPackageManager held by `context`.
            val pm = context.packageManager
            try {
                pm.javaClass.getDeclaredField("mPM").apply { isAccessible = true }.set(pm, pmProxy)
            } catch (e: NoSuchFieldException) {
                // Some Android versions rename this field. Best effort, not fatal.
                Log.w(TAG, "mPM field not found on ${pm.javaClass.name}", e)
            }
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "hookPackageManager failed (SDK=${android.os.Build.VERSION.SDK_INT})", t)
            return false
        }
    }

    // 3. Synthetic DeveloperModeContentProvider

    @JvmStatic
    fun hookInstallContentProviders(context: Context): Boolean {
        try {
            val activityThreadClass = Class.forName(ACTIVITY_THREAD)
            val activityThread = activityThreadClass.getDeclaredField("sCurrentActivityThread")
                .apply { isAccessible = true }
                .get(null)
            if (activityThread == null) {
                Log.w(TAG, "sCurrentActivityThread is null; not hooking provider (SDK=${android.os.Build.VERSION.SDK_INT})")
                return false
            }

            val provider = WebViewUtil.currentProvider
            if (provider == null) {
                Log.w(TAG, "No current provider; not hooking provider (SDK=${android.os.Build.VERSION.SDK_INT})")
                return false
            }
            val authority = "${provider.packageName}.DeveloperModeContentProvider"

            activityThreadClass
                .getDeclaredMethod("installContentProviders", Context::class.java, List::class.java)
                .apply { isAccessible = true }
                .invoke(activityThread, context, listOf(createProviderInfo(context, authority)))
            Log.i(TAG, "Installed DeveloperModeContentProvider for $authority")
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "hookInstallContentProviders failed (SDK=${android.os.Build.VERSION.SDK_INT})", t)
            return false
        }
    }

    private fun createProviderInfo(context: Context, authority: String) = ProviderInfo().apply {
        name = DeveloperModeContentProvider::class.java.name
        packageName = BuildConfig.APPLICATION_ID
        this.authority = authority
        applicationInfo = try {
            context.packageManager.getApplicationInfo(context.packageName, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            // Should never happen: we are asking about our own package.
            Log.wtf(TAG, "Our own package not found?", e)
            context.applicationInfo
        }
    }
}
