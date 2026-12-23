package com.webmini.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

/**
 * Hides the black flash that appears when the app returns from the task
 * manager, while the GPU surface is recreated.
 *
 * Uses 0.65x downsampled ARGB_8888 (saves ~58% RAM & GPU bandwidth without
 * RGB_565 dark-gradient banding) with monotonic captureToken + released guard.
 */
internal class ResumeSnapshot private constructor(
    private val activity: Activity,
    private val view: ImageView,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var bitmap: Bitmap? = null
    private var lastCaptureAt = 0L
    private var captureToken = 0L
    private var released = false

    private val fadeOut = Runnable { clear() }

    /** Copies the current window onto the overlay. Call it while the surface is still alive. */
    fun capture() {
        if (released || activity.isFinishing || activity.isDestroyed) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastCaptureAt < MIN_CAPTURE_INTERVAL_MS) return
        val decor = activity.window?.decorView ?: return
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) return
        lastCaptureAt = now

        handler.removeCallbacks(fadeOut)
        view.visibility = View.GONE

        val token = ++captureToken
        val scaledW = (width * DOWNSAMPLE_SCALE).toInt().coerceAtLeast(1)
        val scaledH = (height * DOWNSAMPLE_SCALE).toInt().coerceAtLeast(1)

        try {
            val copy = Bitmap.createBitmap(scaledW, scaledH, Bitmap.Config.ARGB_8888)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                copyWithPixelCopy(copy, token)
            } else {
                val canvas = Canvas(copy)
                canvas.scale(scaledW.toFloat() / width.toFloat(), scaledH.toFloat() / height.toFloat())
                decor.draw(canvas)
                showIfMatchingAspect(copy)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "snapshot capture failed", t)
        }
    }

    /**
     * Removes the overlay after [delayMs]. A newer call replaces a pending one.
     * Does nothing while the overlay is hidden.
     */
    fun scheduleFadeOut(delayMs: Long) {
        if (released || view.visibility != View.VISIBLE) return
        handler.removeCallbacks(fadeOut)
        handler.postDelayed(fadeOut, delayMs)
    }

    private fun copyWithPixelCopy(target: Bitmap, token: Long) {
        PixelCopy.request(activity.window, target, { result ->
            if (released || token != captureToken || activity.isFinishing || activity.isDestroyed) {
                target.recycle()
                return@request
            }
            if (result == PixelCopy.SUCCESS) {
                showIfMatchingAspect(target)
                if (activity.hasWindowFocus()) scheduleFadeOut(FADE_OUT_DELAY_MS)
            } else {
                Log.w(TAG, "snapshot PixelCopy failed, code=$result")
                target.recycle()
            }
        }, handler)
    }

    private fun showIfMatchingAspect(newBitmap: Bitmap) {
        val decor = activity.window?.decorView
        if (decor != null && decor.width > 0 && decor.height > 0) {
            val viewAspect = decor.width.toFloat() / decor.height.toFloat()
            val bmpAspect = newBitmap.width.toFloat() / newBitmap.height.toFloat()
            if (abs(viewAspect - bmpAspect) / viewAspect > ASPECT_TOLERANCE) {
                newBitmap.recycle()
                return
            }
        }
        releaseBitmap()
        bitmap = newBitmap
        view.setImageBitmap(newBitmap)
        view.visibility = View.VISIBLE
    }

    private fun clear() {
        if (view.visibility != View.VISIBLE) return
        view.visibility = View.GONE
        releaseBitmap()
    }

    /** Cancels pending fade-out and frees the snapshot bitmap immediately (e.g. onTrimMemory / onDestroy). */
    fun releaseNow(permanent: Boolean = false) {
        if (permanent) released = true
        captureToken++
        handler.removeCallbacks(fadeOut)
        view.visibility = View.GONE
        releaseBitmap()
    }

    /** Detaches the bitmap from the view before recycling, so the view never draws a recycled bitmap. */
    private fun releaseBitmap() {
        view.setImageBitmap(null)
        bitmap?.recycle()
        bitmap = null
    }

    companion object {
        private const val TAG = SiteConfig.LOG_TAG
        private const val MIN_CAPTURE_INTERVAL_MS = 600L
        private const val DOWNSAMPLE_SCALE = 0.65f
        private const val ASPECT_TOLERANCE = 0.05f

        /** Time the WebView gets to repaint after the window regains focus. */
        const val FADE_OUT_DELAY_MS = 300L

        fun attachTo(activity: Activity): ResumeSnapshot? = try {
            val view = ImageView(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                scaleType = ImageView.ScaleType.FIT_XY
                visibility = View.GONE
            }
            (activity.window.decorView as ViewGroup).addView(view)
            ResumeSnapshot(activity, view)
        } catch (t: Throwable) {
            Log.e(TAG, "snapshot overlay attach failed", t)
            null
        }
    }
}
