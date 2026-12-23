package com.webmini.app

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log

/**
 * The share target of the app: a transparent trampoline that moves a share into
 * Webmini's own task. The manifest declares ACTION_SEND (text and files) and
 * ACTION_PROCESS_TEXT here, not on MainActivity.
 *
 * Why it exists: some OEM share paths launch the target INSIDE the sender's task,
 * which gives a non-root task, the wrong recents identity and back-navigation into
 * the sender. Re-launching with NEW_TASK straight from MainActivity.onCreate does not
 * work either: that activity has no window yet and is not resumed, and several OEM
 * task managers then create the target task but never bring it to the foreground
 * (the text is copied and the "paste it" toast appears, but Webmini never opens).
 * A MainActivity created in the sender's task also paints its own launch window
 * (black in dark mode) over the sender while the share hops on, so MainActivity must
 * not be the share target at all.
 *
 * The relay waits until it is RESUMED, meaning our process is the foreground app with
 * a window, and only then forwards the share to MainActivity with
 * FLAG_ACTIVITY_NEW_TASK. A start from a resumed activity brings the task to the front
 * on every Android version and OEM. An existing instance receives the share in
 * onNewIntent; a cold start boots normally in its own task.
 *
 * Files: a shared file's URI grant arrives with the intent that started this relay
 * (its ClipData and FLAG_GRANT_READ_URI_PERMISSION). The forward copies the ClipData
 * and keeps that flag, so MainActivity receives the grant itself. Every other launch
 * flag of the incoming intent is dropped (a sender may set FORWARD_RESULT,
 * CLEAR_TASK and the like, which must never reach MainActivity).
 *
 * Fail-safe: if forwarding fails, shared text is copied to the clipboard so the
 * share is never silently lost; a shared file gets a toast.
 *
 * Manifest: transparent theme (nothing flashes), noHistory, taskAffinity=""
 * (can never spawn a task of its own). excludeFromRecents is deliberately NOT set:
 * the relay lives in the SENDER's task, and that flag would hide the sender from
 * Recents.
 */
class ShareRelayActivity : Activity() {

    private var forwarded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Re-created after a process death mid-hop: do not forward a second time.
        if (savedInstanceState != null) forwarded = true
    }

    override fun onResume() {
        super.onResume()
        if (forwarded) {
            finish()
            return
        }
        forwarded = true
        try {
            shareIntent?.let { original ->
                val isFileShare = original.action == Intent.ACTION_SEND_MULTIPLE || (
                    original.action == Intent.ACTION_SEND &&
                        !(original.type?.startsWith("text/") == true && original.getStringExtra(Intent.EXTRA_TEXT) != null)
                    )
                val safeClip = sanitizeExternalShareClipData(original)
                if (isFileShare && safeClip == null && original.getStringExtra(Intent.EXTRA_TEXT).isNullOrEmpty()) {
                    Log.w(TAG, "Blocked unsafe external share URI in ShareRelayActivity")
                    reportForwardFailure()
                    finish()
                    return
                }
                // Explicit component: the share intent may be implicit, and it must
                // never be re-resolved through the chooser.
                val forward = Intent(original)
                    .setComponent(ComponentName(this, MainActivity::class.java))
                    .setFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                    .addFlags(original.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(EXTRA_RELAUNCHED, true)
                forward.removeExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN)
                forward.removeExtra(EXTRA_SHARE_INTENT)
                if (safeClip != null) {
                    forward.clipData = safeClip
                    forward.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (original.action == Intent.ACTION_SEND_MULTIPLE) {
                        val list = ArrayList<Uri>(safeClip.itemCount)
                        for (i in 0 until safeClip.itemCount) {
                            safeClip.getItemAt(i)?.uri?.let(list::add)
                        }
                        forward.putParcelableArrayListExtra(Intent.EXTRA_STREAM, list)
                    } else if (safeClip.itemCount == 1) {
                        forward.putExtra(Intent.EXTRA_STREAM, safeClip.getItemAt(0).uri)
                    } else {
                        forward.removeExtra(Intent.EXTRA_STREAM)
                    }
                } else {
                    forward.clipData = null
                    forward.removeExtra(Intent.EXTRA_STREAM)
                }
                startActivity(forward)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "share relay forward failed", t)
            reportForwardFailure()
        }
        finish()
    }

    /**
     * The share intent: the one the system started this relay with, or the original
     * intent that MainActivity wrapped into [EXTRA_SHARE_INTENT] when it relays a
     * share that reached it inside the sender's task (only trusted with a valid internal token).
     */
    private val shareIntent: Intent?
        @Suppress("DEPRECATION")
        get() {
            val token = intent.getStringExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN)
            val trustedInternal = !token.isNullOrBlank() && token == getOrCreateInternalIntentToken()
            val candidate = if (trustedInternal) {
                intent.getParcelableExtra<Intent>(EXTRA_SHARE_INTENT) ?: intent
            } else {
                intent
            }
            return candidate.takeIf {
                it.action == Intent.ACTION_SEND ||
                    it.action == Intent.ACTION_SEND_MULTIPLE ||
                    it.action == Intent.ACTION_PROCESS_TEXT
            }
        }

    private fun isSafeExternalShareUri(uri: Uri): Boolean {
        if (!"content".equals(uri.scheme, ignoreCase = true)) return false
        val authority = uri.authority?.substringAfterLast('@')?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (authority.equals("$packageName.fileprovider", ignoreCase = true)) return false
        val provider = runCatching { packageManager.resolveContentProvider(authority, 0) }.getOrNull()
        if (provider?.applicationInfo?.uid == android.os.Process.myUid()) return false
        return true
    }

    @Suppress("DEPRECATION")
    private fun sanitizeExternalShareClipData(original: Intent): ClipData? {
        val uris = ArrayList<Uri>()
        val clip = original.clipData
        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                if (uris.size >= MAX_EXTERNAL_SHARE_FILES) break
                clip.getItemAt(i)?.uri?.takeIf(::isSafeExternalShareUri)?.let(uris::add)
            }
        }
        if (uris.isEmpty()) {
            if (original.action == Intent.ACTION_SEND_MULTIPLE) {
                original.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                    ?.asSequence()
                    ?.filter(::isSafeExternalShareUri)
                    ?.take(MAX_EXTERNAL_SHARE_FILES)
                    ?.forEach(uris::add)
            } else {
                val single = original.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (single != null) {
                    if (isSafeExternalShareUri(single)) uris.add(single)
                } else {
                    original.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                        ?.asSequence()
                        ?.filter(::isSafeExternalShareUri)
                        ?.take(MAX_EXTERNAL_SHARE_FILES)
                        ?.forEach(uris::add)
                }
            }
        }
        if (uris.isEmpty()) return null
        val sanitized = ClipData.newRawUri("shared", uris[0])
        for (i in 1 until uris.size) {
            sanitized.addItem(ClipData.Item(uris[i]))
        }
        return sanitized
    }

    /** Degraded mode when forwarding failed: copy the text, or tell the user the file did not arrive. */
    private fun reportForwardFailure() {
        val original = shareIntent ?: return
        val hasStream = original.action == Intent.ACTION_SEND_MULTIPLE || original.streamUri() != null
        val text = if (!hasStream) extractText(original) else null
        if (text != null) {
            copyShareToClipboard(text)
        } else {
            longToast("Couldn't open the share in ${getString(R.string.app_name)}")
        }
    }

    @Suppress("DEPRECATION")
    private fun buildClipDataFromExtras(original: Intent): ClipData? {
        val single = original.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (single != null) {
            return ClipData.newRawUri("shared", single)
        }
        val list = original.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        if (!list.isNullOrEmpty()) {
            val clip = ClipData.newRawUri("shared", list[0])
            for (i in 1 until list.size) {
                clip.addItem(ClipData.Item(list[i]))
            }
            return clip
        }
        return null
    }

    private fun extractText(intent: Intent): String? = when (intent.action) {
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
        Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
        else -> null
    }

    companion object {
        private const val TAG = SiteConfig.LOG_TAG
        private const val MAX_EXTERNAL_SHARE_FILES = 10

        /** Extra carrying the original share intent, when MainActivity relays a misplaced share. */
        const val EXTRA_SHARE_INTENT = "share_intent"

        /** Loop guard understood by MainActivity's redirect check. */
        const val EXTRA_RELAUNCHED = "_webmini_relaunched"
    }
}
