package com.webmini.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.core.app.ActivityCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Answers the site's file-input requests (onShowFileChooser) for the main
 * WebView and for popups: a pending shared file, or the system picker with an
 * optional camera entry.
 */
internal class FileChooser(private val activity: MainActivity) {

    private var callback: ValueCallback<Array<Uri>>? = null
    private val inFlightCallback = AtomicReference<ValueCallback<Array<Uri>>?>(null)
    private val sessionToken = AtomicLong(0L)
    private var pendingCameraUri: Uri? = null
    private var pendingCameraFile: File? = null

    /** Track B adopted staged URI armed before `webClients.attachTo(webView)` (R2-SF-02). */
    private var pendingAdoptUri: Uri? = null
    private var pendingAdoptLeaseId: String = ""
    private var pendingAdoptArmedAtMs: Long = 0L

    /** The system picker is waiting for the camera permission prompt. */
    private var waitingForCameraPermission = false

    /**
     * Arms a single pre-staged large file URI handed off from [WebViewPrewarmer] during adoption.
     * Must be called BEFORE `webClients.attachTo(webView)`. Auto-expires after [ADOPT_PENDING_URI_TTL_MS]
     * and always releases its [StagedMediaCache] lease on consume, expiry, or [release] (R2-SF-02).
     */
    fun armAdoptPendingUri(contentUri: Uri, leaseId: String) {
        clearAdoptedPendingUri()
        pendingAdoptUri = contentUri
        pendingAdoptLeaseId = leaseId
        pendingAdoptArmedAtMs = SystemClock.elapsedRealtime()
        Log.i(TAG, "FileChooser: armed adopted pending URI (ttl=${ADOPT_PENDING_URI_TTL_MS}ms)")
    }

    /** Returns true if a Track B adopted staged URI is currently armed and within its 8s TTL. */
    internal fun hasArmedAdoptedUri(): Boolean {
        if (pendingAdoptUri == null) return false
        return isAdoptedUriFresh(pendingAdoptArmedAtMs, SystemClock.elapsedRealtime())
    }

    private fun clearAdoptedPendingUri() {
        val oldLease = pendingAdoptLeaseId
        pendingAdoptUri = null
        pendingAdoptLeaseId = ""
        pendingAdoptArmedAtMs = 0L
        if (oldLease.isNotEmpty()) {
            StagedMediaCache.release(oldLease)
        }
    }

    private fun consumeAdoptedPendingUri(): Uri? {
        val uri = pendingAdoptUri ?: return null
        val armedAt = pendingAdoptArmedAtMs
        clearAdoptedPendingUri()
        val nowMs = SystemClock.elapsedRealtime()
        if (!isAdoptedUriFresh(armedAt, nowMs)) {
            Log.i(TAG, "FileChooser: adopted pending URI expired (age=${nowMs - armedAt}ms > ${ADOPT_PENDING_URI_TTL_MS}ms)")
            return null
        }
        return uri
    }

    /** Returns true: the request is always taken, even if it ends up cancelled. */
    fun open(source: WebView, newCallback: ValueCallback<Array<Uri>>): Boolean {
        sessionToken.incrementAndGet()
        inFlightCallback.getAndSet(null)?.onReceiveValue(null)
        callback?.onReceiveValue(null)
        callback = newCallback

        if (source === activity.webViewOrNull) {
            val adopted = consumeAdoptedPendingUri()
            if (adopted != null) {
                Log.i(TAG, "onShowFileChooser: returning adopted pre-staged file URI")
                // MF-03: Atomically clear any same-batch fileUris in ShareHandler.store and stamp
                // lastFileInjectionAtMs so re-triggers within 4s or manual "+" picks within 60s
                // can never re-upload or hijack the user's picker.
                activity.share.consumeFilesForChooser(RETRIGGER_IGNORE_MS)
                finish(arrayOf(adopted))
                return true
            }
            if (handOverSharedFile()) return true
        }
        // A popup's chooser (an OAuth page, or a popup-embedded input) deliberately skips the
        // pending share: the file was shared to the main composer, and only the main WebView's
        // attach flow may consume it.

        // CAMERA is declared in the manifest, so Android requires the runtime permission to be
        // held before a capture intent starts, or the camera app fails silently. Ask first and
        // show the chooser from the permission result.
        if (!activity.hasPermission(Manifest.permission.CAMERA)) {
            waitingForCameraPermission = true
            ActivityCompat.requestPermissions(
                activity, arrayOf(Manifest.permission.CAMERA), RequestCodes.CAMERA_FOR_CHOOSER
            )
        } else {
            launch(includeCamera = true)
        }
        return true
    }

    /**
     * Gives the pending shared file to the page, but only to the main WebView's
     * attach flow and only inside the share transaction window.
     *
     * @return true if this call answered the chooser request.
     */
    private fun handOverSharedFile(): Boolean {
        val share = activity.share
        when (val res = share.consumeFilesForChooser(RETRIGGER_IGNORE_MS)) {
            ChooserHandoverResult.None -> return false
            ChooserHandoverResult.Expired -> {
                // The transaction is over. Drop the file so it can never hijack this or a later
                // picker, and fall through to the system chooser so the user can still pick manually.
                Log.i(TAG, "pending shared file expired (attach window closed)")
                return false
            }
            ChooserHandoverResult.IgnoredRetrigger -> {
                Log.i(TAG, "ignoring site re-trigger after injection")
                finish(null)
                return true
            }
            is ChooserHandoverResult.Files -> {
                Log.i(TAG, "onShowFileChooser: returning ${res.uris.size} pending shared file(s)")
                finish(res.uris)
                // A quirk of chatgpt.com, the framework's original site: it commits a pending attachment while the composer is focused
                // shortly after the file lands, and drops it about a second later otherwise, so the
                // composer is focused several times inside that window. Gemini does not need it, and
                // the original Webmini never touched focus here.
                if (SiteConfig.SHARE_AUTO_ATTACH) {
                    SETTLE_DELAYS_MS.forEach { delay ->
                        activity.webView.postDelayed(share::settleComposerAfterAutoAttach, delay)
                    }
                }
                return true
            }
        }
    }

    private fun launch(includeCamera: Boolean) {
        val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val cameraIntent = if (includeCamera) createCameraIntent() else null

        val chooser = Intent.createChooser(contentIntent, "Select file")
        if (cameraIntent != null) {
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
        }
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(chooser, RequestCodes.FILE_CHOOSER)
        } catch (e: Exception) {
            Log.e(TAG, "File chooser failed", e)
            forgetCameraFile(delete = true)
            finish(null)
        }
    }

    private fun createCameraIntent(): Intent? = try {
        val file = File(activity.cacheDir, "camera_capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
        pendingCameraUri = uri
        pendingCameraFile = file
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            clipData = android.content.ClipData.newRawUri("photo", uri)
            // Some camera apps re-read the capture for EXIF rotation or thumbnails and crash
            // on a missing read grant, so both are granted.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    } catch (e: Exception) {
        Log.e(TAG, "Camera setup failed", e)
        forgetCameraFile(delete = false)
        null
    }

    /** @return true if the result belonged to the file chooser. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != RequestCodes.FILE_CHOOSER) return false
        if (callback == null) return true

        if (resultCode != Activity.RESULT_OK) {
            forgetCameraFile(delete = true)
            finish(null)
            return true
        }

        val clip = data?.clipData
        val results: Array<Uri>? = when {
            clip != null -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.toTypedArray()
            data?.data != null -> arrayOf(data.data!!)
            // No data means the camera app wrote into our output file.
            else -> pendingCameraUri?.takeIf { pendingCameraFile?.length().let { size -> size != null && size > 0 } }
                ?.also { Log.i(TAG, "Camera capture result: $it") }
                ?.let { arrayOf(it) }
        }
        forgetCameraFile(delete = false)
        if (results == null || results.isEmpty()) {
            finish(results)
            return true
        }
        val allowCompression = activity.isSmartImageCompressEnabled()
        val myToken = sessionToken.incrementAndGet()
        val tokenRef = sessionToken
        val inFlightRef = inFlightCallback
        val pendingCallback = callback
        callback = null
        inFlightRef.set(pendingCallback)
        val appCtx = activity.applicationContext
        val activityRef = java.lang.ref.WeakReference(activity)
        kotlin.concurrent.thread(name = "chooser-media-compress", isDaemon = true) {
            val accepted = mutableListOf<Uri>()
            var hitOverLimit = false
            var hitSecurityBlock = false
            try {
                for (uri in results) {
                    if (myToken != tokenRef.get()) break
                    val staged = StagedMediaCache.acquireOrCompress(
                        context = appCtx,
                        uri = uri,
                        sessionNonce = "chooser_$myToken",
                        allowInternalFileProvider = true,
                        isCancelled = { myToken != tokenRef.get() },
                        allowCompression = allowCompression,
                    )
                    if (staged.leaseId.isNotEmpty()) {
                        // 12-min idle TTL keeps the staged file alive while Chromium streams it.
                        StagedMediaCache.release(staged.leaseId)
                    }
                    when (staged.status) {
                        StagedMediaCache.StagedFileStatus.READY_SMALL,
                        StagedMediaCache.StagedFileStatus.READY_LARGE_STREAM -> {
                            accepted.add(staged.contentUri ?: uri)
                        }
                        StagedMediaCache.StagedFileStatus.OVER_GEMINI_LIMIT,
                        StagedMediaCache.StagedFileStatus.OVER_LOCAL_SOURCE_LIMIT -> {
                            hitOverLimit = true
                        }
                        StagedMediaCache.StagedFileStatus.BLOCKED_SECURITY -> {
                            hitSecurityBlock = true
                        }
                        StagedMediaCache.StagedFileStatus.FAILED -> {
                            // R2-NH-02: only FAILED falls back to the original URI.
                            accepted.add(uri)
                        }
                        StagedMediaCache.StagedFileStatus.CANCELLED -> break
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "FileChooser compression failed; returning original URIs", t)
                if (accepted.isEmpty() && !hitOverLimit && !hitSecurityBlock) {
                    accepted.addAll(results)
                }
            }
            val finalArray: Array<Uri>? = if (accepted.isEmpty()) null else accepted.toTypedArray()
            val act = activityRef.get()
            if (act != null && !act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    if (myToken == tokenRef.get() && inFlightRef.compareAndSet(pendingCallback, null)) {
                        if (!act.isFinishing && !act.isDestroyed) {
                            if (hitOverLimit) {
                                act.longToast(act.getString(R.string.file_exceeds_gemini_limit_toast))
                            } else if (hitSecurityBlock && finalArray == null) {
                                act.longToast("Cannot read the selected file")
                            }
                            pendingCallback?.onReceiveValue(finalArray)
                        } else {
                            pendingCallback?.onReceiveValue(null)
                        }
                    }
                }
            }
        }
        return true
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
        if (requestCode != RequestCodes.CAMERA_FOR_CHOOSER || !waitingForCameraPermission) return
        waitingForCameraPermission = false
        // Show the chooser either way, with the camera entry only if the permission was granted.
        val granted = grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (callback != null) launch(includeCamera = granted)
    }

    /** Drops any pending or in-flight callback cleanly (activity teardown). */
    fun release() {
        sessionToken.incrementAndGet()
        clearAdoptedPendingUri()
        val inFlight = inFlightCallback.getAndSet(null)
        val pending = callback
        callback = null
        inFlight?.onReceiveValue(null)
        if (pending != null && pending !== inFlight) {
            pending.onReceiveValue(null)
        }
    }

    private fun finish(results: Array<Uri>?) {
        callback?.onReceiveValue(results)
        callback = null
    }

    private fun forgetCameraFile(delete: Boolean) {
        if (delete) pendingCameraFile?.takeIf { it.exists() }?.delete()
        pendingCameraUri = null
        pendingCameraFile = null
    }

    internal companion object {
        const val TAG = SiteConfig.LOG_TAG

        /** The site may re-open its file input right after a programmatic attach; that must not attach twice. */
        const val RETRIGGER_IGNORE_MS = 4000L

        /** R2-SF-02: TTL for Track B adopted pending URI before auto-expiring and releasing lease. */
        const val ADOPT_PENDING_URI_TTL_MS = 8_000L

        val SETTLE_DELAYS_MS = longArrayOf(200, 500, 900, 1400)

        /** Pure JVM helper (R2-SF-02): verifies whether an armed Track B URI is still within its 8s TTL. */
        internal fun isAdoptedUriFresh(
            armedAtMs: Long,
            nowMs: Long,
            ttlMs: Long = ADOPT_PENDING_URI_TTL_MS,
        ): Boolean {
            val ageMs = nowMs - armedAtMs
            return ageMs in 0L..ttlMs
        }
    }
}
