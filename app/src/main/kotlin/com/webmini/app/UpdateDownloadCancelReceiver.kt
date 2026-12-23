package com.webmini.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.webmini.app.webview.UpdateChecker

/**
 * Non-exported receiver for the "取消下载" action button on the update progress notification.
 */
class UpdateDownloadCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != LocalNotifier.ACTION_CANCEL_UPDATE_DOWNLOAD) return
        UpdateChecker.cancelDownload(context.applicationContext)
        LocalNotifier.cancelUpdateDownloadNotification(context.applicationContext)
    }
}
