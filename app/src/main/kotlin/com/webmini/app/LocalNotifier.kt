package com.webmini.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat

/**
 * Pure local Android notifications (zero GMS/FCM, zero background wake-locks):
 * 1. Transient background completion / MCP-approval alerts ([NOTIF_ID]).
 * 2. Optional silent persistent Quick-Ask pill bar ([NOTIF_ID_QUICK_BAR]) in the notification shade:
 *    - Compact custom pill bar ("✦ 问问 Gemini… | 💻") stays visible EVEN when collapsed.
 *    - Expanded state also retains native inline [RemoteInput] actions ("直接提问" & "挂电脑问").
 *    - Completely silent (no sound, no vibration, no badge) and hidden from lock screen.
 */
internal object LocalNotifier {

    private const val TAG = SiteConfig.LOG_TAG
    private const val CHANNEL_ID = "gemini_bg_events"
    private const val LEGACY_QUICK_BAR_CHANNEL_ID = "gemini_quick_ask_bar"
    private const val QUICK_BAR_CHANNEL_ID = "gemini_quick_ask_bar_v2"
    private const val UPDATE_CHANNEL_ID = "update_download"
    private const val NOTIF_ID = 2101
    private const val NOTIF_ID_QUICK_BAR = 2103
    private const val NOTIF_ID_UPDATE_DOWNLOAD = 2110
    private const val REQ_QUICK_BAR_OPEN = 2104
    private const val REQ_QUICK_BAR_ASK = 2105
    private const val REQ_QUICK_BAR_MCP = 2106
    private const val REQ_QUICK_BAR_PILL_ASK = 2107
    private const val REQ_QUICK_BAR_PILL_MCP = 2108
    private const val REQ_UPDATE_OPEN = 2111
    private const val REQ_UPDATE_CANCEL = 2112
    private const val COOLDOWN_MS = 4_000L
    const val REQ_POST_NOTIFICATIONS = 2102
    const val KEY_QUICK_ASK_TEXT = "gemini_quick_ask_text"
    const val ACTION_QUICK_ASK = "com.tao.gemini.ACTION_QUICK_ASK"
    const val ACTION_CANCEL_UPDATE_DOWNLOAD = "com.tao.gemini.ACTION_CANCEL_UPDATE_DOWNLOAD"
    const val EXTRA_DIRECT_PROMPT = "extra_direct_prompt"
    const val EXTRA_MOUNT_MCP = "extra_mount_mcp"
    const val EXTRA_AUTO_FOCUS = "extra_auto_focus"
    const val EXTRA_AUTO_SEND = "extra_auto_send"
    const val EXTRA_OPEN_ATTACH = "extra_open_attach"
    const val EXTRA_WIDGET_ACTION = "extra_widget_action"
    const val EXTRA_PREUPLOADED_COUNT = "extra_preuploaded_count"
    const val EXTRA_FALLBACK_CLIP_ONLY = "extra_fallback_clip_only"
    const val EXTRA_REMAINING_ATTACH_URIS = "extra_remaining_attach_uris"
    const val EXTRA_FALLBACK_ALL_ATTACH_URIS = "extra_fallback_all_attach_uris"
    const val EXTRA_TARGET_MODE = "extra_target_mode"
    const val EXTRA_TARGET_MODEL = "extra_target_model"
    const val EXTRA_TARGET_THINKING = "extra_target_thinking"
    const val EXTRA_INTERNAL_TOKEN = "extra_internal_token"
    const val EXTRA_SUBMIT_ID = "extra_submit_id"
    const val WIDGET_ACTION_ATTACH = "attach"
    const val WIDGET_ACTION_VOICE = "voice"

    @Volatile
    private var lastNotifyAtMs = 0L

    /** Process-scoped state (null = unknown on cold start so 1st cancel cleans stale post-upgrade notifications). */
    @Volatile
    private var quickBarState: Boolean? = null

    @Volatile
    private var bgEventPosted: Boolean? = null

    @Volatile
    private var eventChannelReady = false

    @Volatile
    private var quickBarChannelReady = false

    @Volatile
    private var updateChannelReady = false

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** Prompts once on Android 13+ when local reminders or quick-ask banner are enabled. */
    fun requestPermissionIfNeeded(activity: Activity, force: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (hasPermission(activity)) return
        if (!force && activity.hasPromptedNotificationPermission()) return
        activity.markNotificationPermissionPrompted()
        try {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQ_POST_NOTIFICATIONS,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "request POST_NOTIFICATIONS failed", t)
        }
    }

    fun notifyBackgroundEvent(context: Context, kind: String) {
        if (!context.isBackgroundNotifyEnabled()) return
        if (!hasPermission(context)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotifyAtMs < COOLDOWN_MS) return
        lastNotifyAtMs = now

        val (titleRes, bodyRes) = when (kind) {
            "mcp" -> R.string.notif_mcp_title to R.string.notif_mcp_body
            "done" -> R.string.notif_done_title to R.string.notif_done_body
            else -> return
        }

        try {
            ensureEventChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pendingIntent = PendingIntent.getActivity(context, NOTIF_ID, openIntent, piFlags)

            val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_gemini)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.notif_lockscreen_private))
                .build()

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_gemini)
                .setContentTitle(context.getString(titleRes))
                .setContentText(context.getString(bodyRes))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context).notify(NOTIF_ID, notif)
            bgEventPosted = true
        } catch (t: Throwable) {
            Log.w(TAG, "notifyBackgroundEvent($kind) failed", t)
        }
    }

    private fun isBannerActive(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return quickBarState == true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return quickBarState == true
        return runCatching { nm.activeNotifications.any { it.id == NOTIF_ID_QUICK_BAR } }
            .getOrDefault(quickBarState == true)
    }

    /** Posts or removes the never-collapsed Quick-Ask pill notification banner according to user pref. */
    fun syncQuickAskBanner(context: Context, force: Boolean = false) {
        if (!context.isQuickAskBannerEnabled()) {
            cancelQuickAskBanner(context)
            return
        }
        if (!hasPermission(context)) return
        if (!force && quickBarState == true && isBannerActive(context)) return

        try {
            ensureQuickBarChannel(context)

            val immutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            // RemoteInput requires FLAG_MUTABLE on Android 12+; Intent MUST stay strictly explicit for Android 14+.
            val mutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

            // Compact never-collapsed pill bar taps -> float translucent QuickAskOverlayActivity over current app!
            val pillAskIntent = Intent(context, QuickAskOverlayActivity::class.java).apply {
                action = ACTION_QUICK_ASK
                putExtra(EXTRA_MOUNT_MCP, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pillAskPending = PendingIntent.getActivity(
                context,
                REQ_QUICK_BAR_PILL_ASK,
                pillAskIntent,
                immutableFlags,
            )

            val pillMcpIntent = Intent(context, QuickAskOverlayActivity::class.java).apply {
                action = ACTION_QUICK_ASK
                putExtra(EXTRA_MOUNT_MCP, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pillMcpPending = PendingIntent.getActivity(
                context,
                REQ_QUICK_BAR_PILL_MCP,
                pillMcpIntent,
                immutableFlags,
            )

            val compactBar = RemoteViews(context.packageName, R.layout.notif_quick_ask_bar).apply {
                setOnClickPendingIntent(R.id.notif_pill_ask, pillAskPending)
                setOnClickPendingIntent(R.id.notif_btn_mcp, pillMcpPending)
            }

            // Expanded Action 1: Inline RemoteInput ("直接提问")
            val internalToken = context.getOrCreateInternalIntentToken()
            val askIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_QUICK_ASK
                putExtra(EXTRA_INTERNAL_TOKEN, internalToken)
                putExtra(EXTRA_MOUNT_MCP, false)
                putExtra(EXTRA_AUTO_FOCUS, true)
                putExtra(EXTRA_AUTO_SEND, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val askPending = PendingIntent.getActivity(context, REQ_QUICK_BAR_ASK, askIntent, mutableFlags)
            val askInput = RemoteInput.Builder(KEY_QUICK_ASK_TEXT)
                .setLabel(context.getString(R.string.quick_bar_input_hint))
                .build()
            val askAction = NotificationCompat.Action.Builder(
                R.drawable.ic_qs_gemini,
                context.getString(R.string.quick_bar_action_ask),
                askPending,
            )
                .addRemoteInput(askInput)
                .setAllowGeneratedReplies(false)
                .build()

            // Expanded Action 2: Inline RemoteInput with @我的电脑 auto-mount ("挂电脑问")
            val mcpAskIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_QUICK_ASK
                putExtra(EXTRA_INTERNAL_TOKEN, internalToken)
                putExtra(EXTRA_MOUNT_MCP, true)
                putExtra(EXTRA_AUTO_FOCUS, true)
                putExtra(EXTRA_AUTO_SEND, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val mcpAskPending = PendingIntent.getActivity(context, REQ_QUICK_BAR_MCP, mcpAskIntent, mutableFlags)
            val mcpAskInput = RemoteInput.Builder(KEY_QUICK_ASK_TEXT)
                .setLabel(context.getString(R.string.quick_bar_mcp_input_hint_fmt, context.getMcpConnectorName()))
                .build()
            val mcpAskAction = NotificationCompat.Action.Builder(
                R.drawable.ic_qs_gemini,
                context.getString(R.string.quick_bar_action_mcp),
                mcpAskPending,
            )
                .addRemoteInput(mcpAskInput)
                .setAllowGeneratedReplies(false)
                .build()

            val openPending = PendingIntent.getActivity(
                context,
                REQ_QUICK_BAR_OPEN,
                pillAskIntent,
                immutableFlags,
            )

            val notif = NotificationCompat.Builder(context, QUICK_BAR_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_gemini)
                .setContentTitle(context.getString(R.string.quick_bar_title))
                .setContentText(context.getString(R.string.quick_bar_body))
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(compactBar)
                .setCustomBigContentView(compactBar)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setContentIntent(openPending)
                .addAction(askAction)
                .addAction(mcpAskAction)
                .build()

            NotificationManagerCompat.from(context).notify(NOTIF_ID_QUICK_BAR, notif)
            quickBarState = true
        } catch (t: Throwable) {
            Log.w(TAG, "syncQuickAskBanner failed", t)
        }
    }

    fun cancelQuickAskBanner(context: Context) {
        if (quickBarState == false) return
        try {
            NotificationManagerCompat.from(context).cancel(NOTIF_ID_QUICK_BAR)
            quickBarState = false
        } catch (_: Throwable) {
        }
    }

    /** Cancels only transient background alerts; keeps the persistent Quick-Ask banner intact. */
    fun cancelAll(context: Context) {
        if (bgEventPosted == false) return
        try {
            NotificationManagerCompat.from(context).cancel(NOTIF_ID)
            bgEventPosted = false
        } catch (_: Throwable) {
        }
    }

    /** Posts or updates the silent ongoing update APK download progress notification with a Cancel action. */
    fun showUpdateDownloadProgress(context: Context, version: String, percent: Int, statusText: String) {
        if (!hasPermission(context)) return
        try {
            ensureUpdateChannel(context)
            val immutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

            val openIntent = Intent(context, SettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openPending = PendingIntent.getActivity(context, REQ_UPDATE_OPEN, openIntent, immutableFlags)

            val cancelIntent = Intent(context, UpdateDownloadCancelReceiver::class.java).apply {
                action = ACTION_CANCEL_UPDATE_DOWNLOAD
            }
            val cancelPending = PendingIntent.getBroadcast(context, REQ_UPDATE_CANCEL, cancelIntent, immutableFlags)

            val clamped = percent.coerceIn(0, 100)
            val title = if (version.isNotBlank()) "正在下载 Gemini v$version" else "正在下载 Gemini 更新"
            val notif = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_gemini)
                .setContentTitle(title)
                .setContentText(statusText)
                .setProgress(100, clamped, clamped == 0 && statusText.contains("重试"))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setContentIntent(openPending)
                .addAction(0, context.getString(R.string.update_notif_cancel), cancelPending)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIF_ID_UPDATE_DOWNLOAD, notif)
        } catch (t: Throwable) {
            Log.w(TAG, "showUpdateDownloadProgress failed", t)
        }
    }

    /** Replaces the progress notification with a tap-to-install completion notification. */
    fun showUpdateDownloadComplete(context: Context, version: String) {
        if (!hasPermission(context)) return
        try {
            ensureUpdateChannel(context)
            val immutableFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

            val openIntent = Intent(context, SettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openPending = PendingIntent.getActivity(context, REQ_UPDATE_OPEN, openIntent, immutableFlags)

            val title = if (version.isNotBlank()) "Gemini v$version 已下载完成" else "Gemini 更新包已下载完成"
            val notif = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_gemini)
                .setContentTitle(title)
                .setContentText("点击打开设置页立即安装")
                .setOngoing(false)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(openPending)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIF_ID_UPDATE_DOWNLOAD, notif)
        } catch (t: Throwable) {
            Log.w(TAG, "showUpdateDownloadComplete failed", t)
        }
    }

    fun cancelUpdateDownloadNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(NOTIF_ID_UPDATE_DOWNLOAD)
        } catch (_: Throwable) {
        }
    }

    private fun ensureUpdateChannel(context: Context) {
        if (updateChannelReady || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(UPDATE_CHANNEL_ID) != null) {
            updateChannelReady = true
            return
        }
        val channel = NotificationChannel(
            UPDATE_CHANNEL_ID,
            context.getString(R.string.update_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.update_notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
        updateChannelReady = true
    }

    private fun ensureEventChannel(context: Context) {
        if (eventChannelReady || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) {
            eventChannelReady = true
            return
        }
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notif_channel_desc)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(channel)
        eventChannelReady = true
    }

    private fun ensureQuickBarChannel(context: Context) {
        if (quickBarChannelReady || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        // Clean up legacy IMPORTANCE_LOW channel so system notification settings stay tidy
        if (nm.getNotificationChannel(LEGACY_QUICK_BAR_CHANNEL_ID) != null) {
            try {
                nm.deleteNotificationChannel(LEGACY_QUICK_BAR_CHANNEL_ID)
            } catch (_: Throwable) {
            }
        }
        if (nm.getNotificationChannel(QUICK_BAR_CHANNEL_ID) != null) {
            quickBarChannelReady = true
            return
        }
        val channel = NotificationChannel(
            QUICK_BAR_CHANNEL_ID,
            context.getString(R.string.quick_bar_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.quick_bar_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = NotificationCompat.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(channel)
        quickBarChannelReady = true
    }
}
