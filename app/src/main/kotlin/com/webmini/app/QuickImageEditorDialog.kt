package com.webmini.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * Full-screen minimalist dark preview & quick-editor dialog launched when tapping an image thumbnail:
 * - Pinch-zoom & pan preview
 * - 4-corner Crop
 * - 90 deg Rotate
 * - Red-pen freehand markup + Undo
 * - Delete
 */
internal object QuickImageEditorDialog {

    private const val MAX_DECODE_PX = 2048

    fun show(
        activity: Activity,
        sourceUri: Uri,
        onSaved: (newUri: Uri, newThumb: Bitmap) -> Unit,
        onDeleted: () -> Unit,
        onDismissed: () -> Unit = {},
        onCancelledWithoutSave: () -> Unit = {},
    ): Dialog {
        val d = activity.resources.displayMetrics.density
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0xF507090F.toInt()))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            statusBarColor = 0xFF07090F.toInt()
            navigationBarColor = 0xFF07090F.toInt()
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xF507090F.toInt())
            fitsSystemWindows = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // Top Bar: Cancel | Mode Title | Done
        val topBar = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (56 * d).toInt(),
            )
            setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
        }

        val cancelBtn = makeTopTextButton(activity, "取消", 0xFFD0D6E4.toInt(), null, d).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                (36 * d).toInt(),
                Gravity.START or Gravity.CENTER_VERTICAL,
            )
        }

        val titleView = TextView(activity).apply {
            text = "图片预览"
            textSize = 15.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }

        val doneBg = GradientDrawable().apply {
            cornerRadius = 999f * d
            setColor(0xFF3B82F6.toInt())
        }
        val doneBtn = makeTopTextButton(activity, "完成", Color.WHITE, doneBg, d).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (34 * d).toInt(),
            )
        }

        // Standard iOS/WeChat placement: Undo arrow lives in the top bar right beside Done,
        // keeping the bottom 4-tab dock symmetrical and rock-steady with zero layout shifting!
        val undoBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x26FFFFFF)
        }
        val undoBtn = FrameLayout(activity).apply {
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = "撤销"
            background = undoBg
            layoutParams = LinearLayout.LayoutParams((34 * d).toInt(), (34 * d).toInt()).apply {
                marginEnd = (8 * d).toInt()
            }
            addView(
                ImageView(activity).apply {
                    setImageResource(R.drawable.ic_editor_undo)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = FrameLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt(), Gravity.CENTER)
                },
            )
        }

        val topRightGroup = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL,
            )
            addView(undoBtn)
            addView(doneBtn)
        }

        topBar.addView(cancelBtn)
        topBar.addView(titleView)
        topBar.addView(topRightGroup)

        // Center Canvas + Loading Spinner
        val centerFrame = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val editorView = QuickImageEditorView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        val spinner = ProgressBar(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                (36 * d).toInt(),
                (36 * d).toInt(),
                Gravity.CENTER,
            )
        }
        centerFrame.addView(editorView)
        centerFrame.addView(spinner)

        // Bottom Toolbar: Crop | Red Pen | Undo | Rotate | Delete
        val bottomWrap = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (18 * d).toInt())
        }

        val dockBg = GradientDrawable().apply {
            cornerRadius = 24f * d
            setColor(0xE6151924.toInt())
            setStroke((1f * d).toInt(), 0x26FFFFFF)
        }
        val bottomDock = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = dockBg
            setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (52 * d).toInt(),
            )
        }

        val cropBtn = makeToolPill(activity, "裁剪", d)
        val drawBtn = makeToolPill(activity, "红笔", d)
        val rotateBtn = makeToolPill(activity, "旋转", d)
        val deleteBtn = makeToolPill(activity, "删除", d).apply { setTextColor(0xFFFF6B6B.toInt()) }

        bottomDock.addView(cropBtn)
        bottomDock.addView(drawBtn)
        bottomDock.addView(rotateBtn)
        bottomDock.addView(deleteBtn)
        bottomWrap.addView(bottomDock)

        root.addView(topBar)
        root.addView(centerFrame)
        root.addView(bottomWrap)
        dialog.setContentView(root)

        fun refreshToolbarUi() {
            val m = editorView.mode
            titleView.text = when (m) {
                QuickImageEditorView.Mode.VIEW -> "双指缩放查看"
                QuickImageEditorView.Mode.CROP -> "拖动白框裁剪"
                QuickImageEditorView.Mode.DRAW -> "手指红笔圈画"
            }
            styleToolActive(cropBtn, m == QuickImageEditorView.Mode.CROP, 0xFF3B82F6.toInt(), d)
            styleToolActive(drawBtn, m == QuickImageEditorView.Mode.DRAW, 0xFFEF4444.toInt(), d)
            undoBtn.visibility = if (editorView.canUndoStroke()) View.VISIBLE else View.GONE
            doneBtn.text = if (m == QuickImageEditorView.Mode.CROP) "应用裁剪" else "完成"
        }

        editorView.onStateChanged = { refreshToolbarUi() }

        cropBtn.setOnClickListener {
            editorView.mode = if (editorView.mode == QuickImageEditorView.Mode.CROP) {
                QuickImageEditorView.Mode.VIEW
            } else {
                QuickImageEditorView.Mode.CROP
            }
            refreshToolbarUi()
        }

        drawBtn.setOnClickListener {
            editorView.mode = if (editorView.mode == QuickImageEditorView.Mode.DRAW) {
                QuickImageEditorView.Mode.VIEW
            } else {
                QuickImageEditorView.Mode.DRAW
            }
            refreshToolbarUi()
        }

        undoBtn.setOnClickListener {
            editorView.undoLastStroke()
            refreshToolbarUi()
        }

        rotateBtn.setOnClickListener {
            editorView.rotate90Clockwise()
            refreshToolbarUi()
        }

        var closedBySaveOrDelete = false

        deleteBtn.setOnClickListener {
            closedBySaveOrDelete = true
            dialog.dismiss()
            onDeleted()
        }

        dialog.setOnDismissListener {
            editorView.releaseBitmap()
            onDismissed()
            if (!closedBySaveOrDelete) {
                onCancelledWithoutSave()
            }
        }

        cancelBtn.setOnClickListener { dialog.dismiss() }

        doneBtn.setOnClickListener {
            if (editorView.mode == QuickImageEditorView.Mode.CROP) {
                editorView.commitActiveCrop()
                refreshToolbarUi()
                return@setOnClickListener
            }
            if (!editorView.hasUnsavedChanges()) {
                dialog.dismiss()
                return@setOnClickListener
            }
            val finalBmp = editorView.exportFinalBitmap()
            if (finalBmp == null) {
                dialog.dismiss()
                return@setOnClickListener
            }
            doneBtn.isEnabled = false
            cancelBtn.isEnabled = false
            deleteBtn.isEnabled = false
            editorView.isEnabled = false
            dialog.setCancelable(false)
            spinner.visibility = View.VISIBLE
            thread(name = "save-edited-img") {
                var outFile: File? = null
                val saved = try {
                    val outDir = CacheCleaner.sharedFilesDir(activity)
                    val targetFile = File(outDir, "edited_${System.currentTimeMillis()}.jpg")
                    outFile = targetFile
                    val compressed = FileOutputStream(targetFile).use { fos ->
                        finalBmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                    }
                    if (!compressed || !targetFile.exists() || targetFile.length() == 0L) {
                        runCatching { targetFile.delete() }
                        if (!finalBmp.isRecycled) finalBmp.recycle()
                        null
                    } else {
                        val newUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", targetFile)
                        val thumbScale = 180f / minOf(finalBmp.width, finalBmp.height).coerceAtLeast(1)
                        val thumb = if (thumbScale < 1f) {
                            Bitmap.createScaledBitmap(
                                finalBmp,
                                (finalBmp.width * thumbScale).toInt().coerceAtLeast(1),
                                (finalBmp.height * thumbScale).toInt().coerceAtLeast(1),
                                true,
                            ).also { scaled ->
                                if (scaled !== finalBmp && !finalBmp.isRecycled) finalBmp.recycle()
                            }
                        } else {
                            finalBmp
                        }
                        newUri to thumb
                    }
                } catch (_: Throwable) {
                    runCatching { outFile?.delete() }
                    if (!finalBmp.isRecycled) finalBmp.recycle()
                    null
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) {
                        if (saved != null && !saved.second.isRecycled) saved.second.recycle()
                        return@runOnUiThread
                    }
                    if (saved != null) {
                        closedBySaveOrDelete = true
                        dialog.dismiss()
                        onSaved(saved.first, saved.second)
                    } else {
                        dialog.dismiss()
                        Toast.makeText(activity, "保存图片失败", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        refreshToolbarUi()
        dialog.show()

        // Decode full-res image off UI thread (EXIF-oriented, capped at 2048px)
        thread(name = "decode-preview-img") {
            val bmp = decodeEditableBitmap(activity, sourceUri)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) {
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    return@runOnUiThread
                }
                spinner.visibility = View.GONE
                if (bmp != null) {
                    editorView.setImageBitmap(bmp)
                } else {
                    Toast.makeText(activity, "无法加载图片预览", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
        }
        return dialog
    }

    private fun decodeEditableBitmap(activity: Activity, uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val src = ImageDecoder.createSource(activity.contentResolver, uri)
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                val maxSide = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
                if (maxSide > MAX_DECODE_PX) {
                    val scale = MAX_DECODE_PX.toFloat() / maxSide.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxSide / (sample * 2) >= MAX_DECODE_PX) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
    } catch (_: Throwable) {
        null
    }

    private fun makeTopTextButton(
        activity: Activity,
        label: String,
        textColor: Int,
        bg: GradientDrawable?,
        d: Float,
    ): TextView = TextView(activity).apply {
        text = label
        textSize = 14f
        setTextColor(textColor)
        gravity = Gravity.CENTER
        background = bg
        setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
        isClickable = true
        isFocusable = true
    }

    private fun makeToolPill(activity: Activity, label: String, d: Float): TextView = TextView(activity).apply {
        text = label
        textSize = 13.5f
        setTextColor(0xFFE5EAF5.toInt())
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(0, (38 * d).toInt(), 1f).apply {
            marginStart = (3 * d).toInt()
            marginEnd = (3 * d).toInt()
        }
    }

    private fun styleToolActive(btn: TextView, active: Boolean, color: Int, d: Float) {
        if (active) {
            btn.background = GradientDrawable().apply {
                cornerRadius = 999f * d
                setColor(color)
            }
            btn.setTextColor(Color.WHITE)
        } else {
            btn.background = null
            btn.setTextColor(0xFFE5EAF5.toInt())
        }
    }
}
