package com.webmini.app

import android.content.Intent
import android.net.Uri
import android.os.Parcelable
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.json.JSONObject

/** The stream attached to a share intent, or null if it is missing or not a Uri. */
@Suppress("DEPRECATION")
internal fun Intent.streamUri(): Uri? = getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri

/**
 * Receives text and files shared into the app (ACTION_SEND, ACTION_PROCESS_TEXT)
 * and gets them into the site's composer.
 *
 *  - Text is copied to the clipboard, then the composer is focused and the
 *    keyboard opened so the user can paste. With
 *    [SiteConfig.SHARE_TEXT_STARTS_NEW_CHAT] the home page (a new chat) loads first.
 *  - A file is copied to the cache dir and kept as [pendingShareFileUri]: the
 *    site's own "+ → upload" flow is answered by the file chooser with that file,
 *    without showing the system picker. With [SiteConfig.SHARE_AUTO_ATTACH] the file
 *    is also attached automatically by feeding it to the composer as an HTML5 drop
 *    (base64 "drop injection"). Gemini runs without that: only the one-tap flow.
 *
 * The fallback is a transaction: it is only handed to the MAIN WebView's
 * chooser and only within [SHARE_ATTACH_WINDOW_MS] of [pendingShareReceivedAt].
 * A stale share can therefore never attach to a much later picker, and a popup
 * can never consume it.
 */
class ShareHandler(private val activity: MainActivity) {

    /** Cached copy of the shared file(s). Cleared in MainActivity.onStop. */
    @Volatile var pendingShareFileUri: Uri? = null
    @Volatile var pendingShareFileUris: Array<Uri>? = null

    /** elapsedRealtime when [pendingShareFileUri] was set. */
    @Volatile var pendingShareReceivedAt = 0L

    /** A shared file is waiting for the page to finish loading. */
    @Volatile var pendingAutoAttach = false

    /** A multi-file external share batch is waiting for the page to finish loading. */
    @Volatile var pendingMultiShareAutoAttach = false
    @Volatile var pendingMultiShareCount = 0

    /** Shared text is waiting for the page to finish loading. */
    @Volatile var pendingAutoFocusText = false

    /** The file held as base64 until it is dropped into the composer. */
    @Volatile var pendingFileB64: String? = null
    @Volatile var pendingFileName: String? = null
    @Volatile var pendingFileMime: String? = null

    /**
     * When a file was last injected. The site may re-open its file input after a
     * programmatic attach, and answering that with the pending file would
     * attach it twice. Stays 0 while [SiteConfig.SHARE_AUTO_ATTACH] is off.
     */
    @Volatile var lastFileInjectionAt = 0L

    /**
     * Forgets everything a share left pending: the manual-attach Uri, the queued
     * pipelines and the base64 payload (up to about 67 MB of text for a 50 MiB file).
     * Runs when the activity is destroyed and when the attach window is seen expired.
     * onStop clears only the Uri, so a quick switch away and back during a cold-start
     * share still attaches.
     */
    fun clearPending() {
        stageOverlayToken.incrementAndGet()
        pendingShareFileUri = null
        pendingShareFileUris = null
        pendingOverlayLocalFiles = emptyList()
        pendingShareReceivedAt = 0L
        pendingAutoAttach = false
        pendingMultiShareAutoAttach = false
        pendingMultiShareCount = 0
        pendingAutoFocusText = false
        pendingFileB64 = null
        pendingFileName = null
        pendingFileMime = null
    }

    /** Invalidates any in-flight QuickAsk overlay file staging worker. */
    fun cancelOverlayStaging() {
        stageOverlayToken.incrementAndGet()
    }

    /** Handles an incoming ACTION_SEND, ACTION_SEND_MULTIPLE, or ACTION_PROCESS_TEXT intent. */
    @Suppress("DEPRECATION")
    fun handleShareIntent(intent: Intent?) {
        val action = intent?.action ?: return
        // A launcher tap (ACTION_MAIN) is not a share. Arming the focus-guard bypass for it
        // would let the keyboard open by itself in an existing chat.
        if (action != Intent.ACTION_SEND &&
            action != Intent.ACTION_SEND_MULTIPLE &&
            action != Intent.ACTION_PROCESS_TEXT
        ) {
            return
        }
        Log.i(TAG, "handleShareIntent: action=$action, type=${intent.type}")
        markShareActive()

        var text: String? = null
        var fileUri: Uri? = null
        var fileUris: List<Uri>? = null
        var fileMime: String? = null
        when (action) {
            Intent.ACTION_SEND -> {
                // Clear any stale multi-share batch state so a single-file share never mixes attachments.
                pendingShareFileUris = null
                pendingMultiShareAutoAttach = false
                pendingMultiShareCount = 0
                pendingOverlayLocalFiles = emptyList()
                val type = intent.type
                val extraText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (type != null && type.startsWith("text/") && extraText != null) {
                    text = extraText
                } else {
                    fileUri = intent.streamUri() ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    fileMime = type ?: "*/*"
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = LinkedHashSet<Uri>()
                val clip = intent.clipData
                if (clip != null && clip.itemCount > 0) {
                    for (i in 0 until clip.itemCount) {
                        if (uris.size >= MAX_MULTI_SHARE_FILES) break
                        clip.getItemAt(i)?.uri?.let(uris::add)
                    }
                }
                if (uris.isEmpty()) {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                        ?.take(MAX_MULTI_SHARE_FILES)
                        ?.let(uris::addAll)
                }
                if (uris.isNotEmpty()) {
                    // Clear any stale single-file share state so an earlier share never leaks into this batch.
                    pendingShareFileUri = null
                    pendingAutoAttach = false
                    pendingFileB64 = null
                    pendingFileName = null
                    pendingFileMime = null
                    fileUris = uris.toList()
                    fileMime = intent.type ?: "*/*"
                }
            }
            Intent.ACTION_PROCESS_TEXT ->
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        }

        when {
            text != null -> handleSharedText(text)
            !fileUris.isNullOrEmpty() -> handleSharedFiles(fileUris, fileMime)
            fileUri != null -> handleSharedFile(fileUri, fileMime)
        }
    }

    /**
     * Shared text is copied to the clipboard and the user pastes it. The page is
     * either still loading (cold share-in) or already open (onNewIntent), so no
     * reload is needed. The composer is focused only once the SPA has really
     * rendered it: onPageFinished fires too early, and the page steals focus
     * back while it finishes, which closes the keyboard.
     */
    private fun handleSharedText(text: String) {
        // Shared content is only logged in experimental builds (privacy).
        if (BuildConfig.EXPERIMENTAL) {
            Log.i(TAG, "handleSharedText: ${text.take(LOG_PREVIEW_CHARS)}${if (text.length > LOG_PREVIEW_CHARS) "..." else ""}")
        }
        activity.copyShareToClipboard(text)
        val webView = activity.webViewOrNull
        if (webView == null || activity.isFinishing) return
        if (activity.initialLoadComplete) {
            if (SiteConfig.SHARE_TEXT_STARTS_NEW_CHAT) {
                // A fresh chat for the shared text. The focus step starts when the new page
                // finishes loading (WebClients.onPageFinished kicks the pending pipelines).
                // Polling the old page now would focus a composer that is about to go away.
                pendingAutoFocusText = true
                webView.loadSiteUrl(SiteConfig.HOME_URL)
            } else {
                waitForComposerReady(20_000, ::settleComposerAfterAutoAttach)
            }
        } else {
            pendingAutoFocusText = true
        }
    }

    /**
     * Copies the shared file into the cache dir on a worker thread, then queues
     * the automatic attach (only with [SiteConfig.SHARE_AUTO_ATTACH]). Files over
     * [MAX_INJECT_BYTES] are not injected, and without auto-attach no file is: the
     * user attaches through "+" and the chooser hands the file over.
     */
    private fun handleSharedFile(fileUri: Uri, mime: String?) {
        Log.i(TAG, "handleSharedFile: $fileUri ($mime)")
        thread(name = "share-file-copy", isDaemon = true) {
            try {
                val copy = copyToCache(fileUri, mime, allowInternalFileProvider = false)
                if (copy == null) {
                    activity.runOnUiThread { activity.longToast("Cannot read the shared file") }
                    return@thread
                }
                val initialMime = if (mime != null && '/' in mime && mime != "*/*" && mime != "image/*") {
                    mime
                } else {
                    val ext = MimeTypeMap.getFileExtensionFromUrl("file://x/${copy.name}")
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: (mime ?: FileNames.DEFAULT_MIME)
                }
                val optimizedImg = ImageCompressor.compressFileIfNeeded(activity, copy, copy.name, initialMime)
                val optimizedVid = if (optimizedImg.wasCompressed) {
                    null
                } else {
                    VideoCompressor.compressFileIfNeeded(
                        activity,
                        optimizedImg.file,
                        optimizedImg.name,
                        optimizedImg.mime,
                    ) { activity.isFinishing || activity.isDestroyed }
                }
                val optimizedOff = if (optimizedImg.wasCompressed || optimizedVid?.wasCompressed == true) {
                    null
                } else {
                    OfficeCompressor.compressFileIfNeeded(
                        activity,
                        optimizedImg.file,
                        optimizedImg.name,
                        optimizedImg.mime,
                    ) { activity.isFinishing || activity.isDestroyed }
                }
                val finalFile = optimizedVid?.takeIf { it.wasCompressed }?.file
                    ?: optimizedOff?.takeIf { it.wasCompressed }?.file
                    ?: optimizedImg.file
                val finalName = optimizedVid?.takeIf { it.wasCompressed }?.name
                    ?: optimizedOff?.takeIf { it.wasCompressed }?.name
                    ?: optimizedImg.name
                val resolvedMime = optimizedVid?.takeIf { it.wasCompressed }?.mime
                    ?: optimizedOff?.takeIf { it.wasCompressed }?.mime
                    ?: optimizedImg.mime
                if ((optimizedVid?.wasCompressed == true || optimizedOff?.wasCompressed == true) && copy != finalFile) {
                    runCatching { copy.delete() }
                }
                if (activity.isFinishing || activity.isDestroyed) return@thread
                val sharedUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", finalFile)
                val b64 = if (SiteConfig.SHARE_AUTO_ATTACH && finalFile.length() < MAX_INJECT_BYTES) {
                    Base64.encodeToString(finalFile.readBytes(), Base64.NO_WRAP)
                } else {
                    null
                }
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onSharedFileReady(sharedUri, finalName, resolvedMime, b64)
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "handleSharedFile failed", t)
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.longToast("Failed to process file: ${t.message}")
                    }
                }
            }
        }
    }

    /** Runs on the UI thread once the copy is ready. */
    private fun onSharedFileReady(sharedUri: Uri, name: String, mime: String?, b64: String?) {
        pendingShareFileUri = sharedUri // fallback for the manual "+ → Files" flow
        pendingShareReceivedAt = SystemClock.elapsedRealtime()
        if (b64 != null) {
            pendingFileB64 = b64
            pendingFileName = name
            pendingFileMime = mime ?: "application/octet-stream"
            // Tapping "+" now would cancel the automatic injection.
            activity.longToast("Please wait — the file will attach automatically")
            if (activity.initialLoadComplete && activity.webViewOrNull != null) {
                waitForComposerReady(25_000, ::runFileDropSequence)
            } else {
                pendingAutoAttach = true
            }
            activity.webViewOrNull?.postDelayed({
                if (pendingShareFileUri != null && !activity.isFinishing) {
                    activity.longToast("Couldn't attach automatically — tap + and choose Files")
                }
            }, 25_000)
        } else {
            // Manual attach, as in the original Webmini: the file waits for the "+" flow.
            // Gemini's page has no file input to fill (see SHARE_AUTO_ATTACH in SiteConfig).
            activity.longToast("Tap + then Files to attach: $name")
        }
    }

    /**
     * Handles an external `ACTION_SEND_MULTIPLE` share (up to [MAX_MULTI_SHARE_FILES] items).
     * Strictly enforces P0-1 (`allowInternalFileProvider = false`, 250 MB per-file copy cap),
     * runs image/video/Office compression on each item, and injects the whole batch into
     * Gemini's composer via `window.__geminiPrefillPrompt` (with FileChooser fallback).
     */
    private fun handleSharedFiles(fileUris: List<Uri>, fallbackMime: String?) {
        val capped = fileUris.take(MAX_MULTI_SHARE_FILES)
        Log.i(TAG, "handleSharedFiles: count=${capped.size} ($fallbackMime)")
        val myStageToken = stageOverlayToken.incrementAndGet()
        val tokenRef = stageOverlayToken
        thread(name = "share-multi-file-copy", isDaemon = true) {
            val stagedUris = mutableListOf<Uri>()
            val localItems = mutableListOf<Triple<File, String, String>>()
            for (uri in capped) {
                if (myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed) return@thread
                try {
                    val resolverMime = runCatching { activity.contentResolver.getType(uri) }.getOrNull()
                    val initialHint = resolverMime ?: fallbackMime ?: FileNames.DEFAULT_MIME
                    val copy = copyToCache(uri, initialHint, allowInternalFileProvider = false)
                    if (copy != null && copy.length() > 0L) {
                        val resolvedMime = if ('/' in initialHint && initialHint != "*/*" && initialHint != "image/*" && initialHint != FileNames.DEFAULT_MIME) {
                            initialHint
                        } else {
                            FileNames.mimeForName(copy.name) ?: initialHint
                        }
                        val optimizedImg = ImageCompressor.compressFileIfNeeded(activity, copy, copy.name, resolvedMime)
                        val optimizedVid = if (optimizedImg.wasCompressed) {
                            null
                        } else {
                            VideoCompressor.compressFileIfNeeded(
                                activity,
                                optimizedImg.file,
                                optimizedImg.name,
                                optimizedImg.mime,
                            ) { myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed }
                        }
                        val optimizedOff = if (optimizedImg.wasCompressed || optimizedVid?.wasCompressed == true || myStageToken != tokenRef.get()) {
                            null
                        } else {
                            OfficeCompressor.compressFileIfNeeded(
                                activity,
                                optimizedImg.file,
                                optimizedImg.name,
                                optimizedImg.mime,
                            ) { myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed }
                        }
                        if (myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed) {
                            if (optimizedVid?.wasCompressed == true) {
                                runCatching {
                                    val p = optimizedVid.file.parentFile
                                    optimizedVid.file.delete()
                                    p?.delete()
                                }
                            }
                            if (optimizedOff?.wasCompressed == true) runCatching { optimizedOff.file.delete() }
                            return@thread
                        }
                        val finalFile = optimizedVid?.takeIf { it.wasCompressed }?.file
                            ?: optimizedOff?.takeIf { it.wasCompressed }?.file
                            ?: optimizedImg.file
                        val finalName = optimizedVid?.takeIf { it.wasCompressed }?.name
                            ?: optimizedOff?.takeIf { it.wasCompressed }?.name
                            ?: optimizedImg.name
                        val finalMime = optimizedVid?.takeIf { it.wasCompressed }?.mime
                            ?: optimizedOff?.takeIf { it.wasCompressed }?.mime
                            ?: optimizedImg.mime
                        if ((optimizedVid?.wasCompressed == true || optimizedOff?.wasCompressed == true) && copy != finalFile) {
                            runCatching { copy.delete() }
                        }
                        stagedUris.add(FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", finalFile))
                        localItems.add(Triple(finalFile, finalName, finalMime))
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "handleSharedFiles item failed: $uri", t)
                }
            }
            if (myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed) return@thread
            activity.runOnUiThread {
                if (myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (stagedUris.isEmpty()) {
                    activity.longToast("无法读取分享的文件")
                    return@runOnUiThread
                }
                pendingShareFileUris = stagedUris.toTypedArray()
                pendingShareFileUri = stagedUris.first()
                pendingOverlayLocalFiles = localItems
                pendingShareReceivedAt = SystemClock.elapsedRealtime()
                pendingMultiShareCount = stagedUris.size
                if (activity.initialLoadComplete && activity.webViewOrNull != null) {
                    waitForComposerReady(25_000, ::dispatchMultiShareBatch)
                } else {
                    pendingMultiShareAutoAttach = true
                }
            }
        }
    }

    private fun dispatchMultiShareBatch() {
        val count = pendingMultiShareCount.coerceAtLeast(pendingShareFileUris?.size ?: 0)
        pendingMultiShareCount = 0
        if (activity.isFinishing || activity.isDestroyed) return
        val webView = activity.webViewOrNull ?: return
        pumpOverlayFilesToWebView { pumped ->
            if (activity.isFinishing || activity.isDestroyed) return@pumpOverlayFilesToWebView
            val targetView = activity.webViewOrNull ?: return@pumpOverlayFilesToWebView
            val jsHasPumped = if (pumped) "true" else "false"
            targetView.evaluateJavascript(
                "try{window.__geminiPrefillPrompt&&window.__geminiPrefillPrompt(\"\",false,true,false,true,$jsHasPumped,0)}catch(e){}",
                null,
            )
            if (count > 0) {
                activity.longToast("已附加 $count 个分享文件")
            }
        }
    }

    /**
     * Stages one or more files picked/captured inside QuickAskOverlayActivity into the cache dir on a
     * worker thread, populating [pendingShareFileUris] and cached local [pendingOverlayLocalFiles]
     * so we can inject them directly into Gemini via DataTransfer (Paste/Drop/FileInput) with
     * FileChooser fallback.
     */
    @Volatile var pendingOverlayLocalFiles: List<Triple<File, String, String>> = emptyList()
    private val stageOverlayToken = AtomicLong(0L)

    fun stageOverlayFiles(fileUris: List<Uri>, onReady: (Boolean) -> Unit) {
        val myStageToken = stageOverlayToken.incrementAndGet()
        val tokenRef = stageOverlayToken
        thread(name = "overlay-file-copy", isDaemon = true) {
            val stagedUris = mutableListOf<Uri>()
            val localItems = mutableListOf<Triple<File, String, String>>()
            for (uri in fileUris) {
                if (myStageToken != tokenRef.get()) return@thread
                try {
                    val mime = activity.contentResolver.getType(uri) ?: FileNames.DEFAULT_MIME
                    val copy = copyToCache(uri, mime, allowInternalFileProvider = true)
                    if (copy != null && copy.length() > 0L) {
                        val resolvedMime = if ('/' in mime && mime != "*/*" && mime != FileNames.DEFAULT_MIME) {
                            mime
                        } else {
                            FileNames.mimeForName(copy.name) ?: FileNames.DEFAULT_MIME
                        }
                        val optimizedImg = ImageCompressor.compressFileIfNeeded(activity, copy, copy.name, resolvedMime)
                        val optimizedVid = if (optimizedImg.wasCompressed) {
                            null
                        } else {
                            VideoCompressor.compressFileIfNeeded(
                                activity,
                                optimizedImg.file,
                                optimizedImg.name,
                                optimizedImg.mime,
                            ) { myStageToken != tokenRef.get() }
                        }
                        val optimizedOff = if (optimizedImg.wasCompressed || optimizedVid?.wasCompressed == true || myStageToken != tokenRef.get()) {
                            null
                        } else {
                            OfficeCompressor.compressFileIfNeeded(
                                activity,
                                optimizedImg.file,
                                optimizedImg.name,
                                optimizedImg.mime,
                            ) { myStageToken != tokenRef.get() }
                        }
                        if (myStageToken != tokenRef.get()) {
                            if (optimizedVid?.wasCompressed == true) {
                                runCatching {
                                    val p = optimizedVid.file.parentFile
                                    optimizedVid.file.delete()
                                    p?.delete()
                                }
                            }
                            if (optimizedOff?.wasCompressed == true) runCatching { optimizedOff.file.delete() }
                            return@thread
                        }
                        val finalFile = optimizedVid?.takeIf { it.wasCompressed }?.file
                            ?: optimizedOff?.takeIf { it.wasCompressed }?.file
                            ?: optimizedImg.file
                        val finalName = optimizedVid?.takeIf { it.wasCompressed }?.name
                            ?: optimizedOff?.takeIf { it.wasCompressed }?.name
                            ?: optimizedImg.name
                        val finalMime = optimizedVid?.takeIf { it.wasCompressed }?.mime
                            ?: optimizedOff?.takeIf { it.wasCompressed }?.mime
                            ?: optimizedImg.mime
                        if ((optimizedVid?.wasCompressed == true || optimizedOff?.wasCompressed == true) && copy != finalFile) {
                            runCatching { copy.delete() }
                        }
                        stagedUris.add(FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", finalFile))
                        localItems.add(Triple(finalFile, finalName, finalMime))
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "stageOverlayFiles item failed: $uri", t)
                }
            }
            if (myStageToken != tokenRef.get()) return@thread
            val ok = stagedUris.isNotEmpty()
            activity.runOnUiThread {
                if (myStageToken != tokenRef.get() || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (ok) {
                    pendingShareFileUris = stagedUris.toTypedArray()
                    pendingShareFileUri = stagedUris.first()
                    pendingOverlayLocalFiles = localItems
                    pendingShareReceivedAt = SystemClock.elapsedRealtime()
                }
                onReady(ok)
            }
        }
    }

    /**
     * Streams staged overlay files (base64 chunks) into `window.__webminiPendingFiles` on the main
     * WebView without blocking the UI thread, then invokes [onPumped] on the UI thread.
     */
    fun pumpOverlayFilesToWebView(onPumped: (Boolean) -> Unit) {
        val items = pendingOverlayLocalFiles
        val webView = activity.webViewOrNull
        if (items.isEmpty() || webView == null || activity.isFinishing || activity.isDestroyed) {
            onPumped(false)
            return
        }
        pendingOverlayLocalFiles = emptyList()
        val token = ++currentDropToken

        thread(name = "overlay-b64-encode", isDaemon = true) {
            // If ANY file or the batch total exceeds MAX_OVERLAY_INJECT_BYTES, hand the ENTIRE batch
            // over via WebView's native FileChooser stream (zero base64 RAM spike, supports 100MB-2GB files).
            val totalBatchBytes = items.sumOf { runCatching { it.first.length() }.getOrDefault(0L) }
            if (totalBatchBytes <= 0L || totalBatchBytes > MAX_OVERLAY_INJECT_BYTES || items.any { it.first.length() <= 0L }) {
                activity.runOnUiThread {
                    if (token == currentDropToken && !activity.isFinishing && !activity.isDestroyed) {
                        onPumped(false)
                    }
                }
                return@thread
            }

            val encoded = mutableListOf<Triple<String, String, String>>()
            for ((file, name, mime) in items) {
                try {
                    val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                    encoded.add(Triple(name, mime, b64))
                } catch (t: Throwable) {
                    Log.w(TAG, "pumpOverlayFiles encode failed for $name", t)
                    encoded.clear()
                    break
                }
            }
            activity.runOnUiThread {
                if (token != currentDropToken || activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) {
                    onPumped(false)
                    return@runOnUiThread
                }
                if (encoded.isEmpty()) {
                    onPumped(false)
                    return@runOnUiThread
                }

                fun pumpFile(fileIdx: Int) {
                    if (token != currentDropToken || activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) {
                        onPumped(false)
                        return
                    }
                    if (fileIdx >= encoded.size) {
                        onPumped(true)
                        return
                    }
                    val (name, mime, b64) = encoded[fileIdx]
                    val initJs = "window.__webminiPendingFiles.push({name:${JSONObject.quote(name)},mime:${JSONObject.quote(mime)},b64:''});"
                    fun pumpChunk(offset: Int) {
                        if (token != currentDropToken || activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) {
                            onPumped(false)
                            return
                        }
                        if (offset >= b64.length) {
                            pumpFile(fileIdx + 1)
                            return
                        }
                        val end = minOf(offset + FILE_CHUNK_CHARS, b64.length)
                        val chunk = b64.substring(offset, end)
                        webView.evaluateJavascript(
                            "window.__webminiPendingFiles[$fileIdx].b64+='$chunk';",
                        ) { pumpChunk(end) }
                    }
                    webView.evaluateJavascript(initJs) { pumpChunk(0) }
                }

                webView.evaluateJavascript("window.__webminiPendingFiles=[];") {
                    pumpFile(0)
                }
            }
        }
    }

    /**
     * Copies [uri] into the cache dir under a sanitized, non-colliding name.
     * If [uri] already points to a non-empty file inside our own shared cache folder
     * (e.g. camera captures or quick-edited images), reuses it directly instead of
     * opening FileOutputStream on the same path (which would truncate it to 0 bytes).
     */
    private fun copyToCache(uri: Uri, mime: String?, allowInternalFileProvider: Boolean = false): File? {
        if (!"content".equals(uri.scheme, ignoreCase = true)) {
            Log.w(TAG, "Rejected non-content share URI scheme: ${uri.scheme}")
            return null
        }
        val authority = uri.authority?.substringAfterLast('@')?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val isOwnFileProvider = authority.equals("${activity.packageName}.fileprovider", ignoreCase = true)
        val isOwnUidProvider = isOwnFileProvider ||
            runCatching { activity.packageManager.resolveContentProvider(authority, 0) }
                .getOrNull()?.applicationInfo?.uid == android.os.Process.myUid()
        if (isOwnUidProvider && !allowInternalFileProvider) {
            Log.w(TAG, "Rejected external share URI pointing to own-UID provider: $authority")
            return null
        }

        val dir = CacheCleaner.sharedFilesDir(activity)
        val dirCanon = runCatching { dir.canonicalPath }.getOrNull()

        // Fast path: already a trusted internal FileProvider URI backed by our own sharedFilesDir (camera / edited image).
        if (allowInternalFileProvider && isOwnFileProvider && dirCanon != null) {
            val seg = uri.lastPathSegment?.substringAfterLast('/')
            if (!seg.isNullOrEmpty()) {
                val existing = File(dir, seg)
                val existingCanon = runCatching { existing.canonicalPath }.getOrNull()
                if (existingCanon != null &&
                    existingCanon.startsWith(dirCanon + File.separator) &&
                    existing.isFile &&
                    existing.length() > 0L
                ) {
                    return existing
                }
            }
        }

        var name = "shared_file_${System.currentTimeMillis()}"
        val originalName = displayNameOf(uri)
        if (!originalName.isNullOrEmpty()) {
            // The display name comes from the sharing app's provider and must never be trusted as a path.
            name = FileNames.sanitizeShared(originalName)
        } else {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            if (!ext.isNullOrEmpty()) name += ".$ext"
        }

        // Write into a unique temp file first so we can NEVER truncate a source file in place,
        // then move to a non-colliding final name (safe for multiple same-named attachments).
        val tmp = File(dir, ".staging_${System.nanoTime()}.tmp")
        val input = activity.contentResolver.openInputStream(uri) ?: return null
        try {
            input.use { source ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = source.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_SHARE_COPY_BYTES) {
                            throw java.io.IOException("Shared file exceeds 250MB limit")
                        }
                        output.write(buf, 0, n)
                    }
                }
            }
            if (tmp.length() <= 0L) {
                tmp.delete()
                return null
            }
            val out = uniqueFileIn(dir, name)
            return if (tmp.renameTo(out)) out else tmp
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun uniqueFileIn(dir: File, desiredName: String): File {
        var candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate
        val dot = desiredName.lastIndexOf('.')
        val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        for (i in 1..999) {
            candidate = File(dir, "${base}_$i$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${base}_${System.nanoTime()}$ext")
    }

    private fun displayNameOf(uri: Uri): String? {
        var result: String? = null
        if (uri.scheme == "content") {
            activity.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) result = cursor.getString(idx)
                }
            }
        }
        return result ?: uri.lastPathSegment
    }

    /**
     * Tells the page's focus guard that a share is in progress, so it lets the
     * composer take focus for the next few seconds.
     */
    fun markShareActive() {
        val webView = activity.webViewOrNull ?: return
        if (activity.isFinishing) return
        webView.evaluateJavascript("try{window.__webminiShareActiveUntil=Date.now()+6000;}catch(e){}", null)
    }

    /**
     * Starts the share pipelines that were deferred because the page was still loading.
     * Called from both the DOM-ready signal and onPageFinished. Whichever comes first
     * wins: the flags are cleared synchronously on the UI thread before the async wait
     * begins, so a second call does nothing and a file cannot be attached twice.
     */
    fun kickPendingSharePipelines() {
        if (pendingMultiShareAutoAttach) {
            pendingMultiShareAutoAttach = false
            waitForComposerReady(25_000, ::dispatchMultiShareBatch)
        }
        if (pendingAutoAttach) {
            pendingAutoAttach = false
            // Without a base64 payload (file too large) only the manual "+ → Files" path remains.
            if (pendingFileB64 != null) waitForComposerReady(25_000, ::runFileDropSequence)
        }
        if (pendingAutoFocusText) {
            pendingAutoFocusText = false
            waitForComposerReady(25_000, ::settleComposerAfterAutoAttach)
        }
    }

    /**
     * Polls the page until the SPA has really loaded, then runs [action].
     *
     * Ready means the composer exists and is visible (or one of
     * [SiteConfig.READY_MARKER_SELECTORS] is, when the site has any), or the page has
     * had no DOM mutation for 2 s and no fetch/XHR start for 1.5 s (trackers
     * installed at document start in `window.__webminiLoad`). [maxMs] is a safety
     * net: when it passes, [action] runs anyway.
     */
    private var currentDropToken = 0L

    /** Cancels any in-flight async file-drop chunk pumping (call from onPageStarted / onDestroy). */
    fun cancelPendingDrop() {
        currentDropToken++
    }

    fun waitForComposerReady(maxMs: Int, action: () -> Unit) {
        if (activity.webViewOrNull == null || activity.isFinishing || activity.isDestroyed) return
        val deadline = SystemClock.elapsedRealtime() + maxMs
        lateinit var tick: Runnable
        tick = Runnable {
            val webView = activity.webViewOrNull
            if (webView == null || activity.isFinishing || activity.isDestroyed) return@Runnable
            webView.evaluateJavascript(COMPOSER_READY_JS) { result ->
                if (activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) return@evaluateJavascript
                val signal = parseJsString(result).orEmpty()
                if (signal.startsWith("ready") || SystemClock.elapsedRealtime() >= deadline) {
                    action()
                } else {
                    webView.postDelayed(tick, COMPOSER_POLL_MS)
                }
            }
        }
        tick.run()
    }

    private fun parseJsString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
    }

    /**
     * Feeds the pending shared file into the site's composer via async serial callbacks
     * (192 KB chunks) so the UI thread is never flooded by synchronous IPC calls.
     */
    fun runFileDropSequence() {
        val webView = activity.webViewOrNull ?: return
        val b64 = pendingFileB64
        val name = pendingFileName
        val mime = pendingFileMime ?: FileNames.DEFAULT_MIME
        if (activity.isFinishing || activity.isDestroyed || b64 == null || name == null) return
        pendingFileB64 = null // consumed

        val token = ++currentDropToken
        fun isStillValid(): Boolean =
            token == currentDropToken &&
                !activity.isFinishing &&
                !activity.isDestroyed &&
                webView === activity.webViewOrNull

        fun pumpChunk(start: Int) {
            if (!isStillValid()) return
            if (start >= b64.length) {
                lastFileInjectionAt = SystemClock.elapsedRealtime()
                webView.evaluateJavascript(fileDropScript(name, mime), null)
                for (delayMs in longArrayOf(500, 1500, 2500)) {
                    webView.postDelayed({ if (isStillValid()) settleComposerAfterAutoAttach() }, delayMs)
                }
                for (delayMs in longArrayOf(800, 2000)) {
                    webView.postDelayed({ if (isStillValid()) showKeyboardForComposer() }, delayMs)
                }
                return
            }
            val end = minOf(start + FILE_CHUNK_CHARS, b64.length)
            webView.evaluateJavascript(
                "(function(){window.__webminiFileB64=(window.__webminiFileB64||'')+'${b64.substring(start, end)}';})();",
            ) {
                pumpChunk(end)
            }
        }

        webView.evaluateJavascript("window.__webminiFileB64='';") {
            pumpChunk(0)
        }
    }

    private fun fileDropScript(name: String, mime: String): String = """
        (function () {
          try {
            window.__webminiShareActiveUntil = Date.now() + 6000;
            var b64 = window.__webminiFileB64 || '';
            window.__webminiFileB64 = null;
            var AB = window.${WebAppBridge.NAME};
            if (!b64) { if (AB && AB.onFileDropResult) AB.onFileDropResult(false, 'no data'); return; }
            var bin = atob(b64);
            var n = bin.length;
            var bytes = new Uint8Array(n);
            for (var i = 0; i < n; i++) bytes[i] = bin.charCodeAt(i);
            var file = new File([bytes], ${JSONObject.quote(name)}, {type: ${JSONObject.quote(mime)}});
            var dt = new DataTransfer();
            dt.items.add(file);
            var el = $COMPOSER_LOOKUP_JS;
            var input = null;
            try {
              var inputs = document.querySelectorAll('input[type=file]');
              if (inputs.length) input = inputs[0];
            } catch (e) {}
            if (input) {
              try { input.files = dt.files; } catch (e) {
                try { Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'files').set.call(input, dt.files); } catch (e2) {}
              }
              try { input.dispatchEvent(new Event('input', {bubbles: true})); } catch (e) {}
              try { input.dispatchEvent(new Event('change', {bubbles: true})); } catch (e) {}
              if (el) { try { el.focus({preventScroll: true}); } catch (e) {} }
              if (AB && AB.onFileDropResult) AB.onFileDropResult(true, 'input ' + n + ' bytes');
              return;
            }
            if (!el) { if (AB && AB.onFileDropResult) AB.onFileDropResult(false, 'no composer'); return; }
            try { el.dispatchEvent(new DragEvent('dragenter', {bubbles: true, cancelable: true, dataTransfer: dt})); } catch (e) {}
            try { el.dispatchEvent(new DragEvent('dragover', {bubbles: true, cancelable: true, dataTransfer: dt})); } catch (e) {}
            try { el.dispatchEvent(new DragEvent('drop', {bubbles: true, cancelable: true, dataTransfer: dt})); } catch (e) {}
            try { document.dispatchEvent(new DragEvent('dragend', {bubbles: true, cancelable: true})); } catch (e) {}
            try { document.dispatchEvent(new DragEvent('dragleave', {bubbles: true, cancelable: true})); } catch (e) {}
            try { el.focus({preventScroll: true}); } catch (e) {}
            setTimeout(function () {
              try { document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true})); } catch (e) {}
              try { document.dispatchEvent(new KeyboardEvent('keyup', {key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true})); } catch (e) {}
              try { el.focus({preventScroll: true}); } catch (e) {}
            }, 350);
            if (AB && AB.onFileDropResult) AB.onFileDropResult(true, 'dropped ' + n + ' bytes');
          } catch (e) {
            try { var AB2 = window.${WebAppBridge.NAME}; if (AB2 && AB2.onFileDropResult) AB2.onFileDropResult(false, String(e)); } catch (e2) {}
          }
        })();
    """.trimIndent()

    /** Bridge callback: the page accepted or rejected the injected file. */
    fun handleFileDropResult(ok: Boolean, detail: String?) {
        Log.i(TAG, "drop result: ${if (ok) "ok" else "failed"} $detail")
        if (ok) {
            // Attached. Clear manual-fallback Uris so they cannot hijack a later chooser.
            pendingShareFileUri = null
            pendingShareFileUris = null
        } else if (pendingShareFileUri != null) {
            activity.longToast("Couldn't attach automatically — tap + and choose Files")
        }
    }

    /**
     * Focuses the composer so a pending attachment commits and pasted text lands.
     * Focus only, no click: an earlier selector matched the "+" attach button.
     * [COMPOSER_LOOKUP_JS] matches editable elements only.
     */
    fun settleComposerAfterAutoAttach() {
        val webView = activity.webViewOrNull ?: return
        if (activity.isFinishing) return
        val script = """
            (function () {
              try {
                window.__webminiShareActiveUntil = Date.now() + 6000;
                var el = $COMPOSER_LOOKUP_JS;
                var AB = window.${WebAppBridge.NAME};
                if (!el) { try { if (AB && AB.debugLog) AB.debugLog('composer NOT FOUND'); } catch (e) {} return; }
                try { if (AB && AB.debugLog) AB.debugLog('composer focus: ' + (el.id || el.getAttribute('data-testid') || el.tagName)); } catch (e) {}
                try { el.focus({preventScroll: true}); } catch (e) { try { el.focus(); } catch (e2) {} }
                try { el.dispatchEvent(new Event('focus', {bubbles: true})); } catch (e) {}
                try { el.dispatchEvent(new Event('focusin', {bubbles: true})); } catch (e) {}
              } catch (e) {}
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
        // JavaScript focus alone does not reliably bring up the Android keyboard, and the
        // site only commits a pending attachment while the composer is focused.
        showKeyboardForComposer()
    }

    /** Shows the soft keyboard for the WebView's composer. */
    fun showKeyboardForComposer() {
        try {
            val webView = activity.webViewOrNull ?: return
            if (activity.isFinishing) return
            webView.requestFocus()
            (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT)
        } catch (t: Throwable) {
            Log.e(TAG, "showKeyboardForComposer failed", t)
        }
    }

    companion object {
        private const val TAG = SiteConfig.LOG_TAG
        private const val LOG_PREVIEW_CHARS = 80
        private const val MAX_INJECT_BYTES = 50L * 1024 * 1024
        private const val MAX_OVERLAY_INJECT_BYTES = 20L * 1024 * 1024
        private const val MAX_SHARE_COPY_BYTES = 250L * 1024 * 1024
        private const val MAX_MULTI_SHARE_FILES = 10
        private const val FILE_CHUNK_CHARS = 196_608
        private const val COMPOSER_POLL_MS = 700L

        /** A JavaScript expression that evaluates to the composer element, or null. */
        private val COMPOSER_LOOKUP_JS = SiteConfig.composerLookupJs()

        /** Evaluates to 'ready|..' or 'wait|..' (or a boolean when the load trackers are missing). */
        private val COMPOSER_READY_JS = """
            (function () {
              var box = $COMPOSER_LOOKUP_JS;
              var el = !!box;
              var markers = ${SiteConfig.readyMarkersJs()};
              function vis(e) {
                try { var r = e && e.getClientRects(); return !!(r && r.length && r[0].height > 0 && r[0].width > 0); }
                catch (x) { return false; }
              }
              var mk = false;
              if (markers.length === 0) {
                mk = vis(box);
              } else {
                for (var i = 0; i < markers.length && !mk; i++) {
                  try { mk = vis(document.querySelector(markers[i])); } catch (x) {}
                }
              }
              var L = window.__webminiLoad;
              if (!L) return el ? 'ready|nol' : 'wait|nol';
              var now = Date.now();
              var domAge = now - L.lastMut, netAge = now - L.lastStart;
              return (el && (mk || (domAge > 2000 && netAge > 1500)))
                ? 'ready|' + domAge + '|' + netAge : 'wait|' + domAge + '|' + netAge;
            })();
        """.trimIndent()

        /** How long after a share the file chooser may hand over the pending file. */
        const val SHARE_ATTACH_WINDOW_MS = 60_000L
    }
}
