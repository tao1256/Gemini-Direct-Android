package com.webmini.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

/**
 * Ultra-lightweight, zero-CPU, zero-notification task-removal sentinel.
 *
 * Started ONLY while Gemini owns a Clash Meta auto-started VPN session, and stopped
 * immediately upon clean exit. When the user swipes Gemini away from Recent Apps,
 * Android delivers [onTaskRemoved] so we can dispatch STOP_CLASH (works on Android 13/14+
 * when "Display over other apps" permission is granted to exempt BAL).
 */
class ClashTaskGuardService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onTaskRemoved(rootIntent: Intent?) {
        ClashAutoBridge.maybeStopOnTaskRemoved(this)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        fun arm(context: Context) {
            try {
                context.startService(Intent(context, ClashTaskGuardService::class.java))
            } catch (_: Throwable) {
            }
        }

        fun disarm(context: Context) {
            try {
                context.stopService(Intent(context, ClashTaskGuardService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
