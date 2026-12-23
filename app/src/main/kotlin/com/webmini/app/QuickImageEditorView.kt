package com.webmini.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight zero-dependency image preview & quick-edit canvas:
 * - [Mode.VIEW]: crisp fitCenter preview with pinch-zoom (1x..4x), pan, and double-tap zoom.
 * - [Mode.CROP]: 4-corner + 4-edge draggable crop frame with rule-of-thirds guides.
 * - [Mode.DRAW]: smooth red-pen freehand markup with undo stack, stored in normalized [0..1]
 *   bitmap coordinates so strokes bake crisply onto the exported full-res image.
 */
internal class QuickImageEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode { VIEW, CROP, DRAW }

    private class NormalizedStroke(val points: MutableList<PointF>) {
        val unitPath = Path()
        var dirty = true
    }

    private val density = resources.displayMetrics.density
    private var bitmap: Bitmap? = null

    var mode: Mode = Mode.VIEW
        set(value) {
            if (field == value) return
            field = value
            if (value != Mode.VIEW) {
                resetZoom()
            }
            if (value == Mode.CROP) {
                resetCropToFull()
            }
            invalidate()
        }

    var onStateChanged: (() -> Unit)? = null

    private var modified = false
    private val strokes = mutableListOf<NormalizedStroke>()
    private var activeStroke: NormalizedStroke? = null

    // Base fitCenter image bounds in view coordinates
    private val baseRect = RectF()

    // View-mode zoom & pan
    private var zoomScale = 1f
    private var panX = 0f
    private var panY = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var isPanning = false

    // Crop rect in normalized [0..1] image coordinates
    private val cropNorm = RectF(0.06f, 0.06f, 0.94f, 0.94f)
    private var cropHandle = HANDLE_NONE
    private var lastCropTouchX = 0f
    private var lastCropTouchY = 0f

    // Reusable Paints (zero per-frame allocs)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint().apply {
        color = 0xA6000000.toInt()
        style = Paint.Style.FILL
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val cropGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
    }
    private val cropCornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEF4444.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val drawPath = Path()
    private val pathMatrix = Matrix()
    private val displayRect = RectF()
    private val cropViewRect = RectF()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (mode != Mode.VIEW) return false
                zoomScale = (zoomScale * detector.scaleFactor).coerceIn(1f, 4f)
                clampPan()
                invalidate()
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (mode != Mode.VIEW) return false
                if (zoomScale > 1.25f) {
                    resetZoom()
                } else {
                    zoomScale = 2.25f
                    panX = (width * 0.5f - e.x) * (zoomScale - 1f) * 0.6f
                    panY = (height * 0.5f - e.y) * (zoomScale - 1f) * 0.6f
                    clampPan()
                }
                invalidate()
                return true
            }
        },
    )

    fun setImageBitmap(bmp: Bitmap) {
        val old = bitmap
        bitmap = bmp
        if (old != null && old !== bmp && !old.isRecycled) old.recycle()
        strokes.clear()
        activeStroke = null
        modified = false
        resetZoom()
        resetCropToFull()
        recomputeBaseRect()
        invalidate()
        onStateChanged?.invoke()
    }

    /** Detaches and recycles the current editable bitmap (call when the editor dialog closes). */
    fun releaseBitmap() {
        val old = bitmap
        bitmap = null
        strokes.clear()
        activeStroke = null
        if (old != null && !old.isRecycled) old.recycle()
    }

    fun hasUnsavedChanges(): Boolean = modified || strokes.isNotEmpty() || (mode == Mode.CROP && !isFullCrop())

    fun canUndoStroke(): Boolean = strokes.isNotEmpty()

    fun undoLastStroke() {
        if (strokes.isEmpty()) return
        strokes.removeAt(strokes.lastIndex)
        invalidate()
        onStateChanged?.invoke()
    }

    /** Rotates 90 deg clockwise, baking existing strokes first so markup stays aligned. */
    fun rotate90Clockwise() {
        val prev = bitmap ?: return
        val current = renderBakedBitmap(applyCrop = false) ?: return
        val rotated = try {
            val m = Matrix().apply { postRotate(90f) }
            Bitmap.createBitmap(current, 0, 0, current.width, current.height, m, true)
        } catch (_: Throwable) {
            if (current !== prev && !current.isRecycled) current.recycle()
            return
        }
        if (rotated !== current && current !== prev && !current.isRecycled) current.recycle()
        bitmap = rotated
        if (prev !== rotated && !prev.isRecycled) prev.recycle()
        strokes.clear()
        activeStroke = null
        modified = true
        resetZoom()
        resetCropToFull()
        recomputeBaseRect()
        invalidate()
        onStateChanged?.invoke()
    }

    /** Applies the active crop rectangle immediately and returns to VIEW mode. */
    fun commitActiveCrop() {
        if (mode != Mode.CROP) return
        val prev = bitmap
        val cropped = renderBakedBitmap(applyCrop = true) ?: return
        bitmap = cropped
        if (prev != null && prev !== cropped && !prev.isRecycled) prev.recycle()
        strokes.clear()
        activeStroke = null
        modified = true
        mode = Mode.VIEW
        resetZoom()
        resetCropToFull()
        recomputeBaseRect()
        invalidate()
        onStateChanged?.invoke()
    }

    /** Produces the final edited bitmap (with all red-pen strokes and optional active crop baked in). */
    fun exportFinalBitmap(): Bitmap? = renderBakedBitmap(applyCrop = (mode == Mode.CROP && !isFullCrop()))

    private fun renderBakedBitmap(applyCrop: Boolean): Bitmap? {
        var out: Bitmap? = null
        return try {
            val src = bitmap ?: return null
            if (src.isRecycled) return null
            val copy = src.copy(Bitmap.Config.ARGB_8888, true) ?: return null
            out = copy
            if (strokes.isNotEmpty()) {
                val canvas = Canvas(copy)
                val strokePx = max(4f, min(copy.width, copy.height) * 0.0095f)
                val exportPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFEF4444.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = strokePx
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val path = Path()
                val exportMatrix = Matrix().apply { setScale(copy.width.toFloat(), copy.height.toFloat()) }
                for (stroke in strokes) {
                    drawStroke(canvas, stroke, exportMatrix, 0f, 0f, copy.width.toFloat(), copy.height.toFloat(), path, exportPaint)
                }
            }
            if (!applyCrop || copy.width < 4 || copy.height < 4) {
                copy
            } else {
                val left = (cropNorm.left * copy.width).toInt().coerceIn(0, copy.width - 2)
                val top = (cropNorm.top * copy.height).toInt().coerceIn(0, copy.height - 2)
                val right = (cropNorm.right * copy.width).toInt().coerceIn(left + 2, copy.width)
                val bottom = (cropNorm.bottom * copy.height).toInt().coerceIn(top + 2, copy.height)
                val cropped = Bitmap.createBitmap(copy, left, top, right - left, bottom - top)
                if (cropped !== copy) copy.recycle()
                cropped
            }
        } catch (_: Throwable) {
            if (out != null && !out.isRecycled) out.recycle()
            null
        }
    }

    private fun isFullCrop(): Boolean =
        cropNorm.left <= 0.01f && cropNorm.top <= 0.01f && cropNorm.right >= 0.99f && cropNorm.bottom >= 0.99f

    private fun resetCropToFull() {
        cropNorm.set(0.05f, 0.05f, 0.95f, 0.95f)
    }

    private fun resetZoom() {
        zoomScale = 1f
        panX = 0f
        panY = 0f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeBaseRect()
    }

    private fun recomputeBaseRect() {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val pad = 16f * density
        val availW = (width - pad * 2f).coerceAtLeast(1f)
        val availH = (height - pad * 2f).coerceAtLeast(1f)
        val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
        val rw = bmp.width * scale
        val rh = bmp.height * scale
        val left = (width - rw) * 0.5f
        val top = (height - rh) * 0.5f
        baseRect.set(left, top, left + rw, top + rh)
        clampPan()
    }

    private fun clampPan() {
        if (zoomScale <= 1f) {
            panX = 0f
            panY = 0f
            return
        }
        val maxX = max(0f, (baseRect.width() * zoomScale - width) * 0.5f + 24f * density)
        val maxY = max(0f, (baseRect.height() * zoomScale - height) * 0.5f + 24f * density)
        panX = panX.coerceIn(-maxX, maxX)
        panY = panY.coerceIn(-maxY, maxY)
    }

    private fun updateDisplayRect() {
        val cx = baseRect.centerX() + panX
        val cy = baseRect.centerY() + panY
        val hw = baseRect.width() * zoomScale * 0.5f
        val hh = baseRect.height() * zoomScale * 0.5f
        displayRect.set(cx - hw, cy - hh, cx + hw, cy + hh)
    }

    private fun updateCropViewRect() {
        cropViewRect.set(
            baseRect.left + cropNorm.left * baseRect.width(),
            baseRect.top + cropNorm.top * baseRect.height(),
            baseRect.left + cropNorm.right * baseRect.width(),
            baseRect.top + cropNorm.bottom * baseRect.height(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (bmp.isRecycled) return
        if (baseRect.isEmpty) recomputeBaseRect()
        updateDisplayRect()

        // 1. Draw image
        canvas.drawBitmap(bmp, null, displayRect, bmpPaint)

        // 2. Draw red-pen strokes scaled smoothly with displayRect via native Skia Matrix transform
        if (strokes.isNotEmpty()) {
            drawPaint.strokeWidth = 4.2f * density * zoomScale
            pathMatrix.setScale(displayRect.width(), displayRect.height())
            pathMatrix.postTranslate(displayRect.left, displayRect.top)
            for (stroke in strokes) {
                drawStroke(
                    canvas,
                    stroke,
                    pathMatrix,
                    displayRect.left,
                    displayRect.top,
                    displayRect.width(),
                    displayRect.height(),
                    drawPath,
                    drawPaint,
                )
            }
        }

        // 3. Draw crop overlay when in CROP mode
        if (mode == Mode.CROP) {
            updateCropViewRect()
            // Darken outside crop box (4 non-overlapping rectangles)
            canvas.drawRect(baseRect.left, baseRect.top, baseRect.right, cropViewRect.top, scrimPaint)
            canvas.drawRect(baseRect.left, cropViewRect.bottom, baseRect.right, baseRect.bottom, scrimPaint)
            canvas.drawRect(baseRect.left, cropViewRect.top, cropViewRect.left, cropViewRect.bottom, scrimPaint)
            canvas.drawRect(cropViewRect.right, cropViewRect.top, baseRect.right, cropViewRect.bottom, scrimPaint)

            // Subtle 3x3 grid
            val thirdW = cropViewRect.width() / 3f
            val thirdH = cropViewRect.height() / 3f
            canvas.drawLine(cropViewRect.left + thirdW, cropViewRect.top, cropViewRect.left + thirdW, cropViewRect.bottom, cropGridPaint)
            canvas.drawLine(cropViewRect.left + thirdW * 2f, cropViewRect.top, cropViewRect.left + thirdW * 2f, cropViewRect.bottom, cropGridPaint)
            canvas.drawLine(cropViewRect.left, cropViewRect.top + thirdH, cropViewRect.right, cropViewRect.top + thirdH, cropGridPaint)
            canvas.drawLine(cropViewRect.left, cropViewRect.top + thirdH * 2f, cropViewRect.right, cropViewRect.top + thirdH * 2f, cropGridPaint)

            // Crisp border + L-shaped corner handles
            canvas.drawRect(cropViewRect, cropBorderPaint)
            val cornerLen = min(20f * density, min(cropViewRect.width(), cropViewRect.height()) * 0.35f)
            val l = cropViewRect.left
            val t = cropViewRect.top
            val r = cropViewRect.right
            val b = cropViewRect.bottom
            // Top-left
            canvas.drawLine(l, t, l + cornerLen, t, cropCornerPaint)
            canvas.drawLine(l, t, l, t + cornerLen, cropCornerPaint)
            // Top-right
            canvas.drawLine(r - cornerLen, t, r, t, cropCornerPaint)
            canvas.drawLine(r, t, r, t + cornerLen, cropCornerPaint)
            // Bottom-left
            canvas.drawLine(l, b, l + cornerLen, b, cropCornerPaint)
            canvas.drawLine(l, b - cornerLen, l, b, cropCornerPaint)
            // Bottom-right
            canvas.drawLine(r - cornerLen, b, r, b, cropCornerPaint)
            canvas.drawLine(r, b - cornerLen, r, b, cropCornerPaint)
        }
    }

    private fun drawStroke(
        canvas: Canvas,
        stroke: NormalizedStroke,
        matrix: Matrix,
        ox: Float,
        oy: Float,
        w: Float,
        h: Float,
        scratchPath: Path,
        paint: Paint,
    ) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        if (pts.size == 1) {
            // Single tap renders as a crisp round dot at any zoom/export aspect ratio (never distorted by Matrix scale).
            canvas.drawPoint(ox + pts[0].x * w, oy + pts[0].y * h, paint)
            return
        }
        if (stroke.dirty) {
            buildUnitPath(stroke.unitPath, pts)
            stroke.dirty = false
        }
        stroke.unitPath.transform(matrix, scratchPath)
        canvas.drawPath(scratchPath, paint)
    }

    private fun buildUnitPath(out: Path, pts: List<PointF>) {
        out.reset()
        out.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) {
            val prev = pts[i - 1]
            val cur = pts[i]
            out.quadTo(prev.x, prev.y, (prev.x + cur.x) * 0.5f, (prev.y + cur.y) * 0.5f)
        }
        val last = pts.last()
        out.lineTo(last.x, last.y)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null) return false
        return when (mode) {
            Mode.VIEW -> handleViewTouch(event)
            Mode.DRAW -> handleDrawTouch(event)
            Mode.CROP -> handleCropTouch(event)
        }
    }

    private fun handleViewTouch(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastPanX = event.x
                lastPanY = event.y
                isPanning = zoomScale > 1.02f
            }
            MotionEvent.ACTION_MOVE -> {
                if (isPanning && !scaleDetector.isInProgress && event.pointerCount == 1) {
                    panX += event.x - lastPanX
                    panY += event.y - lastPanY
                    lastPanX = event.x
                    lastPanY = event.y
                    clampPan()
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isPanning = false
        }
        return true
    }

    private fun handleDrawTouch(event: MotionEvent): Boolean {
        if (baseRect.isEmpty) return false
        val nx = ((event.x - baseRect.left) / baseRect.width()).coerceIn(0f, 1f)
        val ny = ((event.y - baseRect.top) / baseRect.height()).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!baseRect.contains(event.x, event.y)) return true
                val stroke = NormalizedStroke(mutableListOf(PointF(nx, ny)))
                activeStroke = stroke
                strokes.add(stroke)
                invalidate()
                onStateChanged?.invoke()
            }
            MotionEvent.ACTION_MOVE -> {
                val stroke = activeStroke ?: return true
                val last = stroke.points.lastOrNull()
                if (last == null || hypot(nx - last.x, ny - last.y) > 0.004f) {
                    stroke.points.add(PointF(nx, ny))
                    stroke.dirty = true
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeStroke = null
            }
        }
        return true
    }

    private fun handleCropTouch(event: MotionEvent): Boolean {
        if (baseRect.isEmpty) return false
        updateCropViewRect()
        val hit = 30f * density
        val minNormW = (48f * density / baseRect.width()).coerceIn(0.08f, 0.5f)
        val minNormH = (48f * density / baseRect.height()).coerceIn(0.08f, 0.5f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastCropTouchX = event.x
                lastCropTouchY = event.y
                cropHandle = detectCropHandle(event.x, event.y, hit)
            }
            MotionEvent.ACTION_MOVE -> {
                if (cropHandle == HANDLE_NONE) return true
                val dx = (event.x - lastCropTouchX) / baseRect.width()
                val dy = (event.y - lastCropTouchY) / baseRect.height()
                lastCropTouchX = event.x
                lastCropTouchY = event.y

                when (cropHandle) {
                    HANDLE_TL -> {
                        cropNorm.left = (cropNorm.left + dx).coerceIn(0f, cropNorm.right - minNormW)
                        cropNorm.top = (cropNorm.top + dy).coerceIn(0f, cropNorm.bottom - minNormH)
                    }
                    HANDLE_TR -> {
                        cropNorm.right = (cropNorm.right + dx).coerceIn(cropNorm.left + minNormW, 1f)
                        cropNorm.top = (cropNorm.top + dy).coerceIn(0f, cropNorm.bottom - minNormH)
                    }
                    HANDLE_BL -> {
                        cropNorm.left = (cropNorm.left + dx).coerceIn(0f, cropNorm.right - minNormW)
                        cropNorm.bottom = (cropNorm.bottom + dy).coerceIn(cropNorm.top + minNormH, 1f)
                    }
                    HANDLE_BR -> {
                        cropNorm.right = (cropNorm.right + dx).coerceIn(cropNorm.left + minNormW, 1f)
                        cropNorm.bottom = (cropNorm.bottom + dy).coerceIn(cropNorm.top + minNormH, 1f)
                    }
                    HANDLE_LEFT -> cropNorm.left = (cropNorm.left + dx).coerceIn(0f, cropNorm.right - minNormW)
                    HANDLE_RIGHT -> cropNorm.right = (cropNorm.right + dx).coerceIn(cropNorm.left + minNormW, 1f)
                    HANDLE_TOP -> cropNorm.top = (cropNorm.top + dy).coerceIn(0f, cropNorm.bottom - minNormH)
                    HANDLE_BOTTOM -> cropNorm.bottom = (cropNorm.bottom + dy).coerceIn(cropNorm.top + minNormH, 1f)
                    HANDLE_MOVE -> {
                        val w = cropNorm.width()
                        val h = cropNorm.height()
                        val nl = (cropNorm.left + dx).coerceIn(0f, 1f - w)
                        val nt = (cropNorm.top + dy).coerceIn(0f, 1f - h)
                        cropNorm.set(nl, nt, nl + w, nt + h)
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cropHandle = HANDLE_NONE
            }
        }
        return true
    }

    private fun detectCropHandle(x: Float, y: Float, hit: Float): Int {
        val l = cropViewRect.left
        val t = cropViewRect.top
        val r = cropViewRect.right
        val b = cropViewRect.bottom
        if (hypot(x - l, y - t) <= hit) return HANDLE_TL
        if (hypot(x - r, y - t) <= hit) return HANDLE_TR
        if (hypot(x - l, y - b) <= hit) return HANDLE_BL
        if (hypot(x - r, y - b) <= hit) return HANDLE_BR
        if (abs(x - l) <= hit && y in t..b) return HANDLE_LEFT
        if (abs(x - r) <= hit && y in t..b) return HANDLE_RIGHT
        if (abs(y - t) <= hit && x in l..r) return HANDLE_TOP
        if (abs(y - b) <= hit && x in l..r) return HANDLE_BOTTOM
        if (cropViewRect.contains(x, y)) return HANDLE_MOVE
        return HANDLE_NONE
    }

    private companion object {
        const val HANDLE_NONE = 0
        const val HANDLE_TL = 1
        const val HANDLE_TR = 2
        const val HANDLE_BL = 3
        const val HANDLE_BR = 4
        const val HANDLE_LEFT = 5
        const val HANDLE_RIGHT = 6
        const val HANDLE_TOP = 7
        const val HANDLE_BOTTOM = 8
        const val HANDLE_MOVE = 9
    }
}
