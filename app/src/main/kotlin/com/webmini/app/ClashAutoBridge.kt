package com.webmini.app

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/**
 * Optional zero-dependency bridge to Clash Meta for Android (`com.github.metacubex.clash.meta`).
 *
 * Uses Clash Meta's official translucent `ExternalControlActivity`:
 * - On foreground entry (`onStart`): if no VPN is active and Clash Meta is installed, silently
 *   starts Clash (with a 10s cooldown), persists `PREF_AUTO_CLASH_OWNED = true`, and arms
 *   [ClashTaskGuardService] so swiping Gemini away in Recent Apps also triggers cleanup.
 * - On Home / app switch: keeps Clash alive (never breaks background Gemini streaming).
 * - On double-back exit (`onBackPressed`): stops Clash while foregrounded (100% BAL-safe),
 *   clears ownership, and disarms [ClashTaskGuardService].
 * - On Recents swipe-kill (`ClashTaskGuardService.onTaskRemoved` / `MainActivity.onDestroy`):
 *   dispatches `STOP_CLASH` (succeeds on Android 13/14+ when `SYSTEM_ALERT_WINDOW` is granted;
 *   if not granted, keeps ownership flag intact so a later double-back exit still stops Clash).
 */
internal object ClashAutoBridge {

    private const val TAG = SiteConfig.LOG_TAG
    private const val CLASH_PKG = "com.github.metacubex.clash.meta"
    private const val CLASH_CONTROL_ACTIVITY = "com.github.kr328.clash.ExternalControlActivity"
    private const val ACTION_START_CLASH = "com.github.metacubex.clash.meta.action.START_CLASH"
    private const val ACTION_STOP_CLASH = "com.github.metacubex.clash.meta.action.STOP_CLASH"
    private const val START_COOLDOWN_MS = 10_000L

    @Volatile
    private var lastStartAttemptMs = 0L

    fun canDrawOverlays(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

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

    private fun buildControlIntent(action: String): Intent = Intent(action).apply {
        setClassName(CLASH_PKG, CLASH_CONTROL_ACTIVITY)
        addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }

    private fun canResolve(context: Context, intent: Intent): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.resolveActivity(
                intent,
                PackageManager.ResolveInfoFlags.of(0L),
            ) != null
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.resolveActivity(intent, 0) != null
        }
    } catch (_: Throwable) {
        false
    }

    /** True when auto-Clash is enabled, installed, outside cooldown, and VPN is currently off. */
    fun willAutoStart(context: Context): Boolean {
        if (!context.isAutoClashEnabled() || isVpnActive(context)) return false
        if (SystemClock.elapsedRealtime() - lastStartAttemptMs < START_COOLDOWN_MS) return false
        return canResolve(context, buildControlIntent(ACTION_START_CLASH))
    }

    /**
     * Silently starts Clash Meta if enabled, installed, and no VPN is currently active.
     * @return true if a START_CLASH intent was just dispatched.
     */
    fun maybeStartOnForeground(activity: Activity): Boolean {
        if (!activity.isAutoClashEnabled()) {
            ClashTaskGuardService.disarm(activity)
            return false
        }

        if (isVpnActive(activity)) {
            // Re-arm recents task guard if we still own the active Clash session.
            if (activity.isAutoClashSessionOwned()) {
                ClashTaskGuardService.arm(activity)
            }
            return false
        }

        // VPN is currently off: any previous ownership flag is stale.
        if (activity.isAutoClashSessionOwned()) {
            activity.setAutoClashSessionOwned(false)
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastStartAttemptMs < START_COOLDOWN_MS) return false

        val intent = buildControlIntent(ACTION_START_CLASH)
        if (!canResolve(activity, intent)) return false

        lastStartAttemptMs = now
        return try {
            activity.startActivity(intent)
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
            activity.setAutoClashSessionOwned(true)
            ClashTaskGuardService.arm(activity)
            Log.i(TAG, "ClashAutoBridge: dispatched START_CLASH")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "ClashAutoBridge: START_CLASH failed", t)
            false
        }
    }

    /**
     * Stops Clash Meta on explicit foreground exit (double-back) ONLY if Gemini started it.
     */
    fun maybeStopOnExit(activity: Activity) {
        ClashTaskGuardService.disarm(activity)
        lastStartAttemptMs = 0L
        if (!activity.isAutoClashSessionOwned()) return
        if (!activity.isAutoClashEnabled() || !isVpnActive(activity)) {
            activity.setAutoClashSessionOwned(false)
            return
        }

        val intent = buildControlIntent(ACTION_STOP_CLASH).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        if (!canResolve(activity, intent)) {
            activity.setAutoClashSessionOwned(false)
            return
        }

        try {
            activity.startActivity(intent)
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
            activity.setAutoClashSessionOwned(false)
            Log.i(TAG, "ClashAutoBridge: dispatched STOP_CLASH (foreground exit)")
        } catch (t: Throwable) {
            Log.w(TAG, "ClashAutoBridge: STOP_CLASH failed", t)
        }
    }

    /**
     * Stops Clash Meta when Gemini is swiped away / killed from Recent Apps.
     * Succeeds on Android 13/14+ when `SYSTEM_ALERT_WINDOW` is granted; if not granted,
     * preserves `PREF_AUTO_CLASH_OWNED` so a subsequent foreground double-back still stops Clash.
     */
    fun maybeStopOnTaskRemoved(context: Context) {
        lastStartAttemptMs = 0L
        if (!context.isAutoClashSessionOwned()) return
        if (!context.isAutoClashEnabled() || !isVpnActive(context)) {
            context.setAutoClashSessionOwned(false)
            return
        }

        val intent = buildControlIntent(ACTION_STOP_CLASH).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        if (!canResolve(context, intent)) {
            context.setAutoClashSessionOwned(false)
            return
        }

        val balExempt = canDrawOverlays(context)
        try {
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            PendingIntent.getActivity(context, 4209, intent, piFlags).send()
            if (balExempt) {
                context.setAutoClashSessionOwned(false)
            }
            Log.i(TAG, "ClashAutoBridge: dispatched STOP_CLASH via PendingIntent (task removed, balExempt=$balExempt)")
        } catch (t: Throwable) {
            try {
                context.startActivity(intent)
                if (balExempt) context.setAutoClashSessionOwned(false)
            } catch (t2: Throwable) {
                Log.w(TAG, "ClashAutoBridge: task-removed STOP_CLASH failed", t2)
            }
        }
    }

    fun isStopIntent(intent: Intent?): Boolean = intent?.action == ACTION_STOP_CLASH
}
