package com.webmini.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log

/**
 * Lightweight system VPN detector so the in-app embedded Mihomo core yields gracefully
 * whenever the user manually activates an external system VPN (e.g. Clash / v2rayNG / Nekobox).
 *
 * The legacy external Clash Meta auto-launch/stop bridge and `SYSTEM_ALERT_WINDOW` permission
 * were retired in v6.1.1 in favor of the built-in Mihomo core.
 */
internal object ClashAutoBridge {

    private const val TAG = SiteConfig.LOG_TAG

    fun isVpnActive(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = cm.activeNetwork
                if (active != null && cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                    return true
                }
            }
            @Suppress("DEPRECATION")
            return cm.allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "isVpnActive check failed", t)
            return false
        }
    }

    fun willAutoStart(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false

    fun maybeStartOnForeground(@Suppress("UNUSED_PARAMETER") activity: Activity): Boolean = false

    fun maybeStopOnExit(@Suppress("UNUSED_PARAMETER") activity: Activity) = Unit

    fun maybeStopOnTaskRemoved(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    fun isStopIntent(@Suppress("UNUSED_PARAMETER") intent: Intent?): Boolean = false
}
