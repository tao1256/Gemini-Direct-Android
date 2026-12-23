package com.webmini.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure optical aurora backdrop for the cold-start splash screen.
 *
 * Zero geometric clutter (no dots, no wire rings): draws only borderless, velvety radial light
 * that matches the exact Dark & Light home-screen aurora palette so the splash dissolves
 * seamlessly into the live Gemini interface.
 *
 * Pre-allocates all Paints and caches RadialGradients on size/theme change (zero per-frame allocs).
 */
internal class AntigravitySplashView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val coreBloomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftAuroraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rightAuroraPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var darkTheme = true
    private var elapsedSec = 0f
    private var enterProgress = 0f
    private var exitProgress = 0f

    private var viewW = 0f
    private var viewH = 0f
    private var coreRadius = 0f
    private var auroraRadius = 0f

    fun setDarkTheme(dark: Boolean) {
        if (darkTheme == dark && coreBloomPaint.shader != null) return
        darkTheme = dark
        rebuildShaders()
        invalidate()
    }

    fun updateFrame(elapsedSeconds: Float, enter: Float, exit: Float) {
        elapsedSec = elapsedSeconds
        enterProgress = enter.coerceIn(0f, 1f)
        exitProgress = exit.coerceIn(0f, 1f)
        invalidate()
    }

    fun renderStaticFrame(dark: Boolean) {
        darkTheme = dark
        elapsedSec = 0f
        enterProgress = 1f
        exitProgress = 0f
        rebuildShaders()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewW = w.toFloat()
        viewH = h.toFloat()
        val minDim = min(viewW, viewH)
        coreRadius = minDim * 0.42f
        auroraRadius = max(viewW * 0.88f, viewH * 0.44f)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        if (viewW <= 0f || viewH <= 0f) return

        // 1. Whisper-soft velvety bloom directly behind the centered 4-color Gemini sparkle
        val coreColors = if (darkTheme) {
            intArrayOf(
                0x364E86FF, // Luminous sapphire core
                0x1A7C5CFF, // Velvety violet halo
                0x00000000
            )
        } else {
            intArrayOf(
                0x246EA4FF, // Delicate sky tint
                0x12A78BFA, // Whisper lavender
                0x00FAF9F9
            )
        }
        coreBloomPaint.shader = RadialGradient(
            0f, 0f, coreRadius.coerceAtLeast(1f),
            coreColors,
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )

        // 2. Bottom-left primary aurora mist (matches live home screen Dark & Light aurora)
        val leftColors = if (darkTheme) {
            intArrayOf(
                0xB02464FA.toInt(), // Deep ocean sapphire
                0x521842CE, // Royal indigo
                0x00000000
            )
        } else {
            intArrayOf(
                0x5870A8FF, // Airy pastel sky blue
                0x2896C0FF, // Soft mist blue
                0x00FAF9F9
            )
        }
        leftAuroraPaint.shader = RadialGradient(
            0f, 0f, auroraRadius.coerceAtLeast(1f),
            leftColors,
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )

        // 3. Bottom-right secondary aurora mist (counter-drifting violet-cobalt harmony)
        val rightColors = if (darkTheme) {
            intArrayOf(
                0x8C5C78FF.toInt(), // Luminous cobalt-violet
                0x3E4638E0, // Deep twilight purple
                0x00000000
            )
        } else {
            intArrayOf(
                0x4AA88EFF, // Airy pastel lavender
                0x227EC4FF, // Translucent sky
                0x00FAF9F9
            )
        }
        rightAuroraPaint.shader = RadialGradient(
            0f, 0f, (auroraRadius * 0.94f).coerceAtLeast(1f),
            rightColors,
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (viewW <= 0f || viewH <= 0f) return

        val invEnter = 1f - enterProgress
        val easedEnter = 1f - invEnter * invEnter * invEnter
        val masterAlpha = easedEnter * (1f - exitProgress)
        if (masterAlpha <= 0.004f) return

        val cx = viewW * 0.5f
        val cy = viewH * 0.5f

        // 1. Bottom-left silky aurora blob drifting gently
        val driftAx = viewW * (0.34f + 0.05f * sin(elapsedSec * 0.85f))
        val driftAy = viewH * (1.02f - 0.03f * easedEnter - 0.015f * cos(elapsedSec * 0.72f))
        leftAuroraPaint.alpha = (255f * (0.82f + 0.18f * sin(elapsedSec * 0.9f)) * masterAlpha)
            .toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(driftAx, driftAy)
        canvas.scale(1.18f, 0.78f)
        canvas.drawCircle(0f, 0f, auroraRadius, leftAuroraPaint)
        canvas.restore()

        // 2. Bottom-right silky aurora blob drifting in counter-phase
        val driftBx = viewW * (0.68f - 0.05f * cos(elapsedSec * 0.76f))
        val driftBy = viewH * (1.04f - 0.03f * easedEnter - 0.018f * sin(elapsedSec * 0.68f))
        rightAuroraPaint.alpha = (255f * (0.78f + 0.22f * cos(elapsedSec * 0.82f)) * masterAlpha)
            .toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(driftBx, driftBy)
        canvas.scale(1.14f, 0.74f)
        canvas.drawCircle(0f, 0f, auroraRadius * 0.94f, rightAuroraPaint)
        canvas.restore()

        // 3. Soft radial core bloom centered directly behind the Gemini 4-color sparkle
        val coreScale = (0.78f + 0.22f * easedEnter) * (1f + 0.06f * sin(elapsedSec * 1.6f)) * (1f + 0.18f * exitProgress)
        coreBloomPaint.alpha = (255f * (0.84f + 0.16f * cos(elapsedSec * 1.5f)) * masterAlpha)
            .toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(coreScale, coreScale)
        canvas.drawCircle(0f, 0f, coreRadius, coreBloomPaint)
        canvas.restore()
    }
}
