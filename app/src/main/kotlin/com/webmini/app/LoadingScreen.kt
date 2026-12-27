package com.webmini.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlin.math.cos

/**
 * Minimalist flagship splash overlay matching both Dark & Light home-screen aurora aesthetics:
 * - Pure OLED black (or porcelain light #FAF9F9) with borderless, silky dual-blob bottom aurora
 *   and a whisper-soft core light bloom ([AntigravitySplashView]).
 * - Official 4-color Gemini sparkle enters with Google's signature subtle quarter-unfold
 *   (-24 deg -> 0 deg, scale 0.82 -> 1.0) and holds a calm optical breath (zero awkward wobbling).
 * - Dissolves cleanly into the live page on DOM ready and releases all animators immediately (0% cost).
 */
internal class LoadingScreen(private val activity: MainActivity) {

    val overlay: View = activity.findViewById(R.id.loading_overlay)
    private val logo: ImageView = activity.findViewById(R.id.loading_logo)
    private val auroraBackdrop: AntigravitySplashView? = activity.findViewById(R.id.loading_particle_halo)
    val progressBar: LinearProgressIndicator = activity.findViewById(R.id.loading_progress_bar)

    private var splashAnimator: ValueAnimator? = null
    private var exitAnimator: ValueAnimator? = null
    private var startElapsedMs = 0L
    private var isHidden = false
    private val entryEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    /** Applies the 4-color sparkle and matches overlay surface + aurora palette to active page theme. */
    fun updateLogoForTheme() {
        val dark = activity.effectiveDarkTheme
        overlay.setBackgroundColor(if (dark) Color.BLACK else LIGHT_BG_COLOR)
        logo.setImageResource(R.drawable.ic_gemini_sparkle_4color)
        auroraBackdrop?.setDarkTheme(dark)
    }

    fun syncProgressBar() {
        val show = runCatching { activity.appPrefs.getBoolean(App.PREF_LOADING_PROGRESS, false) }
            .getOrDefault(false)
        progressBar.visibility = if (show) View.VISIBLE else View.GONE
        if (show) progressBar.setProgressCompat(0, false)
    }

    fun onPageProgress(rawPercent: Int) {
        if (progressBar.visibility == View.VISIBLE && !activity.initialLoadComplete) {
            progressBar.setProgressCompat(rawPercent * MAX_RAW_PROGRESS / 100, true)
        }
    }

    /** Starts the crisp Gemini sparkle unfold + silky atmospheric aurora backdrop. */
    fun startLogoAnimation() {
        exitAnimator?.removeAllListeners()
        exitAnimator?.cancel()
        exitAnimator = null
        overlay.animate().setListener(null).cancel()
        overlay.setLayerType(View.LAYER_TYPE_NONE, null)
        stopLogoAnimation()
        isHidden = false
        overlay.alpha = 1f
        overlay.scaleX = 1f
        overlay.scaleY = 1f

        val dark = activity.effectiveDarkTheme
        if (activity.isEffectivePowerSaver()) {
            logo.setLayerType(View.LAYER_TYPE_NONE, null)
            auroraBackdrop?.renderStaticFrame(dark)
            return
        }

        logo.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        auroraBackdrop?.setDarkTheme(dark)

        startElapsedMs = SystemClock.elapsedRealtime()
        var lastTickMs = 0L

        splashAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 60_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = SystemClock.elapsedRealtime()
                if (now - lastTickMs < FRAME_INTERVAL_MS) return@addUpdateListener
                lastTickMs = now

                val elapsedMs = now - startElapsedMs
                val elapsedSec = elapsedMs * 0.001f
                val rawEnter = (elapsedMs.toFloat() / ENTER_DURATION_MS).coerceIn(0f, 1f)
                val easedEnter = entryEase.getInterpolation(rawEnter)

                // Signature Google Gemini sparkle unfold: crisp -24deg -> 0deg settle, then calm optical breath
                val breathe = if (rawEnter >= 1f) {
                    1f + 0.026f * (1f - cos((elapsedSec - ENTER_DURATION_MS * 0.001f) * 2.1f)) * 0.5f
                } else {
                    1f
                }
                val logoScale = (0.82f + 0.18f * easedEnter) * breathe
                logo.scaleX = logoScale
                logo.scaleY = logoScale
                logo.rotation = -24f * (1f - easedEnter)
                logo.alpha = 0.72f + 0.28f * easedEnter
                logo.translationY = 0f

                auroraBackdrop?.updateFrame(elapsedSec, rawEnter, 0f)
            }
            start()
        }
    }

    /** Stops only the splash pulse animator (does not interrupt an in-progress exit dissolve). */
    fun stopLogoAnimation() {
        splashAnimator?.cancel()
        splashAnimator = null
        logo.clearAnimation()
        logo.scaleX = 1f
        logo.scaleY = 1f
        logo.alpha = 1f
        logo.rotation = 0f
        logo.translationY = 0f
        logo.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    /** Called from MainActivity.onStop(): stops animation and finishes hiding only if exit already started. */
    fun onStop() {
        stopLogoAnimation()
        if (isHidden) {
            release()
        }
    }

    /** Releases all active splash/exit animators cleanly on teardown. */
    fun release() {
        stopLogoAnimation()
        exitAnimator?.removeAllListeners()
        exitAnimator?.cancel()
        exitAnimator = null
        overlay.animate().setListener(null).cancel()
        overlay.visibility = View.GONE
        overlay.alpha = 0f
        overlay.scaleX = 1f
        overlay.scaleY = 1f
        overlay.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    fun onDomReady() {
        if (activity.isFinishing || activity.isDestroyed || activity.initialLoadComplete || activity.webClients.mainFrameLoadFailed) return
        // Force-sync runtime preferences (especially custom MCP connector name) BEFORE dispatching pending Quick-Ask!
        val view = activity.webViewOrNull
        view?.let { activity.syncRuntimeStateToWebView(it, force = true) }
        hideNow()
        activity.share.kickPendingSharePipelines()
        if (view != null) {
            activity.dispatchPendingQuickAskIfHealthy(view)
        } else {
            activity.dispatchPendingQuickAsk()
        }
    }

    /** Silky 260ms optical dissolve directly into the live Gemini aurora page. */
    fun hideNow() {
        if (activity.initialLoadComplete) return
        activity.initialLoadComplete = true
        isHidden = true
        if (progressBar.visibility == View.VISIBLE) progressBar.setProgressCompat(100, true)

        splashAnimator?.cancel()
        splashAnimator = null
        exitAnimator?.cancel()
        overlay.animate().cancel()

        if (!activity.isForeground) {
            finishHideCleanup()
            return
        }

        if (activity.isEffectivePowerSaver()) {
            overlay.animate()
                .alpha(0f)
                .setDuration(POWER_SAVER_EXIT_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { finishHideCleanup() }
                .start()
            return
        }

        // Hardware-layer alpha dissolve avoids per-frame full-screen saveLayer + 3x RadialGradient redraw
        // while the WebView paints its first frame underneath.
        overlay.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        val startLogoScale = logo.scaleX

        exitAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = EXIT_FADE_MS
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                val s = startLogoScale * (1f + 0.08f * p)
                logo.scaleX = s
                logo.scaleY = s
                logo.alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                overlay.alpha = (1f - p).coerceIn(0f, 1f)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    exitAnimator = null
                    finishHideCleanup()
                }
            })
            start()
        }
    }

    private fun finishHideCleanup() {
        overlay.visibility = View.GONE
        overlay.alpha = 1f
        overlay.scaleX = 1f
        overlay.scaleY = 1f
        overlay.setLayerType(View.LAYER_TYPE_NONE, null)
        stopLogoAnimation()
    }

    private companion object {
        const val MAX_RAW_PROGRESS = 90
        const val FRAME_INTERVAL_MS = 16L
        const val ENTER_DURATION_MS = 340L
        const val EXIT_FADE_MS = 150L
        const val POWER_SAVER_EXIT_MS = 100L
        const val LIGHT_BG_COLOR = 0xFFFAF9F9.toInt()
    }
}
