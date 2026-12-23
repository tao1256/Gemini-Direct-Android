package com.webmini.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews

/**
 * Minimalist 4x1 Home-Screen Search Bar Widget:
 * [ ✦ 问问 Gemini… ]  (+)  (💻)
 * Every button wakes the translucent floating input box directly over the desktop.
 * Zero periodic updates (updatePeriodMillis=0) and zero background cost.
 */
class GeminiWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val views = buildViews(context)
        for (widgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    internal companion object {
        private const val REQ_WIDGET_ASK = 2201
        private const val REQ_WIDGET_MCP = 2202
        private const val REQ_WIDGET_ATTACH = 2203

        @Volatile
        private var refreshedThisProcess = false

        /** Refreshes all placed home-screen widget instances once per app process so APK upgrades apply immediately without per-resume IPC. */
        fun refreshAll(context: Context) {
            if (refreshedThisProcess) return
            try {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, GeminiWidgetProvider::class.java))
                refreshedThisProcess = true
                if (ids == null || ids.isEmpty()) return
                val views = buildViews(context)
                for (id in ids) {
                    manager.updateAppWidget(id, views)
                }
            } catch (_: Throwable) {
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_quick_ask)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

            // 1. Tap "✦ 问问 Gemini…" -> floating translucent quick-ask box
            val askIntent = Intent(context, QuickAskOverlayActivity::class.java).apply {
                action = LocalNotifier.ACTION_QUICK_ASK
                putExtra(LocalNotifier.EXTRA_MOUNT_MCP, false)
                putExtra(LocalNotifier.EXTRA_OPEN_ATTACH, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widget_ask_area,
                PendingIntent.getActivity(context, REQ_WIDGET_ASK, askIntent, flags),
            )

            // 2. Tap "+" -> floating translucent quick-ask box + immediately open native Photo/File picker
            val attachIntent = Intent(context, QuickAskOverlayActivity::class.java).apply {
                action = LocalNotifier.ACTION_QUICK_ASK
                putExtra(LocalNotifier.EXTRA_MOUNT_MCP, false)
                putExtra(LocalNotifier.EXTRA_OPEN_ATTACH, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widget_attach_button,
                PendingIntent.getActivity(context, REQ_WIDGET_ATTACH, attachIntent, flags),
            )

            // 3. Tap "💻" -> floating translucent quick-ask box with @我的电脑 pre-enabled
            val mcpIntent = Intent(context, QuickAskOverlayActivity::class.java).apply {
                action = LocalNotifier.ACTION_QUICK_ASK
                putExtra(LocalNotifier.EXTRA_MOUNT_MCP, true)
                putExtra(LocalNotifier.EXTRA_OPEN_ATTACH, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widget_mcp_button,
                PendingIntent.getActivity(context, REQ_WIDGET_MCP, mcpIntent, flags),
            )

            return views
        }
    }
}
