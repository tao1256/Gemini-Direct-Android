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
 *  - A file is copied to the cache dir and kept as the pending file URI: the
 *    site's own "+ → upload" flow is answered by the file chooser with that file,
 *    without showing the system picker. With [SiteConfig.SHARE_AUTO_ATTACH] the file
 *    is also attached automatically by feeding it to the composer as an HTML5 drop
 *    (base64 "drop injection"). Gemini runs without that: only the one-tap flow.
 *
 * The fallback is a transaction: it is only handed to the MAIN WebView's
 * chooser and only within [SHARE_ATTACH_WINDOW_MS] of the staging timestamp.
 * A stale share can therefore never attach to a much later picker, and a popup
 * can never consume it.
 *
 * URI permission boundary: external `content://` URIs are only readable while the
 * temporary read grant attached to the incoming Intent is alive. [ShareRelayActivity]
 * forwards shares to [MainActivity] and MUST keep passing the original
 * `ClipData + Intent.FLAG_GRANT_READ_URI_PERMISSION` through. Once the file has been
 * copied into `CacheCleaner.sharedFilesDir(activity)` and re-exposed through this
 * app's [FileProvider], later access no longer depends on the external grant.
 *
 * Concurrency: all pending-share state lives in the immutable snapshot store
 * [PendingShareStore] (see [PendingShareState]); no mutable pending field is shared
 * across threads.
 */
class ShareHandler(private val activity: MainActivity) {

    /** Atomic, immutable-snapshot store for all pending-share state. */
    internal val store = PendingShareStore()

    /**
     * Forgets everything a share left pending: the manual-attach Uri, the queued
     * pipelines and the base64 payload (up to about 67 MB of text for a 50 MiB file).
     * Runs when the activity is destroyed and when the attach window is seen expired.
     * onStop clears only the Uri, so a quick switch away and back during a cold-start
     * share still attaches.
     */
    fun clearPending() {
        store.clearPending()
    }

    /**
     * Clears only the pending shared file URI list (used by `MainActivity.onStop()`).
     * With [preserveIfSafeModeValid] a still-valid (not expired) file list is kept for
     * the safe-mode manual attach flow; `autoFocusText` and the last-injection timestamp
     * are always preserved.
     */
    fun clearPendingFilesOnly(preserveIfSafeModeValid: Boolean = false) {
        store.clearPendingFilesOnly(preserveIfSafeModeValid)
    }

    /** Drops cached overlay local-file references without clearing pending fileUris. */
    fun clearOverlayLocalFiles() {
        store.clearOverlayLocalFiles()
    }

    /** Invalidates any in-flight QuickAsk overlay file staging worker. */
    fun cancelOverlayStaging() {
        store.cancelOverlayStaging()
    }

    /** Atomically decides what the main WebView's file chooser gets. */
    internal fun consumeFilesForChooser(retriggerIgnoreMs: Long): ChooserHandoverResult =
        store.consumeFilesForChooser(retriggerIgnoreMs)

    /** Handles an incoming ACTION_SEND, ACTION_SEND_MULTIPLE, or ACTION_PROCESS_TEXT intent. */
    @Suppress("DEPRECATION")
    fun handleShareIntent(intent: Intent?) {
        // URI permission boundary: any external content:// URI handed to this method is
        // only readable while the incoming Intent's temporary read grant is alive. The
        // relay activity must forward the original ClipData plus
        // FLAG_GRANT_READ_URI_PERMISSION; after copying into our cache dir the file is
        // served through our own FileProvider and no longer depends on that grant.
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
        // New share intent wipes stale state immediately and cancels any in-flight
        // staging/drop, so tapping "+" during a slow copy can never attach old files.
        val token = store.beginStaging(clearPrevious = true)

        var text: String? = null
        var fileUri: Uri? = null
        var fileUris: List<Uri>? = null
        var fileMime: String? = null
        when (action) {
            Intent.ACTION_SEND -> {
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
                    fileUris = uris.toList()
                    fileMime = intent.type ?: "*/*"
                }
            }
            Intent.ACTION_PROCESS_TEXT ->
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        }

        when {
            text != null -> handleSharedText(text)
            !fileUris.isNullOrEmpty() -> handleSharedFiles(fileUris, fileMime, token)
            fileUri != null -> handleSharedFile(fileUri, fileMime, token)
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
                store.markTextQueued()
                webView.loadSiteUrl(SiteConfig.HOME_URL)
            } else {
                waitForComposerReady(20_000, ::settleComposerAfterAutoAttach)
            }
        } else {
            store.markTextQueued()
        }
    }

    /**
     * Copies the shared file into the cache dir on a worker thread, then queues
     * the automatic attach (only with [SiteConfig.SHARE_AUTO_ATTACH]). Files over
     * [MAX_INJECT_BYTES] are not injected, and without auto-attach no file is: the
     * user attaches through "+" and the chooser hands the file over.
     */
    private fun handleSharedFile(fileUri: Uri, mime: String?, token: Long) {
        Log.i(TAG, "handleSharedFile: $fileUri ($mime)")
        thread(name = "share-file-copy", isDaemon = true) {
            var copy: File? = null
            var optimizedImg: ImageCompressor.CompressedFile? = null
            var optimizedVid: VideoCompressor.CompressedVideo? = null
            var optimizedOff: OfficeCompressor.CompressedOffice? = null
            fun stale(): Boolean = token != store.currentStageToken()
            fun cleanupStaged(finalFile: File? = null) {
                deleteQuietly(copy)
                optimizedImg?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                optimizedVid?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                optimizedOff?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                deleteQuietly(finalFile)
            }
            try {
                if (stale()) return@thread
                val copied = copyToCache(fileUri, mime, allowInternalFileProvider = false)
                if (copied == null) {
                    activity.runOnUiThread {
                        if (!stale() && !activity.isFinishing && !activity.isDestroyed) {
                            activity.longToast("Cannot read the shared file")
                        }
                    }
                    return@thread
                }
                copy = copied
                if (stale()) {
                    cleanupStaged()
                    return@thread
                }
                val initialMime = if (mime != null && '/' in mime && mime != "*/*" && mime != "image/*") {
                    mime
                } else {
                    val ext = MimeTypeMap.getFileExtensionFromUrl("file://x/${copied.name}")
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: (mime ?: FileNames.DEFAULT_MIME)
                }
                val img = ImageCompressor.compressFileIfNeeded(activity, copied, copied.name, initialMime)
                optimizedImg = img
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupStaged()
                    return@thread
                }
                val vid = if (img.wasCompressed) {
                    null
                } else {
                    VideoCompressor.compressFileIfNeeded(
                        activity,
                        img.file,
                        img.name,
                        img.mime,
                    ) { stale() || activity.isFinishing || activity.isDestroyed }
                }
                optimizedVid = vid
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupStaged()
                    return@thread
                }
                val off = if (img.wasCompressed || vid?.wasCompressed == true) {
                    null
                } else {
                    OfficeCompressor.compressFileIfNeeded(
                        activity,
                        img.file,
                        img.name,
                        img.mime,
                    ) { stale() || activity.isFinishing || activity.isDestroyed }
                }
                optimizedOff = off
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupStaged()
                    return@thread
                }
                val finalFile = vid?.takeIf { it.wasCompressed }?.file
                    ?: off?.takeIf { it.wasCompressed }?.file
                    ?: img.file
                val finalName = vid?.takeIf { it.wasCompressed }?.name
                    ?: off?.takeIf { it.wasCompressed }?.name
                    ?: img.name
                val resolvedMime = vid?.takeIf { it.wasCompressed }?.mime
                    ?: off?.takeIf { it.wasCompressed }?.mime
                    ?: img.mime
                if ((vid?.wasCompressed == true || off?.wasCompressed == true) && copied != finalFile) {
                    runCatching { copied.delete() }
                    copy = null
                }
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupStaged(finalFile)
                    return@thread
                }
                val sharedUri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", finalFile)
                val b64 = if (SiteConfig.SHARE_AUTO_ATTACH && finalFile.length() < MAX_INJECT_BYTES) {
                    Base64.encodeToString(finalFile.readBytes(), Base64.NO_WRAP)
                } else {
                    null
                }
                if (stale()) {
                    cleanupStaged(finalFile)
                    return@thread
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed || stale()) {
                        cleanupStaged(finalFile)
                        return@runOnUiThread
                    }
                    val deferAutoAttach = b64 != null && !(activity.initialLoadComplete && activity.webViewOrNull != null)
                    val committed = store.commitSingleFile(
                        token = token,
                        uri = sharedUri,
                        receivedAtMs = store.nowMs(),
                        autoAttachSingle = deferAutoAttach,
                        b64 = b64,
                        name = finalName,
                        mime = resolvedMime,
                    )
                    if (!committed) {
                        cleanupStaged(finalFile)
                        return@runOnUiThread
                    }
                    onSharedFileReady(finalName, b64, deferAutoAttach)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "handleSharedFile failed", t)
                cleanupStaged()
                activity.runOnUiThread {
                    if (!stale() && !activity.isFinishing && !activity.isDestroyed) {
                        activity.longToast("Failed to process file: ${t.message}")
                    }
                }
            }
        }
    }

    /** Runs on the UI thread once the single-file share has been committed to [store]. */
    private fun onSharedFileReady(name: String, b64: String?, deferAutoAttach: Boolean) {
        if (b64 != null) {
            // Tapping "+" now would cancel the automatic injection.
            activity.longToast("Please wait — the file will attach automatically")
            if (!deferAutoAttach) {
                waitForComposerReady(25_000, ::runFileDropSequence)
            }
            activity.webViewOrNull?.postDelayed({
                if (store.snapshot().primaryFileUri != null && !activity.isFinishing) {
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
    private fun handleSharedFiles(fileUris: List<Uri>, fallbackMime: String?, token: Long) {
        val capped = fileUris.take(MAX_MULTI_SHARE_FILES)
        Log.i(TAG, "handleSharedFiles: count=${capped.size} ($fallbackMime)")
        thread(name = "share-multi-file-copy", isDaemon = true) {
            val stagedUris = mutableListOf<Uri>()
            val localItems = mutableListOf<StagedLocalFile>()
            fun stale(): Boolean = token != store.currentStageToken()
            fun cleanupBatch() {
                for (item in localItems) deleteQuietly(item.file)
                localItems.clear()
            }
            for (uri in capped) {
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupBatch()
                    return@thread
                }
                var copy: File? = null
                var optimizedImg: ImageCompressor.CompressedFile? = null
                var optimizedVid: VideoCompressor.CompressedVideo? = null
                var optimizedOff: OfficeCompressor.CompressedOffice? = null
                fun cleanupCurrent() {
                    deleteQuietly(copy)
                    optimizedImg?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                    optimizedVid?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                    optimizedOff?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                }
                try {
                    val resolverMime = runCatching { activity.contentResolver.getType(uri) }.getOrNull()
                    val initialHint = resolverMime ?: fallbackMime ?: FileNames.DEFAULT_MIME
                    val copied = copyToCache(uri, initialHint, allowInternalFileProvider = false)
                    if (copied != null && copied.length() > 0L) {
                        copy = copied
                        val resolvedMime = if ('/' in initialHint && initialHint != "*/*" && initialHint != "image/*" && initialHint != FileNames.DEFAULT_MIME) {
                            initialHint
                        } else {
                            FileNames.mimeForName(copied.name) ?: initialHint
                        }
                        val img = ImageCompressor.compressFileIfNeeded(activity, copied, copied.name, resolvedMime)
                        optimizedImg = img
                        if (stale() || activity.isFinishing || activity.isDestroyed) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        val vid = if (img.wasCompressed) {
                            null
                        } else {
                            VideoCompressor.compressFileIfNeeded(
                                activity,
                                img.file,
                                img.name,
                                img.mime,
                            ) { stale() || activity.isFinishing || activity.isDestroyed }
                        }
                        optimizedVid = vid
                        if (stale() || activity.isFinishing || activity.isDestroyed) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        val off = if (img.wasCompressed || vid?.wasCompressed == true) {
                            null
                        } else {
                            OfficeCompressor.compressFileIfNeeded(
                                activity,
                                img.file,
                                img.name,
                                img.mime,
                            ) { stale() || activity.isFinishing || activity.isDestroyed }
                        }
                        optimizedOff = off
                        if (stale() || activity.isFinishing || activity.isDestroyed) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        val finalFile = vid?.takeIf { it.wasCompressed }?.file
                            ?: off?.takeIf { it.wasCompressed }?.file
                            ?: img.file
                        val finalName = vid?.takeIf { it.wasCompressed }?.name
                            ?: off?.takeIf { it.wasCompressed }?.name
                            ?: img.name
                        val finalMime = vid?.takeIf { it.wasCompressed }?.mime
                            ?: off?.takeIf { it.wasCompressed }?.mime
                            ?: img.mime
                        if ((vid?.wasCompressed == true || off?.wasCompressed == true) && copied != finalFile) {
                            runCatching { copied.delete() }
                            copy = null
                        }
                        if (stale() || activity.isFinishing || activity.isDestroyed) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        stagedUris.add(FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", finalFile))
                        localItems.add(StagedLocalFile(finalFile, finalName, finalMime))
                    } else if (copied != null) {
                        deleteQuietly(copied)
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "handleSharedFiles item failed: $uri", t)
                    cleanupCurrent()
                }
            }
            if (stale() || activity.isFinishing || activity.isDestroyed) {
                cleanupBatch()
                return@thread
            }
            activity.runOnUiThread {
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupBatch()
                    return@runOnUiThread
                }
                if (stagedUris.isEmpty()) {
                    activity.longToast("无法读取分享的文件")
                    return@runOnUiThread
                }
                val deferAutoAttach = !(activity.initialLoadComplete && activity.webViewOrNull != null)
                val committed = store.commitMultiFile(
                    token = token,
                    uris = stagedUris,
                    receivedAtMs = store.nowMs(),
                    autoAttachMulti = deferAutoAttach,
                    localItems = localItems,
                )
                if (!committed) {
                    cleanupBatch()
                    return@runOnUiThread
                }
                if (!deferAutoAttach) {
                    waitForComposerReady(25_000, ::dispatchMultiShareBatch)
                }
            }
        }
    }

    private fun dispatchMultiShareBatch() {
        if (activity.isSafeModeEnabled()) {
            val snapshot = store.snapshot()
            val count = store.takeMultiShareCount().coerceAtLeast(snapshot.fileUris.size)
            store.clearOverlayLocalFiles()
            if (activity.isFinishing || activity.isDestroyed) return
            if (count > 0) {
                activity.longToast("安全模式：已接收 $count 个文件，请点击输入框 + 号附加")
            }
            return
        }
        val count = store.takeMultiShareCount().coerceAtLeast(store.snapshot().fileUris.size)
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
     * worker thread, committing the pending file URIs and cached local files into [store] so we
     * can inject them directly into Gemini via DataTransfer (Paste/Drop/FileInput) with FileChooser
     * fallback. Preserves `autoFocusText` and `lastFileInjectionAtMs`.
     */
    fun stageOverlayFiles(fileUris: List<Uri>, onReady: (Boolean) -> Unit) {
        val token = store.beginStaging(clearPrevious = false)
        thread(name = "overlay-file-copy", isDaemon = true) {
            val stagedUris = mutableListOf<Uri>()
            val localItems = mutableListOf<StagedLocalFile>()
            fun stale(): Boolean = token != store.currentStageToken()
            fun cleanupBatch() {
                for (item in localItems) deleteQuietly(item.file)
                localItems.clear()
            }
            for (uri in fileUris) {
                if (stale()) {
                    cleanupBatch()
                    return@thread
                }
                var copy: File? = null
                var optimizedImg: ImageCompressor.CompressedFile? = null
                var optimizedVid: VideoCompressor.CompressedVideo? = null
                var optimizedOff: OfficeCompressor.CompressedOffice? = null
                fun cleanupCurrent() {
                    deleteQuietly(copy)
                    optimizedImg?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                    optimizedVid?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                    optimizedOff?.takeIf { it.wasCompressed }?.let { deleteQuietly(it.file) }
                }
                try {
                    val mime = activity.contentResolver.getType(uri) ?: FileNames.DEFAULT_MIME
                    val copied = copyToCache(uri, mime, allowInternalFileProvider = true)
                    if (copied != null && copied.length() > 0L) {
                        copy = copied
                        val resolvedMime = if ('/' in mime && mime != "*/*" && mime != FileNames.DEFAULT_MIME) {
                            mime
                        } else {
                            FileNames.mimeForName(copied.name) ?: FileNames.DEFAULT_MIME
                        }
                        val img = ImageCompressor.compressFileIfNeeded(activity, copied, copied.name, resolvedMime)
                        optimizedImg = img
                        if (stale()) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        val vid = if (img.wasCompressed) {
                            null
                        } else {
                            VideoCompressor.compressFileIfNeeded(
                                activity,
                                img.file,
                                img.name,
                                img.mime,
                            ) { stale() }
                        }
                        optimizedVid = vid
                        if (stale()) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        val off = if (img.wasCompressed || vid?.wasCompressed == true) {
                            null
                        } else {
                            OfficeCompressor.compressFileIfNeeded(
                                activity,
                                img.file,
                                img.name,
                                img.mime,
                            ) { stale() }
                        }
                        optimizedOff = off
                        if (stale()) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        val finalFile = vid?.takeIf { it.wasCompressed }?.file
                            ?: off?.takeIf { it.wasCompressed }?.file
                            ?: img.file
                        val finalName = vid?.takeIf { it.wasCompressed }?.name
                            ?: off?.takeIf { it.wasCompressed }?.name
                            ?: img.name
                        val finalMime = vid?.takeIf { it.wasCompressed }?.mime
                            ?: off?.takeIf { it.wasCompressed }?.mime
                            ?: img.mime
                        if ((vid?.wasCompressed == true || off?.wasCompressed == true) && copied != finalFile) {
                            runCatching { copied.delete() }
                            copy = null
                        }
                        if (stale()) {
                            cleanupCurrent()
                            cleanupBatch()
                            return@thread
                        }
                        stagedUris.add(FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", finalFile))
                        localItems.add(StagedLocalFile(finalFile, finalName, finalMime))
                    } else if (copied != null) {
                        deleteQuietly(copied)
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "stageOverlayFiles item failed: $uri", t)
                    cleanupCurrent()
                }
            }
            if (stale()) {
                cleanupBatch()
                return@thread
            }
            val ok = stagedUris.isNotEmpty()
            activity.runOnUiThread {
                if (stale() || activity.isFinishing || activity.isDestroyed) {
                    cleanupBatch()
                    return@runOnUiThread
                }
                if (ok) {
                    val committed = store.commitOverlayFiles(
                        token = token,
                        uris = stagedUris,
                        receivedAtMs = store.nowMs(),
                        localItems = localItems,
                    )
                    if (!committed) {
                        cleanupBatch()
                        return@runOnUiThread
                    }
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
        val items = store.snapshot().overlayLocalFiles
        val webView = activity.webViewOrNull
        if (items.isEmpty() || webView == null || activity.isFinishing || activity.isDestroyed) {
            onPumped(false)
            return
        }
        val taken = store.consumeOverlayLocalFiles()
        if (taken.isEmpty()) {
            onPumped(false)
            return
        }
        val token = store.currentDropToken()

        thread(name = "overlay-b64-encode", isDaemon = true) {
            // If ANY file or the batch total exceeds MAX_OVERLAY_INJECT_BYTES, hand the ENTIRE batch
            // over via WebView's native FileChooser stream (zero base64 RAM spike, supports 100MB-2GB files).
            val totalBatchBytes = taken.sumOf { runCatching { it.file.length() }.getOrDefault(0L) }
            if (totalBatchBytes <= 0L || totalBatchBytes > MAX_OVERLAY_INJECT_BYTES || taken.any { it.file.length() <= 0L }) {
                activity.runOnUiThread {
                    if (token == store.currentDropToken() && !activity.isFinishing && !activity.isDestroyed) {
                        onPumped(false)
                    }
                }
                return@thread
            }

            val encoded = mutableListOf<Triple<String, String, String>>()
            for (item in taken) {
                try {
                    val b64 = Base64.encodeToString(item.file.readBytes(), Base64.NO_WRAP)
                    encoded.add(Triple(item.name, item.mime, b64))
                } catch (t: Throwable) {
                    Log.w(TAG, "pumpOverlayFiles encode failed for ${item.name}", t)
                    encoded.clear()
                    break
                }
            }
            activity.runOnUiThread {
                if (token != store.currentDropToken() || activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) {
                    onPumped(false)
                    return@runOnUiThread
                }
                if (encoded.isEmpty()) {
                    onPumped(false)
                    return@runOnUiThread
                }

                fun pumpFile(fileIdx: Int) {
                    if (token != store.currentDropToken() || activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) {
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
                        if (token != store.currentDropToken() || activity.isFinishing || activity.isDestroyed || webView !== activity.webViewOrNull) {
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
     * Best-effort deletion of a staged temp file. Also removes the unique
     * per-compression subfolder (image/video/Office compressors write into
     * `cacheDir/<subdir>/<unique>/`), but never the shared files root itself.
     */
    private fun deleteQuietly(file: File?) {
        if (file == null) return
        runCatching {
            val parent = file.parentFile
            file.delete()
            if (parent == null) return@runCatching
            val sharedDir = runCatching { CacheCleaner.sharedFilesDir(activity) }.getOrNull()
            if (parent == sharedDir || parent.name == CacheFiles.SHARED_DIR) return@runCatching
            val cacheCanon = runCatching { activity.cacheDir.canonicalPath }.getOrNull() ?: return@runCatching
            val parentCanon = runCatching { parent.canonicalPath }.getOrNull() ?: return@runCatching
            if (parentCanon != cacheCanon && parentCanon.startsWith(cacheCanon + File.separator)) {
                parent.delete()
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
        val kicked = store.kickPendingPipelines()
        if (kicked.multi) {
            waitForComposerReady(25_000, ::dispatchMultiShareBatch)
        }
        if (kicked.single) {
            // Without a base64 payload (file too large) only the manual "+ → Files" path remains.
            if (kicked.hasB64) waitForComposerReady(25_000, ::runFileDropSequence)
        }
        if (kicked.focusText) {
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
    /** Cancels any in-flight async file-drop chunk pumping (call from onPageStarted / onDestroy). */
    fun cancelPendingDrop() {
        store.cancelPendingDrop()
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
        if (activity.isFinishing || activity.isDestroyed) return
        val payload = store.consumeSingleDropPayload() ?: return
        val b64 = payload.b64
        val name = payload.name
        val mime = payload.mime
        val token = payload.dropToken

        fun isStillValid(): Boolean =
            token == store.currentDropToken() &&
                !activity.isFinishing &&
                !activity.isDestroyed &&
                webView === activity.webViewOrNull

        fun pumpChunk(start: Int) {
            if (!isStillValid()) return
            if (start >= b64.length) {
                store.markFileInjected(token, store.nowMs())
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
            store.clearFileUrisOnly()
        } else if (store.snapshot().hasFiles) {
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
