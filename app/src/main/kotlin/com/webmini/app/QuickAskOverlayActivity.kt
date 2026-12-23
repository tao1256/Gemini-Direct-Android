package com.webmini.app

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.IdentityHashMap
import java.util.concurrent.Executors

/**
 * Lightweight translucent floating input pill over any foreground app / home screen
 * (zero overlay permission, zero background service).
 *
 * Supports:
 * - Instant typing (plus IME voice button on Sogou/system keyboard)
 * - Sleek 3-pill attachment menu right above the input pill: 相机 | 相册 | 文件
 * - Multi-attachment strip (up to 10 items) with rounded image thumbnails + file cards
 * - One-tap emerald @我的电脑 mount toggle
 * - Direct auto-send into Gemini on submit
 */
class QuickAskOverlayActivity : Activity() {

    private class AttachedItem(
        var uri: Uri,
        var mime: String,
        var name: String,
        var thumb: Bitmap? = null,
        var preuploadKey: Long = -1L,
    )

    private lateinit var container: View
    private lateinit var attachMenu: View
    private lateinit var attachScroll: HorizontalScrollView
    private lateinit var attachList: LinearLayout
    private lateinit var attachBtn: View
    private lateinit var input: EditText
    private lateinit var mcpBtn: View
    private lateinit var mcpIcon: ImageView
    private lateinit var sendBtn: View

    private var mountMcp = false
    private var attachMenuOpen = false
    private var submittedToMain = false
    private var initialPrewarmFired = false
    private var waitingForSystemPicker = false
    private var isOverlayForeground = false
    private var cameraShotSeq = 0
    private val attachments = mutableListOf<AttachedItem>()
    private val thumbViews = IdentityHashMap<AttachedItem, ImageView>()
    private val thumbExecutor = Executors.newFixedThreadPool(2)
    private var activeEditorDialog: android.app.Dialog? = null
    private var pendingCameraUri: Uri? = null
    private var pendingCameraFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_ask_overlay)

        mountMcp = intent?.getBooleanExtra(LocalNotifier.EXTRA_MOUNT_MCP, false) == true
        val openAttachMenuNow = intent?.getBooleanExtra(LocalNotifier.EXTRA_OPEN_ATTACH, false) == true

        val scrim = findViewById<View>(R.id.quick_overlay_scrim)
        container = findViewById(R.id.quick_overlay_container)
        attachMenu = findViewById(R.id.quick_overlay_attach_menu)
        attachScroll = findViewById(R.id.quick_overlay_attach_scroll)
        attachList = findViewById(R.id.quick_overlay_attach_list)
        attachBtn = findViewById(R.id.quick_overlay_attach)
        // Silently pre-warm embedded Mihomo core immediately, then warm headless WebView after IME settles (0 focus impact!).
        if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
            EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = false)
        }
        val prewarmDelayMs = if (openAttachMenuNow) 30L else 260L
        container.postDelayed({
            if (!isFinishing && !isDestroyed && !submittedToMain && (isOverlayForeground || waitingForSystemPicker)) {
                initialPrewarmFired = true
                WebViewPrewarmer.prewarmForQuickAsk(applicationContext)
            }
        }, prewarmDelayMs)
        val card = findViewById<View>(R.id.quick_overlay_card)
        input = findViewById(R.id.quick_overlay_input)
        input.setHorizontallyScrolling(false)
        input.maxLines = 4
        mcpBtn = findViewById(R.id.quick_overlay_mcp)
        mcpIcon = findViewById(R.id.quick_overlay_mcp_icon)
        sendBtn = findViewById(R.id.quick_overlay_send)

        scrim.setOnClickListener { dismissOverlay() }
        card.setOnClickListener { /* absorb taps */ }

        attachBtn.setOnClickListener { setAttachMenuVisible(!attachMenuOpen) }
        findViewById<View>(R.id.quick_overlay_opt_camera).setOnClickListener {
            setAttachMenuVisible(false)
            initialPrewarmFired = true
            WebViewPrewarmer.keepAlive(applicationContext)
            launchCameraCapture()
        }
        findViewById<View>(R.id.quick_overlay_opt_gallery).setOnClickListener {
            setAttachMenuVisible(false)
            initialPrewarmFired = true
            WebViewPrewarmer.keepAlive(applicationContext)
            launchGalleryPicker()
        }
        findViewById<View>(R.id.quick_overlay_opt_file).setOnClickListener {
            setAttachMenuVisible(false)
            initialPrewarmFired = true
            WebViewPrewarmer.keepAlive(applicationContext)
            launchFilePicker()
        }

        mcpBtn.setOnClickListener {
            mountMcp = !mountMcp
            renderMcpState()
            renderSendState()
        }

        sendBtn.setOnClickListener { submitToGemini() }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                renderSendState()
            }
        })

        input.setOnEditorActionListener { _, actionId, event ->
            val isSendKey = actionId == EditorInfo.IME_ACTION_SEND ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isSendKey) {
                submitToGemini()
                true
            } else {
                false
            }
        }

        renderMcpState()
        renderAttachmentState()
        renderSendState()
        animateEntrance(openKeyboard = !openAttachMenuNow)
        if (openAttachMenuNow) {
            setAttachMenuVisible(true, animate = true)
        }
    }

    override fun onStart() {
        super.onStart()
        isOverlayForeground = true
    }

    override fun onResume() {
        super.onResume()
        isOverlayForeground = true
        waitingForSystemPicker = false
        if (!submittedToMain && initialPrewarmFired) {
            // Pin prewarmed WebView alive (cancel any 10s exit/picker countdown) while overlay is open!
            WebViewPrewarmer.keepAlive(applicationContext)
            if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
                EmbeddedProxyManager.cancelIdleStop()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        isOverlayForeground = false
        if (!submittedToMain && !isChangingConfigurations && !MainActivity.isCurrentlyForeground()) {
            if (waitingForSystemPicker) {
                // User is temporarily inside system Camera/Gallery/File picker: keep warm with 5m safety cap.
                WebViewPrewarmer.armPickerSafetyTimeout()
                EmbeddedProxyManager.scheduleIdleStop(300_000L)
            } else {
                // User exited the Quick-Ask input screen (Home/Recents/Back/scrim): destroy after 10s.
                WebViewPrewarmer.scheduleReleaseAfterCancel()
                EmbeddedProxyManager.scheduleIdleStop(10_000L)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        submittedToMain = false
        mountMcp = intent.getBooleanExtra(LocalNotifier.EXTRA_MOUNT_MCP, false)
        val openAttachMenuNow = intent.getBooleanExtra(LocalNotifier.EXTRA_OPEN_ATTACH, false)
        renderMcpState()
        renderSendState()
        if (openAttachMenuNow) {
            hideKeyboard()
            setAttachMenuVisible(true, animate = true)
        } else {
            setAttachMenuVisible(false, animate = false)
            focusKeyboard()
        }
    }

    private fun setAttachMenuVisible(visible: Boolean, animate: Boolean = true) {
        attachMenuOpen = visible
        attachBtn.animate().rotation(if (visible) 45f else 0f).setDuration(150L).start()
        if (visible) {
            attachMenu.visibility = View.VISIBLE
            if (animate) {
                attachMenu.alpha = 0f
                attachMenu.translationY = 10f * resources.displayMetrics.density
                attachMenu.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(160L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                attachMenu.alpha = 1f
                attachMenu.translationY = 0f
            }
        } else {
            attachMenu.visibility = View.GONE
        }
    }

    @Suppress("DEPRECATION")
    private fun launchCameraCapture() {
        hideKeyboard()
        if (attachments.size >= MAX_ATTACHMENTS) {
            Toast.makeText(this, "最多同时添加 $MAX_ATTACHMENTS 个附件", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            waitingForSystemPicker = true
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
            return
        }
        try {
            val dir = CacheCleaner.sharedFilesDir(this)
            val photoFile = File(dir, "camera_${System.currentTimeMillis()}.jpg")
            val photoUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
            pendingCameraFile = photoFile
            pendingCameraUri = photoUri
            val cam = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                clipData = ClipData.newRawUri("camera_photo", photoUri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            waitingForSystemPicker = true
            startActivityForResult(cam, REQ_CAPTURE_CAMERA)
        } catch (_: Throwable) {
            waitingForSystemPicker = false
            runCatching { pendingCameraFile?.delete() }
            pendingCameraFile = null
            pendingCameraUri = null
            Toast.makeText(this, "无法打开相机", Toast.LENGTH_SHORT).show()
            focusKeyboard()
        }
    }

    @Suppress("DEPRECATION")
    private fun launchGalleryPicker() {
        hideKeyboard()
        val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            waitingForSystemPicker = true
            startActivityForResult(Intent.createChooser(pick, "选择图片或视频"), REQ_PICK_ATTACHMENT)
        } catch (_: Throwable) {
            val fallback = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
                type = "image/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            waitingForSystemPicker = runCatching {
                startActivityForResult(fallback, REQ_PICK_ATTACHMENT)
                true
            }.getOrDefault(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun launchFilePicker() {
        hideKeyboard()
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            waitingForSystemPicker = true
            startActivityForResult(picker, REQ_PICK_ATTACHMENT)
        } catch (_: Throwable) {
            val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            waitingForSystemPicker = runCatching {
                startActivityForResult(fallback, REQ_PICK_ATTACHMENT)
                true
            }.getOrDefault(false)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA_PERM) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchCameraCapture()
            } else {
                Toast.makeText(this, "未授予相机权限", Toast.LENGTH_SHORT).show()
                focusKeyboard()
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_PICK_ATTACHMENT -> {
                if (resultCode == RESULT_OK && data != null) {
                    val pickedUris = mutableListOf<Uri>()
                    val clip = data.clipData
                    if (clip != null && clip.itemCount > 0) {
                        for (i in 0 until clip.itemCount) {
                            clip.getItemAt(i)?.uri?.let { pickedUris.add(it) }
                        }
                    } else {
                        data.data?.let { pickedUris.add(it) }
                    }
                    addAttachments(pickedUris)
                }
                focusKeyboard()
            }
            REQ_CAPTURE_CAMERA -> {
                val camUri = pendingCameraUri
                val camFile = pendingCameraFile
                pendingCameraUri = null
                pendingCameraFile = null
                if (resultCode == RESULT_OK && camUri != null && camFile != null && camFile.length() > 0L) {
                    cameraShotSeq++
                    val label = if (cameraShotSeq == 1) "相机照片.jpg" else "相机照片_$cameraShotSeq.jpg"
                    if (attachments.size < MAX_ATTACHMENTS) {
                        val item = AttachedItem(camUri, "image/jpeg", label)
                        attachments.add(item)
                        startBackgroundPreupload(item)
                        renderAttachmentState()
                        renderSendState()
                        loadThumbnailAsync(item)
                    }
                } else {
                    runCatching { camFile?.delete() }
                }
                focusKeyboard()
            }
        }
    }

    private fun isImageItem(item: AttachedItem): Boolean {
        if (item.mime.startsWith("image/", ignoreCase = true)) return true
        val lower = item.name.lowercase()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
            lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif")
    }

    private fun addAttachments(uris: List<Uri>) {
        val newlyAdded = mutableListOf<AttachedItem>()
        for (uri in uris) {
            if (attachments.size >= MAX_ATTACHMENTS) {
                Toast.makeText(this, "最多同时添加 $MAX_ATTACHMENTS 个附件", Toast.LENGTH_SHORT).show()
                break
            }
            if (attachments.any { it.uri == uri }) continue
            val mime = contentResolver.getType(uri) ?: "*/*"
            val name = resolveDisplayName(uri)
            val item = AttachedItem(uri, mime, name)
            attachments.add(item)
            newlyAdded.add(item)
        }
        if (newlyAdded.isNotEmpty()) {
            WebViewPrewarmer.keepAlive(applicationContext)
            for (item in newlyAdded) {
                startBackgroundPreupload(item)
            }
            renderAttachmentState()
            renderSendState()
            for (item in newlyAdded) {
                if (isImageItem(item)) loadThumbnailAsync(item)
            }
        }
    }

    private fun startBackgroundPreupload(item: AttachedItem) {
        if (item.preuploadKey > 0L) {
            WebViewPrewarmer.cancelPreupload(item.preuploadKey)
            item.preuploadKey = -1L
        }
        // Skip background pre-upload for videos (they may need multi-second hardware 1080p transcoding
        // and stream directly via native FileChooser when >20MB; never block fast photo pre-uploads!).
        if (VideoCompressor.isCandidateVideo(item.mime, item.name)) return
        item.preuploadKey = WebViewPrewarmer.enqueuePreupload(
            context = applicationContext,
            uri = item.uri,
            mime = item.mime,
            displayName = item.name,
        )
    }

    private fun cancelBackgroundPreupload(item: AttachedItem) {
        val key = item.preuploadKey
        item.preuploadKey = -1L
        if (key > 0L) {
            WebViewPrewarmer.cancelPreupload(key)
        }
    }

    /** Decodes a memory-safe ~180px EXIF-oriented thumbnail on a bounded worker pool; UI state updated strictly on main thread. */
    private fun loadThumbnailAsync(item: AttachedItem) {
        val reqUri = item.uri
        try {
            thumbExecutor.execute {
                val bmp = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val src = ImageDecoder.createSource(contentResolver, reqUri)
                        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                            val w = info.size.width.coerceAtLeast(1)
                            val h = info.size.height.coerceAtLeast(1)
                            val scale = THUMB_DECODE_PX.toFloat() / minOf(w, h).toFloat()
                            if (scale < 1f) {
                                decoder.setTargetSize(
                                    (w * scale).toInt().coerceAtLeast(1),
                                    (h * scale).toInt().coerceAtLeast(1),
                                )
                            }
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        }
                    } else {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        contentResolver.openInputStream(reqUri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        var sample = 1
                        val minSide = minOf(bounds.outWidth, bounds.outHeight)
                        while (minSide / (sample * 2) >= THUMB_DECODE_PX) sample *= 2
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        contentResolver.openInputStream(reqUri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    }
                } catch (_: Throwable) {
                    null
                }
                if (bmp != null) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed || !attachments.contains(item) || item.uri != reqUri) {
                            if (!bmp.isRecycled) bmp.recycle()
                            return@runOnUiThread
                        }
                        val targetIv = thumbViews[item]
                        val old = item.thumb
                        item.thumb = bmp
                        if (targetIv != null) {
                            targetIv.setPadding(0, 0, 0, 0)
                            targetIv.scaleType = ImageView.ScaleType.CENTER_CROP
                            targetIv.setImageBitmap(bmp)
                        } else {
                            renderAttachmentState()
                        }
                        if (old != null && old !== bmp && !old.isRecycled) old.recycle()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "已选附件"
    }

    private fun removeAttachment(target: AttachedItem) {
        cancelBackgroundPreupload(target)
        val oldThumb = target.thumb
        target.thumb = null
        attachments.remove(target)
        renderAttachmentState()
        renderSendState()
        if (oldThumb != null && !oldThumb.isRecycled) oldThumb.recycle()
    }

    private fun renderAttachmentState() {
        thumbViews.clear()
        attachList.removeAllViews()
        if (attachments.isEmpty()) {
            attachScroll.visibility = View.GONE
            return
        }
        attachScroll.visibility = View.VISIBLE
        val d = resources.displayMetrics.density
        val textColor = ContextCompat.getColor(this, R.color.quick_overlay_text)
        val hintColor = ContextCompat.getColor(this, R.color.quick_bar_hint)
        val thumbSize = (58 * d).toInt()
        val thumbRadius = 14f * d

        attachments.forEachIndexed { index, item ->
            if (isImageItem(item)) {
                val card = FrameLayout(this).apply {
                    setBackgroundResource(R.drawable.bg_quick_overlay_card)
                    elevation = 6f * d
                    isClickable = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, thumbRadius)
                        }
                    }
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                        if (index > 0) marginStart = (8 * d).toInt()
                    }
                }

                val iv = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    val currentThumb = item.thumb
                    if (currentThumb != null && !currentThumb.isRecycled) {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(currentThumb)
                    } else {
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt())
                        setImageResource(R.drawable.ic_opt_gallery)
                    }
                    setOnClickListener {
                        hideKeyboard()
                        // User tapped thumbnail to view/modify: immediately cancel any in-flight or
                        // already-uploaded copy inside the prewarmed Gemini composer!
                        cancelBackgroundPreupload(item)
                        activeEditorDialog?.dismiss()
                        lateinit var openedDialog: Dialog
                        openedDialog = QuickImageEditorDialog.show(
                            activity = this@QuickAskOverlayActivity,
                            sourceUri = item.uri,
                            onSaved = { newUri, newThumb ->
                                if (activeEditorDialog === openedDialog) activeEditorDialog = null
                                if (!attachments.contains(item)) {
                                    if (!newThumb.isRecycled) newThumb.recycle()
                                    return@show
                                }
                                val oldThumb = item.thumb
                                item.uri = newUri
                                item.mime = "image/jpeg"
                                item.thumb = newThumb
                                startBackgroundPreupload(item)
                                renderAttachmentState()
                                if (oldThumb != null && oldThumb !== newThumb && !oldThumb.isRecycled) oldThumb.recycle()
                                focusKeyboard()
                            },
                            onDeleted = {
                                if (activeEditorDialog === openedDialog) activeEditorDialog = null
                                removeAttachment(item)
                                focusKeyboard()
                            },
                            onDismissed = {
                                if (activeEditorDialog === openedDialog) activeEditorDialog = null
                            },
                            onCancelledWithoutSave = {
                                if (!isFinishing && !isDestroyed && !submittedToMain && attachments.contains(item) && item.preuploadKey <= 0L) {
                                    startBackgroundPreupload(item)
                                }
                            },
                        )
                        activeEditorDialog = openedDialog
                    }
                }
                thumbViews[item] = iv

                val badgeBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xB810141E.toInt())
                }
                val removeBadge = TextView(this).apply {
                    text = "×"
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = badgeBg
                    layoutParams = FrameLayout.LayoutParams((19 * d).toInt(), (19 * d).toInt()).apply {
                        gravity = Gravity.TOP or Gravity.END
                        topMargin = (4 * d).toInt()
                        marginEnd = (4 * d).toInt()
                    }
                    setOnClickListener {
                        removeAttachment(item)
                    }
                }

                card.addView(iv)
                card.addView(removeBadge)
                attachList.addView(card)
            } else {
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.bg_quick_overlay_card)
                    elevation = 6f * d
                    setPadding((11 * d).toInt(), 0, (7 * d).toInt(), 0)
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        thumbSize,
                    ).apply {
                        if (index > 0) marginStart = (8 * d).toInt()
                    }
                }

                val iconView = ImageView(this).apply {
                    setImageResource(R.drawable.ic_opt_file)
                    layoutParams = LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt()).apply {
                        marginEnd = (7 * d).toInt()
                    }
                }

                val nameView = TextView(this).apply {
                    text = item.name
                    textSize = 13f
                    setTextColor(textColor)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    maxWidth = (130 * d).toInt()
                }

                val removeBtn = TextView(this).apply {
                    text = "×"
                    textSize = 16f
                    setTextColor(hintColor)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams((24 * d).toInt(), (24 * d).toInt()).apply {
                        marginStart = (4 * d).toInt()
                    }
                    setOnClickListener {
                        removeAttachment(item)
                    }
                }

                chip.addView(iconView)
                chip.addView(nameView)
                chip.addView(removeBtn)
                attachList.addView(chip)
            }
        }

        // One-tap "再拍一张" tile right at the end of the strip (while under the 10-file Gemini limit)
        if (attachments.size < MAX_ATTACHMENTS) {
            val addCamTile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_quick_overlay_card)
                elevation = 6f * d
                isClickable = true
                contentDescription = "再拍一张"
                layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                    marginStart = (8 * d).toInt()
                }
                setOnClickListener {
                    setAttachMenuVisible(false)
                    launchCameraCapture()
                }
            }
            val camIcon = ImageView(this).apply {
                setImageResource(R.drawable.ic_opt_camera)
                layoutParams = LinearLayout.LayoutParams((19 * d).toInt(), (19 * d).toInt())
            }
            val camLabel = TextView(this).apply {
                text = "再拍"
                textSize = 11f
                setTextColor(hintColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = (2 * d).toInt()
                }
            }
            addCamTile.addView(camIcon)
            addCamTile.addView(camLabel)
            attachList.addView(addCamTile)
        }

        attachScroll.post {
            attachScroll.fullScroll(View.FOCUS_RIGHT)
        }
    }

    private fun renderMcpState() {
        if (mountMcp) {
            mcpBtn.setBackgroundResource(R.drawable.bg_quick_overlay_mcp_active)
            mcpIcon.setImageResource(R.drawable.ic_laptop_mcp_active)
            input.hint = getString(R.string.quick_bar_mcp_input_hint_fmt, getMcpConnectorName())
        } else {
            mcpBtn.setBackgroundResource(R.drawable.bg_quick_bar_mcp)
            mcpIcon.setImageResource(R.drawable.ic_laptop_mcp)
            input.setHint(R.string.quick_bar_pill_placeholder)
        }
    }

    private fun renderSendState() {
        val ready = !input.text.isNullOrBlank() || mountMcp || attachments.isNotEmpty()
        sendBtn.alpha = if (ready) 1f else 0.45f
    }

    private fun animateEntrance(openKeyboard: Boolean) {
        val dy = 16f * resources.displayMetrics.density
        container.alpha = 0f
        container.translationY = dy
        container.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(170L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        if (openKeyboard) focusKeyboard()
    }

    private fun focusKeyboard() {
        input.requestFocus()
        input.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        }, 70L)
    }

    private fun submitToGemini() {
        // Hard single-shot guard: prevents double-tap or IME sending both IME_ACTION_SEND & KEYCODE_ENTER
        // from dispatching two back-to-back ACTION_QUICK_ASK intents and creating duplicate Gemini chats!
        if (submittedToMain || isFinishing || isDestroyed) return
        val text = input.text?.toString()?.trim().orEmpty()
        val hasFiles = attachments.isNotEmpty()
        if (text.isEmpty() && !hasFiles && !mountMcp) return
        submittedToMain = true
        sendBtn.isEnabled = false
        // ALWAYS reconcile with WebViewPrewarmer even when attachments is empty (e.g. user added
        // photos then deleted them all before sending text-only — guarantees zero leaked old photos!).
        val preuploadedKeys = WebViewPrewarmer.reconcileForSubmit(
            applicationContext,
            attachments.map { it.preuploadKey },
        )
        val remaining = attachments.filter { it.preuploadKey !in preuploadedKeys }
        hideKeyboard()
        val submitId = "${System.currentTimeMillis()}_${System.nanoTime()}"
        val launch = Intent(this, MainActivity::class.java).apply {
            action = LocalNotifier.ACTION_QUICK_ASK
            putExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN, getOrCreateInternalIntentToken())
            putExtra(LocalNotifier.EXTRA_SUBMIT_ID, submitId)
            putExtra(LocalNotifier.EXTRA_DIRECT_PROMPT, text)
            putExtra(LocalNotifier.EXTRA_MOUNT_MCP, mountMcp)
            putExtra(LocalNotifier.EXTRA_AUTO_FOCUS, text.isEmpty() && !hasFiles)
            putExtra(LocalNotifier.EXTRA_AUTO_SEND, text.isNotEmpty())
            if (preuploadedKeys.isNotEmpty()) {
                putExtra(LocalNotifier.EXTRA_PREUPLOADED_COUNT, preuploadedKeys.size)
                putParcelableArrayListExtra(
                    LocalNotifier.EXTRA_FALLBACK_ALL_ATTACH_URIS,
                    ArrayList(attachments.map { it.uri }),
                )
                attachments.forEach { item ->
                    runCatching {
                        this@QuickAskOverlayActivity.grantUriPermission(
                            this@QuickAskOverlayActivity.packageName,
                            item.uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                }
            }
            if (remaining.isNotEmpty()) {
                val first = remaining[0]
                val clip = ClipData.newRawUri("attachments", first.uri)
                for (i in 1 until remaining.size) {
                    clip.addItem(ClipData.Item(remaining[i].uri))
                }
                clipData = clip
                type = if (remaining.size == 1) first.mime else "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(launch)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        finish()
    }

    private fun dismissOverlay() {
        hideKeyboard()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(input.windowToken, 0)
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        if (!submittedToMain && !MainActivity.isCurrentlyForeground()) {
            // Unconditionally schedule idle stop & release prewarmed WebView so Back/Home cancel leaves 0 drain.
            WebViewPrewarmer.cancelAllPreuploads()
            WebViewPrewarmer.scheduleReleaseAfterCancel()
            EmbeddedProxyManager.scheduleIdleStop(10_000L)
        }
        runCatching { activeEditorDialog?.dismiss() }
        activeEditorDialog = null
        thumbExecutor.shutdownNow()
        thumbViews.clear()
        if (::attachList.isInitialized) attachList.removeAllViews()
        for (item in attachments) {
            val b = item.thumb
            item.thumb = null
            if (b != null && !b.isRecycled) b.recycle()
        }
        attachments.clear()
        pendingCameraFile?.let { f ->
            if (f.exists() && f.length() == 0L) runCatching { f.delete() }
        }
        pendingCameraFile = null
        pendingCameraUri = null
        super.onDestroy()
    }

    private companion object {
        const val REQ_PICK_ATTACHMENT = 2301
        const val REQ_CAPTURE_CAMERA = 2302
        const val REQ_CAMERA_PERM = 2303
        const val MAX_ATTACHMENTS = 10
        const val THUMB_DECODE_PX = 180
    }
}
