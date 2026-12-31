package com.webmini.app

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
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
import android.widget.ScrollView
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
        var originalBytes: Long = 0L,
        var finalBytes: Long = 0L,
        var overLimit: Boolean = false,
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
    private lateinit var modeSwitch: View
    private lateinit var modeChatTab: TextView
    private lateinit var modeTaskTab: TextView
    private lateinit var modelChip: View
    private lateinit var modelChipText: TextView
    private lateinit var modelChipArrow: TextView
    private lateinit var modelMenu: View
    private lateinit var modelMenuScroll: ScrollView
    private lateinit var modelList: LinearLayout
    private lateinit var thinkingSection: View
    private lateinit var thinkingRow: LinearLayout

    private val autoHideModelMenuRunnable = Runnable {
        if (!isFinishing && !isDestroyed) setModelMenuVisible(false)
    }

    private var modelCatalogLoadTimedOut = false
    private val modelCatalogLoadTimeoutRunnable = Runnable {
        if (!isFinishing && !isDestroyed && modelCatalog.forMode(selectedMode).models.isEmpty()) {
            modelCatalogLoadTimedOut = true
            if (modelMenuOpen) renderModelMenuContents()
        }
    }

    private var mountMcp = false
    private var attachMenuOpen = false
    private var modelMenuOpen = false
    private var modelCatalog = ModelCatalog()
    private var selectedMode = ModelCatalog.MODE_CHAT
    private var selectedModel = ""
    private var selectedThinking = ""
    private var userModifiedMode = false
    private var userModifiedModelOrThinking = false
    private var submittedToMain = false
    private var waitingForStagingBeforeSubmit = false
    private var activeOverLimitDialog: android.app.AlertDialog? = null
    private var initialPrewarmFired = false
    private var waitingForSystemPicker = false
    private var isOverlayForeground = false
    private var cameraShotSeq = 0
    private var videoShotSeq = 0
    private var pendingCameraPermForVideo = false
    private val attachments = mutableListOf<AttachedItem>()
    private val thumbViews = IdentityHashMap<AttachedItem, ImageView>()
    private val thumbExecutor = Executors.newFixedThreadPool(2)
    private var activeEditorDialog: android.app.Dialog? = null
    private var activeVideoPreviewHandle: QuickVideoPreviewDialog.PreviewHandle? = null
    private var pendingCameraUri: Uri? = null
    private var pendingCameraFile: File? = null
    private var pendingVideoUri: Uri? = null
    private var pendingVideoFile: File? = null

    private val modelCatalogListener: (ModelCatalog) -> Unit = { updated ->
        if (!isFinishing && !isDestroyed) {
            modelCatalog = updated
            if (!updated.hasTaskMode) {
                selectedMode = ModelCatalog.MODE_CHAT
                userModifiedMode = false
            } else if (!userModifiedMode) {
                selectedMode = updated.currentMode
            }
            val bucket = modelCatalog.forMode(selectedMode)
            if (!userModifiedModelOrThinking) {
                selectedModel = resolveEffectiveModel(bucket, preferred = "")
                selectedThinking = resolveEffectiveThinking(bucket, preferred = "")
            } else {
                if (selectedModel.isEmpty()) selectedModel = resolveEffectiveModel(bucket, preferred = "")
                selectedThinking = if (bucket.hasThinkingMenu || bucket.thinkingLevels.isNotEmpty()) {
                    resolveEffectiveThinking(bucket, preferred = selectedThinking)
                } else {
                    ""
                }
            }
            if (bucket.models.isNotEmpty()) {
                if (::modelMenu.isInitialized) modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
                modelCatalogLoadTimedOut = false
            }
            renderModeSwitch()
            renderModelChip()
            renderMcpState()
            if (modelMenuOpen) renderModelMenuContents()
        }
    }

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
        modeSwitch = findViewById(R.id.quick_overlay_mode_switch)
        modeChatTab = findViewById(R.id.quick_overlay_mode_chat)
        modeTaskTab = findViewById(R.id.quick_overlay_mode_task)
        modelChip = findViewById(R.id.quick_overlay_model_chip)
        modelChipText = findViewById(R.id.quick_overlay_model_chip_text)
        modelChipArrow = findViewById(R.id.quick_overlay_model_chip_arrow)
        modelMenu = findViewById(R.id.quick_overlay_model_menu)
        modelMenuScroll = findViewById(R.id.quick_overlay_model_menu_scroll)
        modelList = findViewById(R.id.quick_overlay_model_list)
        thinkingSection = findViewById(R.id.quick_overlay_thinking_section)
        thinkingRow = findViewById(R.id.quick_overlay_thinking_row)

        modelCatalog = ModelCatalogStore.load(this)
        selectedMode = if (modelCatalog.hasTaskMode) modelCatalog.currentMode else ModelCatalog.MODE_CHAT
        val initBucket = modelCatalog.forMode(selectedMode)
        selectedModel = resolveEffectiveModel(initBucket, preferred = "")
        selectedThinking = resolveEffectiveThinking(initBucket, preferred = "")

        if (savedInstanceState != null) {
            restoreOverlayInstanceState(savedInstanceState)
        }

        modeChatTab.setOnClickListener { switchModeTo(ModelCatalog.MODE_CHAT) }
        modeTaskTab.setOnClickListener { switchModeTo(ModelCatalog.MODE_TASK) }

        scrim.setOnClickListener { dismissOverlay() }
        card.setOnClickListener { /* absorb taps */ }
        modelMenu.setOnClickListener { /* absorb taps */ }

        modelChip.setOnClickListener {
            if (attachMenuOpen) setAttachMenuVisible(false, animate = false)
            setModelMenuVisible(!modelMenuOpen)
        }

        attachBtn.setOnClickListener {
            if (modelMenuOpen) setModelMenuVisible(false, animate = false)
            setAttachMenuVisible(!attachMenuOpen)
        }
        findViewById<View>(R.id.quick_overlay_opt_camera).apply {
            setOnClickListener {
                setAttachMenuVisible(false)
                initialPrewarmFired = true
                WebViewPrewarmer.keepAlive(applicationContext)
                launchCameraCapture()
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                setAttachMenuVisible(false)
                initialPrewarmFired = true
                WebViewPrewarmer.keepAlive(applicationContext)
                launchVideoCapture()
                true
            }
        }
        findViewById<View>(R.id.quick_overlay_opt_video).setOnClickListener {
            setAttachMenuVisible(false)
            initialPrewarmFired = true
            WebViewPrewarmer.keepAlive(applicationContext)
            launchVideoCapture()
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
        renderModeSwitch()
        renderModelChip()
        renderAttachmentState()
        renderSendState()
        if (savedInstanceState == null) {
            animateEntrance(openKeyboard = !openAttachMenuNow)
            if (openAttachMenuNow) {
                setAttachMenuVisible(true, animate = true)
            }
        } else {
            for (item in attachments) {
                startBackgroundPreupload(item)
                if ((isImageItem(item) || isVideoItem(item)) && item.thumb == null) loadThumbnailAsync(item)
            }
            if (!waitingForSystemPicker) focusKeyboard()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_MOUNT_MCP, mountMcp)
        outState.putString(STATE_SELECTED_MODE, selectedMode)
        outState.putString(STATE_SELECTED_MODEL, selectedModel)
        outState.putString(STATE_SELECTED_THINKING, selectedThinking)
        outState.putBoolean(STATE_USER_MOD_MODE, userModifiedMode)
        outState.putBoolean(STATE_USER_MOD_MODEL, userModifiedModelOrThinking)
        outState.putBoolean(STATE_WAITING_PICKER, waitingForSystemPicker)
        outState.putBoolean(STATE_INITIAL_PREWARM, initialPrewarmFired)
        outState.putInt(STATE_CAMERA_SEQ, cameraShotSeq)
        outState.putInt(STATE_VIDEO_SEQ, videoShotSeq)
        outState.putBoolean(STATE_PERM_FOR_VIDEO, pendingCameraPermForVideo)
        pendingCameraUri?.let { outState.putString(STATE_PENDING_CAM_URI, it.toString()) }
        pendingCameraFile?.let { outState.putString(STATE_PENDING_CAM_FILE, it.absolutePath) }
        pendingVideoUri?.let { outState.putString(STATE_PENDING_VID_URI, it.toString()) }
        pendingVideoFile?.let { outState.putString(STATE_PENDING_VID_FILE, it.absolutePath) }
        outState.putStringArrayList(STATE_ATTACH_URIS, ArrayList(attachments.map { it.uri.toString() }))
        outState.putStringArrayList(STATE_ATTACH_MIMES, ArrayList(attachments.map { it.mime }))
        outState.putStringArrayList(STATE_ATTACH_NAMES, ArrayList(attachments.map { it.name }))
        outState.putLongArray(STATE_ATTACH_KEYS, attachments.map { it.preuploadKey }.toLongArray())
    }

    private fun restoreOverlayInstanceState(state: Bundle) {
        mountMcp = state.getBoolean(STATE_MOUNT_MCP, mountMcp)
        userModifiedMode = state.getBoolean(STATE_USER_MOD_MODE, false)
        userModifiedModelOrThinking = state.getBoolean(STATE_USER_MOD_MODEL, false)
        waitingForSystemPicker = state.getBoolean(STATE_WAITING_PICKER, false)
        initialPrewarmFired = state.getBoolean(STATE_INITIAL_PREWARM, false)
        cameraShotSeq = state.getInt(STATE_CAMERA_SEQ, 0)
        videoShotSeq = state.getInt(STATE_VIDEO_SEQ, 0)
        pendingCameraPermForVideo = state.getBoolean(STATE_PERM_FOR_VIDEO, false)
        state.getString(STATE_SELECTED_MODE)?.let { savedMode ->
            if (modelCatalog.hasTaskMode || savedMode == ModelCatalog.MODE_CHAT) {
                selectedMode = ModelCatalogStore.sanitizeMode(savedMode).ifEmpty { ModelCatalog.MODE_CHAT }
            }
        }
        state.getString(STATE_SELECTED_MODEL)?.takeIf { it.isNotEmpty() }?.let { selectedModel = it }
        state.getString(STATE_SELECTED_THINKING)?.let { selectedThinking = it }
        state.getString(STATE_PENDING_CAM_URI)?.takeIf { it.isNotEmpty() }?.let {
            pendingCameraUri = runCatching { Uri.parse(it) }.getOrNull()
        }
        state.getString(STATE_PENDING_CAM_FILE)?.takeIf { it.isNotEmpty() }?.let {
            pendingCameraFile = File(it)
        }
        state.getString(STATE_PENDING_VID_URI)?.takeIf { it.isNotEmpty() }?.let {
            pendingVideoUri = runCatching { Uri.parse(it) }.getOrNull()
        }
        state.getString(STATE_PENDING_VID_FILE)?.takeIf { it.isNotEmpty() }?.let {
            pendingVideoFile = File(it)
        }
        val uris = state.getStringArrayList(STATE_ATTACH_URIS).orEmpty()
        val mimes = state.getStringArrayList(STATE_ATTACH_MIMES).orEmpty()
        val names = state.getStringArrayList(STATE_ATTACH_NAMES).orEmpty()
        attachments.clear()
        for (i in uris.indices) {
            val uri = runCatching { Uri.parse(uris[i]) }.getOrNull() ?: continue
            val mime = mimes.getOrNull(i) ?: "*/*"
            val name = names.getOrNull(i) ?: "已选附件"
            attachments.add(AttachedItem(uri, mime, name, thumb = null, preuploadKey = -1L))
        }
    }

    override fun onStart() {
        super.onStart()
        isOverlayForeground = true
        isCurrentlyForeground = true
        ModelCatalogStore.addListener(modelCatalogListener)
        val latest = ModelCatalogStore.load(this)
        modelCatalog = latest
        if (!latest.hasTaskMode) {
            selectedMode = ModelCatalog.MODE_CHAT
            userModifiedMode = false
        } else if (!userModifiedMode) {
            selectedMode = latest.currentMode
        }
        val bucket = latest.forMode(selectedMode)
        if (!userModifiedModelOrThinking) {
            selectedModel = resolveEffectiveModel(bucket, preferred = "")
            selectedThinking = resolveEffectiveThinking(bucket, preferred = "")
        } else if (!bucket.hasThinkingMenu && bucket.thinkingLevels.isEmpty()) {
            selectedThinking = ""
        }
        renderModeSwitch()
        renderModelChip()
        renderMcpState()
        if (modelMenuOpen && modelCatalog.forMode(selectedMode).models.isEmpty()) {
            if (!isSafeModeEnabled()) {
                modelCatalogLoadTimedOut = false
                modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
                modelMenu.postDelayed(modelCatalogLoadTimeoutRunnable, MODEL_CATALOG_LOAD_TIMEOUT_MS)
                WebViewPrewarmer.requestModelCatalogRefresh(applicationContext, selectedMode, force = true)
            }
        }
        if (modelMenuOpen) renderModelMenuContents()
    }

    override fun onResume() {
        super.onResume()
        isOverlayForeground = true
        isCurrentlyForeground = true
        waitingForSystemPicker = false
        activeVideoPreviewHandle?.resumeFromBackground()
        if (!submittedToMain && initialPrewarmFired) {
            // Pin prewarmed WebView alive (cancel any 10s exit/picker countdown) while overlay is open!
            WebViewPrewarmer.keepAlive(applicationContext)
            if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
                EmbeddedProxyManager.cancelIdleStop()
            }
        }
    }

    override fun onPause() {
        activeVideoPreviewHandle?.pauseForBackground()
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (modelMenuOpen && ::modelMenuScroll.isInitialized) {
            applyModelMenuMaxHeight()
        }
    }

    override fun onStop() {
        super.onStop()
        isOverlayForeground = false
        isCurrentlyForeground = false
        if (::modelMenu.isInitialized) modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
        ModelCatalogStore.removeListener(modelCatalogListener)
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
        sendBtn.isEnabled = true
        modelMenu.removeCallbacks(autoHideModelMenuRunnable)
        modelCatalogLoadTimedOut = false
        modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
        mountMcp = intent.getBooleanExtra(LocalNotifier.EXTRA_MOUNT_MCP, false)
        userModifiedMode = false
        userModifiedModelOrThinking = false
        modelCatalog = ModelCatalogStore.load(this)
        selectedMode = if (modelCatalog.hasTaskMode) modelCatalog.currentMode else ModelCatalog.MODE_CHAT
        val bucket = modelCatalog.forMode(selectedMode)
        selectedModel = resolveEffectiveModel(bucket, preferred = "")
        selectedThinking = resolveEffectiveThinking(bucket, preferred = "")
        setModelMenuVisible(false, animate = false)
        WebViewPrewarmer.keepAlive(applicationContext)
        val openAttachMenuNow = intent.getBooleanExtra(LocalNotifier.EXTRA_OPEN_ATTACH, false)
        renderMcpState()
        renderModeSwitch()
        renderModelChip()
        renderSendState()
        if (openAttachMenuNow) {
            hideKeyboard()
            setAttachMenuVisible(true, animate = true)
        } else {
            setAttachMenuVisible(false, animate = false)
            focusKeyboard()
        }
    }

    private fun applyModelMenuMaxHeight() {
        val maxMenuH = (resources.displayMetrics.heightPixels * 0.34f).toInt()
            .coerceAtLeast((160f * resources.displayMetrics.density).toInt())
        modelMenuScroll.layoutParams = modelMenuScroll.layoutParams.apply {
            height = LinearLayout.LayoutParams.WRAP_CONTENT
        }
        modelMenuScroll.post {
            if (!isFinishing && !isDestroyed && modelMenuOpen && modelMenuScroll.height > maxMenuH) {
                modelMenuScroll.layoutParams = modelMenuScroll.layoutParams.apply { height = maxMenuH }
            }
        }
    }

    private fun setModelMenuVisible(visible: Boolean, animate: Boolean = true) {
        modelMenu.removeCallbacks(autoHideModelMenuRunnable)
        modelMenuOpen = visible
        modelChipArrow.animate().rotation(if (visible) 180f else 0f).setDuration(150L).start()
        if (visible) {
            if (modelCatalog.forMode(selectedMode).models.isEmpty()) {
                if (!isSafeModeEnabled()) {
                    modelCatalogLoadTimedOut = false
                    modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
                    modelMenu.postDelayed(modelCatalogLoadTimeoutRunnable, MODEL_CATALOG_LOAD_TIMEOUT_MS)
                    WebViewPrewarmer.requestModelCatalogRefresh(applicationContext, selectedMode, force = true)
                }
            }
            renderModelMenuContents()
            // Cap menu scroll height so soft keyboard + attachment strip can never clip the top off screen.
            applyModelMenuMaxHeight()
            modelMenu.visibility = View.VISIBLE
            if (animate) {
                modelMenu.alpha = 0f
                modelMenu.translationY = 10f * resources.displayMetrics.density
                modelMenu.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(160L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                modelMenu.alpha = 1f
                modelMenu.translationY = 0f
            }
        } else {
            modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
            modelMenu.visibility = View.GONE
        }
    }

    private fun resolveEffectiveModel(bucket: ModeCatalog, preferred: String): String {
        val unlocked = bucket.models.filter { !it.locked }
        if (preferred.isNotEmpty() && unlocked.any { it.name.equals(preferred, ignoreCase = true) }) {
            return unlocked.first { it.name.equals(preferred, ignoreCase = true) }.name
        }
        if (bucket.currentModel.isNotEmpty()) {
            val curOpt = bucket.models.firstOrNull { it.name.equals(bucket.currentModel, ignoreCase = true) }
            if (curOpt == null || !curOpt.locked) return bucket.currentModel
        }
        return unlocked.firstOrNull()?.name ?: bucket.currentModel
    }

    private fun resolveEffectiveThinking(bucket: ModeCatalog, preferred: String): String {
        val supports = bucket.hasThinkingMenu || bucket.thinkingLevels.isNotEmpty()
        if (!supports) return ""
        if (preferred.isNotEmpty() && (bucket.thinkingLevels.isEmpty() || bucket.thinkingLevels.any { it.name.equals(preferred, ignoreCase = true) })) {
            return preferred
        }
        if (bucket.currentThinking.isNotEmpty()) return bucket.currentThinking
        return bucket.thinkingLevels.firstOrNull()?.name.orEmpty()
    }

    private fun switchModeTo(targetMode: String) {
        if (targetMode == selectedMode) return
        if (attachMenuOpen) setAttachMenuVisible(false, animate = false)
        selectedMode = targetMode
        userModifiedMode = true
        val bucket = modelCatalog.forMode(targetMode)
        selectedModel = resolveEffectiveModel(bucket, preferred = selectedModel)
        selectedThinking = resolveEffectiveThinking(bucket, preferred = selectedThinking)
        renderModeSwitch()
        renderModelChip()
        renderMcpState()
        if (modelCatalog.forMode(targetMode).models.isEmpty()) {
            if (!isSafeModeEnabled()) {
                modelCatalogLoadTimedOut = false
                if (modelMenuOpen) {
                    modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
                    modelMenu.postDelayed(modelCatalogLoadTimeoutRunnable, MODEL_CATALOG_LOAD_TIMEOUT_MS)
                }
                if (MainActivity.isAlive()) {
                    WebViewPrewarmer.requestModelCatalogRefresh(applicationContext, targetMode, force = true)
                } else {
                    WebViewPrewarmer.requestModelSwitch(applicationContext, selectedMode, "", "", probeAfterSwitch = true)
                }
            }
            if (modelMenuOpen) renderModelMenuContents()
        } else {
            if (modelMenuOpen) renderModelMenuContents()
            WebViewPrewarmer.requestModelSwitch(applicationContext, selectedMode, selectedModel, selectedThinking)
        }
    }

    private fun renderModeSwitch() {
        if (!modelCatalog.hasTaskMode) {
            modeSwitch.visibility = View.GONE
            return
        }
        modeSwitch.visibility = View.VISIBLE
        modeChatTab.text = modelCatalog.chatTabLabel
        modeTaskTab.text = modelCatalog.taskTabLabel
        val d = resources.displayMetrics.density
        val night = isNightMode()
        val accentText = ContextCompat.getColor(this, R.color.quick_bar_icon_tint)
        val hintColor = ContextCompat.getColor(this, R.color.quick_bar_hint)

        fun styleTab(tv: TextView, selected: Boolean) {
            if (selected) {
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 13f * d
                    setColor(if (night) 0xFF1F3660.toInt() else 0xFFE6F0FF.toInt())
                }
                tv.setTextColor(accentText)
                tv.typeface = Typeface.DEFAULT_BOLD
            } else {
                tv.background = null
                tv.setTextColor(hintColor)
                tv.typeface = Typeface.DEFAULT
            }
        }
        styleTab(modeChatTab, selectedMode != ModelCatalog.MODE_TASK)
        styleTab(modeTaskTab, selectedMode == ModelCatalog.MODE_TASK)
    }

    private fun renderModelChip() {
        val bucket = modelCatalog.forMode(selectedMode)
        val m = selectedModel.ifEmpty { bucket.currentModel }
        val showThinking = bucket.hasThinkingMenu || bucket.thinkingLevels.isNotEmpty()
        val t = if (showThinking) selectedThinking.ifEmpty { bucket.currentThinking } else ""
        val alreadyIncludesThinking = t.isNotEmpty() && m.endsWith(" $t", ignoreCase = true)
        val label = when {
            m.isNotEmpty() && t.isNotEmpty() && !alreadyIncludesThinking -> "$m · $t"
            m.isNotEmpty() -> m
            else -> "模型"
        }
        modelChipText.text = label
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun makeOptionPillBg(selected: Boolean): GradientDrawable {
        val d = resources.displayMetrics.density
        val night = isNightMode()
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * d
            if (selected) {
                setColor(if (night) 0xFF1F3660.toInt() else 0xFFE6F0FF.toInt())
                setStroke((1.2f * d).toInt().coerceAtLeast(1), if (night) 0xFF6BA0FF.toInt() else 0xFF3B82F6.toInt())
            } else {
                setColor(if (night) 0xFF212638.toInt() else 0xFFF3F6FC.toInt())
                setStroke((1f * d).toInt().coerceAtLeast(1), if (night) 0x22A4B6FF else 0x1A5470D6)
            }
        }
    }

    private fun renderModelMenuContents() {
        val d = resources.displayMetrics.density
        val textColor = ContextCompat.getColor(this, R.color.quick_overlay_text)
        val hintColor = ContextCompat.getColor(this, R.color.quick_bar_hint)
        val accentText = ContextCompat.getColor(this, R.color.quick_bar_icon_tint)

        modelList.removeAllViews()
        if (isSafeModeEnabled()) {
            val safeTv = TextView(this).apply {
                text = "安全模式已开启，请在主界面切换模型"
                textSize = 12.5f
                setTextColor(hintColor)
                setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt())
            }
            modelList.addView(safeTv)
            return
        }
        val bucket = modelCatalog.forMode(selectedMode)
        val models = bucket.models
        if (models.isEmpty()) {
            val prewarmFailed = WebViewPrewarmer.isPrewarmLoadFailed()
            if (!modelCatalogLoadTimedOut && !prewarmFailed) {
                val loadingTv = TextView(this).apply {
                    text = "正在同步账号模型列表…"
                    textSize = 12.5f
                    setTextColor(hintColor)
                    setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt())
                }
                modelList.addView(loadingTv)
            } else {
                val reason = if (isEmbeddedProxyEnabled() && !EmbeddedProxyConfig.hasConfig(this) && !ClashAutoBridge.isVpnActive(this)) {
                    "未配置代理节点，请先在设置中导入订阅/YAML 或开启系统代理"
                } else {
                    "暂未获取到模型列表（请确认网络通畅且已在主界面登录 Gemini）"
                }
                val errorTv = TextView(this).apply {
                    text = reason
                    textSize = 12.5f
                    setTextColor(hintColor)
                    setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (6 * d).toInt())
                }
                modelList.addView(errorTv)
                val retryBtn = TextView(this).apply {
                    text = "重新同步"
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setTextColor(accentText)
                    background = makeOptionPillBg(selected = true)
                    isClickable = true
                    isFocusable = true
                    setPadding((14 * d).toInt(), (7 * d).toInt(), (14 * d).toInt(), (7 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = (4 * d).toInt()
                    }
                    setOnClickListener {
                        modelCatalogLoadTimedOut = false
                        modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
                        modelMenu.postDelayed(modelCatalogLoadTimeoutRunnable, MODEL_CATALOG_LOAD_TIMEOUT_MS)
                        WebViewPrewarmer.requestModelCatalogRefresh(applicationContext, selectedMode, force = true)
                        renderModelMenuContents()
                    }
                }
                modelList.addView(retryBtn)
            }
        } else {
            val activeModel = selectedModel.ifEmpty { bucket.currentModel }
            val gap = (7 * d).toInt()
            var row: LinearLayout? = null
            models.forEachIndexed { idx, opt ->
                if (idx % 2 == 0) {
                    row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            if (idx > 0) topMargin = gap
                        }
                    }
                    modelList.addView(row)
                }
                val isLocked = opt.locked
                val isSelected = !isLocked && activeModel.isNotEmpty() && activeModel.equals(opt.name, ignoreCase = true)
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = makeOptionPillBg(isSelected)
                    alpha = if (isLocked) 0.52f else 1f
                    isClickable = true
                    isFocusable = true
                    setPadding((11 * d).toInt(), (8 * d).toInt(), (11 * d).toInt(), (8 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    ).apply {
                        if (idx % 2 == 1) marginStart = gap
                    }
                    setOnClickListener {
                        if (isLocked) {
                            Toast.makeText(
                                this@QuickAskOverlayActivity,
                                "${opt.name} 当前账号未解锁",
                                Toast.LENGTH_SHORT,
                            ).show()
                            return@setOnClickListener
                        }
                        selectedModel = opt.name
                        userModifiedModelOrThinking = true
                        renderModelChip()
                        renderModelMenuContents()
                        val targetThink = if (bucket.hasThinkingMenu || bucket.thinkingLevels.isNotEmpty()) selectedThinking else ""
                        WebViewPrewarmer.requestModelSwitch(applicationContext, selectedMode, selectedModel, targetThink)
                        if (bucket.thinkingLevels.isEmpty()) {
                            modelMenu.removeCallbacks(autoHideModelMenuRunnable)
                            modelMenu.postDelayed(autoHideModelMenuRunnable, 130L)
                        }
                    }
                }
                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                val nameTv = TextView(this).apply {
                    text = opt.name
                    textSize = 13.5f
                    setTextColor(
                        when {
                            isLocked -> hintColor
                            isSelected -> accentText
                            else -> textColor
                        },
                    )
                    typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                titleRow.addView(nameTv)
                if (isLocked) {
                    val lockBadge = TextView(this).apply {
                        text = "🔒"
                        textSize = 11f
                        contentDescription = "已锁定"
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = (4 * d).toInt()
                        }
                    }
                    titleRow.addView(lockBadge)
                }
                card.addView(titleRow)
                if (opt.subtitle.isNotEmpty()) {
                    val subTv = TextView(this).apply {
                        text = opt.subtitle
                        textSize = 11f
                        setTextColor(hintColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = (1 * d).toInt()
                        }
                    }
                    card.addView(subTv)
                }
                row?.addView(card)
            }
            // Balance odd count with an invisible spacer so the last card keeps half-width cleanly.
            if (models.size % 2 == 1) {
                val spacer = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = gap }
                }
                row?.addView(spacer)
            }
        }

        val levels = bucket.thinkingLevels
        if (levels.isEmpty()) {
            thinkingSection.visibility = View.GONE
        } else {
            thinkingSection.visibility = View.VISIBLE
            thinkingRow.removeAllViews()
            val activeThinking = selectedThinking.ifEmpty { bucket.currentThinking }
            val gap = (7 * d).toInt()
            levels.forEachIndexed { idx, opt ->
                val isSelected = activeThinking.isNotEmpty() && activeThinking.equals(opt.name, ignoreCase = true)
                val seg = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = makeOptionPillBg(isSelected)
                    isClickable = true
                    isFocusable = true
                    setPadding((6 * d).toInt(), (7 * d).toInt(), (6 * d).toInt(), (7 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    ).apply {
                        if (idx > 0) marginStart = gap
                    }
                    setOnClickListener {
                        selectedThinking = opt.name
                        userModifiedModelOrThinking = true
                        renderModelChip()
                        renderModelMenuContents()
                        WebViewPrewarmer.requestModelSwitch(applicationContext, selectedMode, selectedModel, selectedThinking)
                        modelMenu.removeCallbacks(autoHideModelMenuRunnable)
                        modelMenu.postDelayed(autoHideModelMenuRunnable, 140L)
                    }
                }
                val lvTv = TextView(this).apply {
                    text = opt.name
                    textSize = 13f
                    gravity = Gravity.CENTER_HORIZONTAL
                    setTextColor(if (isSelected) accentText else textColor)
                    typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                seg.addView(lvTv)
                if (opt.subtitle.isNotEmpty()) {
                    val subTv = TextView(this).apply {
                        text = opt.subtitle
                        textSize = 10f
                        setTextColor(hintColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = (1 * d).toInt()
                        }
                    }
                    seg.addView(subTv)
                }
                thinkingRow.addView(seg)
            }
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
            pendingCameraPermForVideo = false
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
    private fun launchVideoCapture() {
        hideKeyboard()
        if (attachments.size >= MAX_ATTACHMENTS) {
            Toast.makeText(this, "最多同时添加 $MAX_ATTACHMENTS 个附件", Toast.LENGTH_SHORT).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingCameraPermForVideo = true
            waitingForSystemPicker = true
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), REQ_CAMERA_PERM)
            return
        }
        try {
            val dir = CacheCleaner.sharedFilesDir(this)
            val videoFile = File(dir, "camera_video_${System.currentTimeMillis()}.mp4")
            val videoUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", videoFile)
            pendingVideoFile = videoFile
            pendingVideoUri = videoUri
            val cam = Intent(MediaStore.ACTION_VIDEO_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, videoUri)
                putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
                clipData = ClipData.newRawUri("camera_video", videoUri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            waitingForSystemPicker = true
            startActivityForResult(cam, REQ_CAPTURE_VIDEO)
        } catch (_: Throwable) {
            waitingForSystemPicker = false
            runCatching { pendingVideoFile?.delete() }
            pendingVideoFile = null
            pendingVideoUri = null
            Toast.makeText(this, "无法打开录像", Toast.LENGTH_SHORT).show()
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
            val wantVideo = pendingCameraPermForVideo
            pendingCameraPermForVideo = false
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (wantVideo) launchVideoCapture() else launchCameraCapture()
            } else {
                waitingForSystemPicker = false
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
                    } else {
                        runCatching { camFile?.delete() }
                    }
                } else {
                    runCatching { camFile?.delete() }
                }
                focusKeyboard()
            }
            REQ_CAPTURE_VIDEO -> {
                val vidUri = pendingVideoUri
                val vidFile = pendingVideoFile
                pendingVideoUri = null
                pendingVideoFile = null
                if (resultCode == RESULT_OK) {
                    val hasFile = vidUri != null && vidFile != null && vidFile.exists() && vidFile.length() > 0L
                    val resolvedUri: Uri? = if (hasFile) {
                        vidUri
                    } else {
                        runCatching { vidFile?.delete() }
                        data?.data
                    }
                    if (resolvedUri != null && attachments.size < MAX_ATTACHMENTS) {
                        videoShotSeq++
                        val label = if (videoShotSeq == 1) "拍摄视频.mp4" else "拍摄视频_$videoShotSeq.mp4"
                        val mime = if (hasFile) "video/mp4" else (contentResolver.getType(resolvedUri) ?: "video/mp4")
                        val item = AttachedItem(resolvedUri, mime, label)
                        attachments.add(item)
                        startBackgroundPreupload(item)
                        renderAttachmentState()
                        renderSendState()
                        loadThumbnailAsync(item)
                    } else if (resolvedUri != null) {
                        runCatching { vidFile?.delete() }
                    }
                } else {
                    runCatching { vidFile?.delete() }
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

    private fun isVideoItem(item: AttachedItem): Boolean =
        VideoCompressor.isCandidateVideo(item.mime, item.name)

    private fun addAttachments(uris: List<Uri>) {
        val newlyAdded = mutableListOf<AttachedItem>()
        for (uri in uris) {
            if (attachments.size >= MAX_ATTACHMENTS) {
                Toast.makeText(this, "最多同时添加 $MAX_ATTACHMENTS 个附件", Toast.LENGTH_SHORT).show()
                break
            }
            if (attachments.any { it.uri == uri }) continue
            // L1 (<100ms, zero-copy) precheck runs even in Safe Mode!
            val precheck = StagedMediaCache.precheckUri(
                context = applicationContext,
                uri = uri,
                allowInternalFileProvider = true,
            )
            when (precheck.status) {
                StagedMediaCache.StagedFileStatus.OVER_GEMINI_LIMIT -> {
                    Toast.makeText(this, R.string.file_exceeds_gemini_limit_toast, Toast.LENGTH_LONG).show()
                    continue
                }
                StagedMediaCache.StagedFileStatus.OVER_LOCAL_SOURCE_LIMIT -> {
                    Toast.makeText(this, R.string.file_exceeds_local_source_limit_toast, Toast.LENGTH_LONG).show()
                    continue
                }
                StagedMediaCache.StagedFileStatus.BLOCKED_SECURITY -> continue
                else -> Unit
            }
            val mime = contentResolver.getType(uri) ?: precheck.mimeType.ifEmpty { "*/*" }
            val name = resolveDisplayName(uri)
            val item = AttachedItem(
                uri = uri,
                mime = mime,
                name = name,
                originalBytes = precheck.originalBytes.coerceAtLeast(0L),
            )
            attachments.add(item)
            newlyAdded.add(item)
        }
        if (newlyAdded.isNotEmpty()) {
            ensurePreuploadStatusListener()
            WebViewPrewarmer.keepAlive(applicationContext)
            for (item in newlyAdded) {
                startBackgroundPreupload(item)
            }
            renderAttachmentState()
            renderSendState()
            for (item in newlyAdded) {
                if (isImageItem(item) || isVideoItem(item)) loadThumbnailAsync(item)
            }
        }
    }

    private fun ensurePreuploadStatusListener() {
        WebViewPrewarmer.setPreuploadStatusListener { snap ->
            if (isFinishing || isDestroyed) return@setPreuploadStatusListener
            val item = attachments.firstOrNull { it.preuploadKey == snap.key } ?: return@setPreuploadStatusListener
            val prevOver = item.overLimit
            item.originalBytes = snap.originalBytes.coerceAtLeast(item.originalBytes)
            item.finalBytes = snap.finalBytes
            item.overLimit = snap.isOverLimit
            if (item.overLimit != prevOver) {
                renderAttachmentState()
            }
            if (waitingForStagingBeforeSubmit && !hasLargeStagingAttachment()) {
                waitingForStagingBeforeSubmit = false
                submitToGemini()
            }
        }
    }

    private fun hasLargeStagingAttachment(): Boolean {
        return attachments.any { item ->
            item.preuploadKey > 0L &&
                item.originalBytes > StagedMediaCache.GEMINI_MAX_UPLOAD_BYTES &&
                WebViewPrewarmer.getPreuploadItemSnapshot(item.preuploadKey)?.isStaging == true
        }
    }

    private fun startBackgroundPreupload(item: AttachedItem) {
        if (item.preuploadKey > 0L) {
            WebViewPrewarmer.cancelPreupload(item.preuploadKey)
            item.preuploadKey = -1L
        }
        if (isSafeModeEnabled()) {
            item.preuploadKey = -1L
            return
        }
        item.preuploadKey = WebViewPrewarmer.enqueuePreupload(
            context = applicationContext,
            uri = item.uri,
            mime = item.mime,
            displayName = item.name,
            mode = selectedMode,
        )
    }

    private fun cancelBackgroundPreupload(item: AttachedItem) {
        val key = item.preuploadKey
        item.preuploadKey = -1L
        if (key > 0L) {
            WebViewPrewarmer.cancelPreupload(key)
        }
    }

    /** Decodes a memory-safe ~180px EXIF-oriented image or video frame thumbnail on a bounded worker pool. */
    private fun loadThumbnailAsync(item: AttachedItem) {
        val reqUri = item.uri
        val isVideo = isVideoItem(item)
        val appCtx = applicationContext
        try {
            thumbExecutor.execute {
                val bmp = try {
                    if (isVideo) {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(appCtx, reqUri)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                retriever.getScaledFrameAtTime(
                                    -1L,
                                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                    THUMB_DECODE_PX * 2,
                                    THUMB_DECODE_PX * 2,
                                )
                            } else {
                                val raw = retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                if (raw != null) {
                                    val maxDim = THUMB_DECODE_PX * 2
                                    val longest = maxOf(raw.width, raw.height)
                                    if (longest > maxDim && longest > 0) {
                                        val scale = maxDim.toFloat() / longest.toFloat()
                                        val scaled = Bitmap.createScaledBitmap(
                                            raw,
                                            (raw.width * scale).toInt().coerceAtLeast(1),
                                            (raw.height * scale).toInt().coerceAtLeast(1),
                                            true,
                                        )
                                        if (scaled !== raw) raw.recycle()
                                        scaled
                                    } else {
                                        raw
                                    }
                                } else {
                                    null
                                }
                            }
                        } finally {
                            runCatching { retriever.release() }
                        }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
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
        waitingForStagingBeforeSubmit = false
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
            } else if (isVideoItem(item)) {
                val card = FrameLayout(this).apply {
                    setBackgroundResource(R.drawable.bg_quick_overlay_card)
                    elevation = 6f * d
                    layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                        if (index > 0) marginStart = (8 * d).toInt()
                    }
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, thumbRadius)
                        }
                    }
                    clipToOutline = true
                }
                val iv = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    val existingThumb = item.thumb
                    if (existingThumb != null && !existingThumb.isRecycled) {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(existingThumb)
                    } else {
                        val pad = (16 * d).toInt()
                        setPadding(pad, pad, pad, pad)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageResource(R.drawable.ic_opt_video)
                    }
                    setOnClickListener {
                        hideKeyboard()
                        activeEditorDialog?.dismiss()
                        activeVideoPreviewHandle = null
                        lateinit var openedHandle: QuickVideoPreviewDialog.PreviewHandle
                        openedHandle = QuickVideoPreviewDialog.show(
                            activity = this@QuickAskOverlayActivity,
                            videoUri = item.uri,
                            onDeleted = {
                                if (activeEditorDialog === openedHandle.dialog) activeEditorDialog = null
                                if (activeVideoPreviewHandle === openedHandle) activeVideoPreviewHandle = null
                                removeAttachment(item)
                                if (!isFinishing && !isDestroyed && !submittedToMain) focusKeyboard()
                            },
                            onDismissed = {
                                if (activeEditorDialog === openedHandle.dialog) activeEditorDialog = null
                                if (activeVideoPreviewHandle === openedHandle) activeVideoPreviewHandle = null
                                if (!isFinishing && !isDestroyed && !submittedToMain) focusKeyboard()
                            },
                        )
                        activeEditorDialog = openedHandle.dialog
                        activeVideoPreviewHandle = openedHandle
                    }
                }
                thumbViews[item] = iv

                val playBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xA610141E.toInt())
                }
                val playBadge = TextView(this).apply {
                    text = "▶"
                    textSize = 9.5f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = playBg
                    setPadding((1 * d).toInt(), 0, 0, 0)
                    layoutParams = FrameLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()).apply {
                        gravity = Gravity.BOTTOM or Gravity.START
                        bottomMargin = (4 * d).toInt()
                        marginStart = (4 * d).toInt()
                    }
                }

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
                card.addView(playBadge)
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
                if (item.overLimit) {
                    val overBadge = TextView(this).apply {
                        text = getString(R.string.file_over_limit_badge)
                        textSize = 10f
                        setTextColor(0xFFFFFFFF.toInt())
                        setPadding((5 * d).toInt(), (2 * d).toInt(), (5 * d).toInt(), (2 * d).toInt())
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(0xFFD93025.toInt())
                            cornerRadius = 6f * d
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = (5 * d).toInt()
                        }
                    }
                    chip.addView(overBadge)
                }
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
                isLongClickable = true
                contentDescription = "再拍一张，长按拍视频"
                layoutParams = LinearLayout.LayoutParams(thumbSize, thumbSize).apply {
                    marginStart = (8 * d).toInt()
                }
                setOnClickListener {
                    setAttachMenuVisible(false)
                    initialPrewarmFired = true
                    WebViewPrewarmer.keepAlive(applicationContext)
                    launchCameraCapture()
                }
                setOnLongClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    setAttachMenuVisible(false)
                    initialPrewarmFired = true
                    WebViewPrewarmer.keepAlive(applicationContext)
                    launchVideoCapture()
                    true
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
            if (modelCatalog.hasTaskMode && selectedMode == ModelCatalog.MODE_TASK) {
                input.hint = "描述任务…"
            } else {
                input.setHint(R.string.quick_bar_pill_placeholder)
            }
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

        // Sync latest preupload snapshots before L3a / L3b checks (STRICTLY BEFORE submittedToMain = true — SF-05!).
        for (item in attachments) {
            if (item.preuploadKey > 0L) {
                val snap = WebViewPrewarmer.getPreuploadItemSnapshot(item.preuploadKey)
                if (snap != null) {
                    item.originalBytes = snap.originalBytes.coerceAtLeast(item.originalBytes)
                    item.finalBytes = snap.finalBytes
                    item.overLimit = snap.isOverLimit
                }
            }
        }
        // L3a: Large (>100MB) compressible attachment is still STAGING -> wait in place cleanly.
        if (hasLargeStagingAttachment()) {
            waitingForStagingBeforeSubmit = true
            Toast.makeText(this, R.string.file_staging_wait_toast, Toast.LENGTH_SHORT).show()
            return
        }
        waitingForStagingBeforeSubmit = false

        // L3b: Post-compression >100MB attachment(s) -> AlertDialog strictly BEFORE locking submittedToMain/sendBtn (SF-05).
        val overLimitItems = attachments.filter { it.overLimit }
        if (overLimitItems.isNotEmpty()) {
            renderAttachmentState()
            val names = overLimitItems.joinToString("\n") { "• ${it.name}" }
            val hasValidRemaining = text.isNotEmpty() || mountMcp || attachments.size > overLimitItems.size
            val posLabel = if (hasValidRemaining) {
                getString(R.string.file_over_limit_dialog_send_rest)
            } else {
                getString(R.string.file_over_limit_dialog_remove)
            }
            activeOverLimitDialog?.dismiss()
            activeOverLimitDialog = android.app.AlertDialog.Builder(this)
                .setTitle(R.string.file_over_limit_dialog_title)
                .setMessage(getString(R.string.file_over_limit_dialog_msg, names))
                .setPositiveButton(posLabel) { _, _ ->
                    activeOverLimitDialog = null
                    for (bad in overLimitItems) {
                        cancelBackgroundPreupload(bad)
                        attachments.remove(bad)
                        val b = bad.thumb
                        bad.thumb = null
                        if (b != null && !b.isRecycled) b.recycle()
                    }
                    renderAttachmentState()
                    renderSendState()
                    if (hasValidRemaining && !isFinishing && !isDestroyed) {
                        submitToGemini()
                    }
                }
                .setNegativeButton(R.string.file_over_limit_dialog_cancel) { _, _ ->
                    activeOverLimitDialog = null
                }
                .show()
            return
        }

        submittedToMain = true
        sendBtn.isEnabled = false
        // ALWAYS reconcile with WebViewPrewarmer even when attachments is empty (e.g. user added
        // photos then deleted them all before sending text-only — guarantees zero leaked old photos!).
        val preuploadedKeys = WebViewPrewarmer.reconcileForSubmit(
            applicationContext,
            attachments.map { it.preuploadKey },
            selectedMode,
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
            if (userModifiedMode || userModifiedModelOrThinking ||
                selectedMode != ModelCatalog.MODE_CHAT || WebViewPrewarmer.hasPrewarmedSwitchState()
            ) {
                val bucket = modelCatalog.forMode(selectedMode)
                val targetThink = if (bucket.hasThinkingMenu || bucket.thinkingLevels.isNotEmpty()) selectedThinking else ""
                putExtra(LocalNotifier.EXTRA_TARGET_MODE, selectedMode)
                putExtra(LocalNotifier.EXTRA_TARGET_MODEL, selectedModel)
                putExtra(LocalNotifier.EXTRA_TARGET_THINKING, targetThink)
            }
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
            if (preuploadedKeys.isNotEmpty() && attachments.isNotEmpty()) {
                // Always grant ALL attachment URIs via clipData + FLAG_GRANT_READ_URI_PERMISSION so MainActivity
                // retains valid read permissions for partial/full fallback even after this overlay finishes.
                val clip = ClipData.newRawUri("all_attachments", attachments[0].uri)
                for (i in 1 until attachments.size) {
                    clip.addItem(ClipData.Item(attachments[i].uri))
                }
                clipData = clip
                putExtra(LocalNotifier.EXTRA_FALLBACK_CLIP_ONLY, true)
                if (remaining.isNotEmpty()) {
                    putParcelableArrayListExtra(
                        LocalNotifier.EXTRA_REMAINING_ATTACH_URIS,
                        ArrayList(remaining.map { it.uri }),
                    )
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else if (remaining.isNotEmpty()) {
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
        val startOk = runCatching { startActivity(launch) }.isSuccess
        if (!startOk) {
            submittedToMain = false
            sendBtn.isEnabled = true
            if (preuploadedKeys.isNotEmpty()) {
                WebViewPrewarmer.invalidateAfterFailedSubmit()
            }
            attachments.forEach { it.preuploadKey = -1L }
            Toast.makeText(this, "无法打开发送界面", Toast.LENGTH_SHORT).show()
            return
        }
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
        waitingForStagingBeforeSubmit = false
        WebViewPrewarmer.setPreuploadStatusListener(null)
        runCatching { activeOverLimitDialog?.dismiss() }
        activeOverLimitDialog = null
        if (::modelMenu.isInitialized) {
            modelMenu.removeCallbacks(autoHideModelMenuRunnable)
            modelMenu.removeCallbacks(modelCatalogLoadTimeoutRunnable)
        }
        if (!submittedToMain && !isChangingConfigurations && !waitingForSystemPicker && !MainActivity.isCurrentlyForeground()) {
            // Unconditionally schedule idle stop & release prewarmed WebView so Back/Home cancel leaves 0 drain.
            WebViewPrewarmer.cancelAllPreuploads()
            WebViewPrewarmer.scheduleReleaseAfterCancel()
            EmbeddedProxyManager.scheduleIdleStop(10_000L)
        }
        runCatching { activeEditorDialog?.dismiss() }
        activeEditorDialog = null
        activeVideoPreviewHandle = null
        thumbExecutor.shutdownNow()
        thumbViews.clear()
        if (::attachList.isInitialized) attachList.removeAllViews()
        for (item in attachments) {
            val b = item.thumb
            item.thumb = null
            if (b != null && !b.isRecycled) b.recycle()
        }
        attachments.clear()
        if (!isChangingConfigurations && !waitingForSystemPicker) {
            pendingCameraFile?.let { f ->
                if (f.exists() && f.length() == 0L) runCatching { f.delete() }
            }
            pendingVideoFile?.let { f ->
                if (f.exists() && f.length() == 0L) runCatching { f.delete() }
            }
        }
        pendingCameraFile = null
        pendingCameraUri = null
        pendingVideoFile = null
        pendingVideoUri = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        internal var isCurrentlyForeground: Boolean = false

        private const val REQ_PICK_ATTACHMENT = 2301
        private const val REQ_CAPTURE_CAMERA = 2302
        private const val REQ_CAMERA_PERM = 2303
        private const val REQ_CAPTURE_VIDEO = 2304
        private const val MAX_ATTACHMENTS = 10
        private const val THUMB_DECODE_PX = 180
        private const val MODEL_CATALOG_LOAD_TIMEOUT_MS = 12_000L

        private const val STATE_MOUNT_MCP = "state_mount_mcp"
        private const val STATE_SELECTED_MODE = "state_selected_mode"
        private const val STATE_SELECTED_MODEL = "state_selected_model"
        private const val STATE_SELECTED_THINKING = "state_selected_thinking"
        private const val STATE_USER_MOD_MODE = "state_user_mod_mode"
        private const val STATE_USER_MOD_MODEL = "state_user_mod_model"
        private const val STATE_WAITING_PICKER = "state_waiting_picker"
        private const val STATE_INITIAL_PREWARM = "state_initial_prewarm"
        private const val STATE_CAMERA_SEQ = "state_camera_seq"
        private const val STATE_VIDEO_SEQ = "state_video_seq"
        private const val STATE_PERM_FOR_VIDEO = "state_perm_for_video"
        private const val STATE_PENDING_CAM_URI = "state_pending_cam_uri"
        private const val STATE_PENDING_CAM_FILE = "state_pending_cam_file"
        const val STATE_PENDING_VID_URI = "state_pending_vid_uri"
        const val STATE_PENDING_VID_FILE = "state_pending_vid_file"
        const val STATE_ATTACH_URIS = "state_attach_uris"
        const val STATE_ATTACH_MIMES = "state_attach_mimes"
        const val STATE_ATTACH_NAMES = "state_attach_names"
        const val STATE_ATTACH_KEYS = "state_attach_keys"
    }
}
