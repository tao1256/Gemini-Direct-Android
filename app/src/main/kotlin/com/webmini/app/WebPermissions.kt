package com.webmini.app

import android.Manifest
import android.util.Log
import android.webkit.PermissionRequest
import android.widget.Toast
import androidx.core.app.ActivityCompat

/**
 * Handles the site's camera and microphone requests:
 *  - only for allowlisted origins,
 *  - the missing Android permission is requested at runtime,
 *  - only what the user actually approved is granted.
 */
internal class WebPermissions(private val activity: MainActivity) {

    private var pending: PermissionRequest? = null

    fun handle(request: PermissionRequest) {
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            try {
                val origin = request.origin
                if (!"https".equals(origin?.scheme, ignoreCase = true) || !NavigationPolicy.isSiteHost(origin?.host)) {
                    request.denyQuietly()
                    return@runOnUiThread
                }
                val missing = request.resources
                    .mapNotNull(::androidPermissionFor)
                    .filterNot(activity::hasPermission)
                    .distinct()
                if (missing.isEmpty()) {
                    grant(request)
                } else {
                    pending?.denyQuietly()
                    pending = request
                    ActivityCompat.requestPermissions(activity, missing.toTypedArray(), RequestCodes.MEDIA_FOR_WEB)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "onPermissionRequest failed", t)
                // Never leave the page waiting on an unanswered request.
                if (pending === request) pending = null
                request.denyQuietly()
            }
        }
    }

    fun onRequestPermissionsResult(requestCode: Int) {
        if (requestCode != RequestCodes.MEDIA_FOR_WEB) return
        val request = pending ?: return
        pending = null
        grant(request)
    }

    /**
     * The page canceled its pending request (navigation, reload, or a newer
     * request replaced it). Drop the reference so the system permission answer
     * cannot be handed to a request the WebView no longer owns.
     */
    fun cancel(request: PermissionRequest) {
        if (pending === request || pending == request) pending = null
    }

    /** The activity is being destroyed: answer the open request so the page is not left hanging. */
    fun release() {
        pending?.denyQuietly()
        pending = null
    }

    private fun grant(request: PermissionRequest) {
        val resources = request.resources
        val granted = resources.filter { resource ->
            androidPermissionFor(resource)?.let(activity::hasPermission) == true
        }
        try {
            if (granted.isEmpty()) {
                request.deny()
                if (resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) {
                    toast(R.string.mic_permission_denied)
                }
            } else {
                request.grant(granted.toTypedArray())
            }
        } catch (t: Throwable) {
            Log.e(TAG, "grantWebPermissionRequest failed", t)
        }
    }

    private fun toast(messageRes: Int) {
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            Toast.makeText(activity, messageRes, Toast.LENGTH_LONG).show()
        }
    }

    private fun androidPermissionFor(resource: String): String? = when (resource) {
        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
        else -> null
    }

    private fun PermissionRequest.denyQuietly() {
        try {
            deny()
        } catch (ignored: Throwable) {
            // The request may already be answered or its WebView gone.
        }
    }

    private companion object {
        const val TAG = SiteConfig.LOG_TAG
    }
}
