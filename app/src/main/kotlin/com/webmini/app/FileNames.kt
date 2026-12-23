package com.webmini.app

import android.util.Log
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import java.net.URLDecoder
import java.util.Locale

/** File-name helpers shared by downloads and shared files. */
object FileNames {

    private const val TAG = SiteConfig.LOG_TAG
    /** Generic type used when nothing better is known. */
    const val DEFAULT_MIME = "application/octet-stream"

    private const val MAX_NAME_BYTES = 200

    private val ILLEGAL_CHARS = Regex("[/\\\\\\u0000\\r\\n:*?\"<>|]")

    /** RFC 5987 form: filename*=UTF-8''informe%202026.pdf */
    private val DISPOSITION_EXTENDED = Regex(
        "filename\\*=\\s*(?:utf-8|iso-8859-1)?''([^;]+)",
        RegexOption.IGNORE_CASE,
    )

    /** Plain form: filename="x.pdf" (quotes optional, trailing parameters allowed). */
    private val DISPOSITION_PLAIN = Regex(
        "filename=\\s*(?:UTF-8'')?\"?([^\";]+)\"?",
        RegexOption.IGNORE_CASE,
    )

    /** MimeTypeMap misses some of these (docx, md) on a number of devices. */
    private val MIME_EXTENSIONS = mapOf(
        "application/pdf" to "pdf",
        "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "text/markdown" to "md",
        "text/x-markdown" to "md",
        "text/plain" to "txt",
        "text/html" to "html",
        "text/csv" to "csv",
        "application/json" to "json",
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/svg+xml" to "svg",
    )

    /** Replaces path separators, control & FAT illegal chars, and caps UTF-8 length at 200 bytes preserving extension. */
    fun sanitize(name: String): String {
        val cleaned = name.replace(ILLEGAL_CHARS, "_").trim()
        if (cleaned.isEmpty() || cleaned.all { it == '.' }) return "download"

        val dot = cleaned.lastIndexOf('.')
        var base = cleaned
        var ext = ""
        if (dot > 0) {
            val candExt = cleaned.substring(dot)
            val candExtBytes = candExt.toByteArray(Charsets.UTF_8).size
            if (candExt.length in 2..16 && candExtBytes <= 32 && MAX_NAME_BYTES - candExtBytes >= 1) {
                base = cleaned.substring(0, dot)
                ext = candExt
            }
        }

        val maxBaseBytes = MAX_NAME_BYTES - ext.toByteArray(Charsets.UTF_8).size
        val truncatedBase = truncateUtf8Safe(base, maxBaseBytes)
        val result = (truncatedBase.ifEmpty { "download" }) + ext
        return if (result.all { it == '.' }) "download" else result
    }

    /** Truncates [s] to at most [maxBytes] UTF-8 bytes without splitting UTF-16 surrogate pairs. */
    private fun truncateUtf8Safe(s: String, maxBytes: Int): String {
        if (s.toByteArray(Charsets.UTF_8).size <= maxBytes) return s
        val sb = StringBuilder(s.length)
        var used = 0
        var i = 0
        while (i < s.length) {
            val cp = Character.codePointAt(s, i)
            val charCount = Character.charCount(cp)
            val cpBytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + cpBytes > maxBytes) break
            sb.append(s, i, i + charCount)
            used += cpBytes
            i += charCount
        }
        return sb.toString()
    }

    /** Sanitizes a provider-supplied display name for use inside the cache directory. */
    fun sanitizeShared(name: String): String =
        sanitize(name).trimStart('.').ifEmpty { "shared_file" }

    /**
     * The file name from a Content-Disposition header, or null if it has none.
     * RFC 5987 filename* wins over the plain token. Both are percent-decoded,
     * and '+' is kept literal (URLDecoder would turn it into a space).
     */
    fun fromDisposition(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrEmpty()) return null
        try {
            DISPOSITION_EXTENDED.find(contentDisposition)?.let { match ->
                return URLDecoder.decode(match.groupValues[1].trim().replace("+", "%2B"), "UTF-8")
            }
            DISPOSITION_PLAIN.find(contentDisposition)?.let { match ->
                val name = match.groupValues[1].trim()
                if (!name.contains('%')) return name
                return runCatching { URLDecoder.decode(name.replace("+", "%2B"), "UTF-8") }
                    .getOrDefault(name)
            }
        } catch (e: Exception) {
            Log.w(TAG, "fromDisposition failed", e)
        }
        return null
    }

    /** Best file name for a download: Content-Disposition first, then the URL and MIME type. */
    fun fromDownload(url: String?, contentDisposition: String?, mimeType: String?): String {
        val fromHeader = fromDisposition(contentDisposition)?.let(::sanitize)
        if (!fromHeader.isNullOrEmpty()) return fromHeader
        return sanitize(URLUtil.guessFileName(url, contentDisposition, mimeType))
    }

    private val SAFE_MIME_SHAPE = Regex("[\\w.+-]+/[\\w.+-]+")
    private const val MAX_SAFE_MIME_LENGTH = 100

    /** Sanitizes an untrusted MIME string to a short valid token or [DEFAULT_MIME]. */
    fun safeMime(mime: String?): String {
        val m = mime?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return if (m.length <= MAX_SAFE_MIME_LENGTH && SAFE_MIME_SHAPE.matches(m)) m else DEFAULT_MIME
    }

    /** The MIME type in the header of a data URL ("data:image/png;base64,..."), or [DEFAULT_MIME]. */
    fun mimeOfDataUrl(dataUrl: String): String {
        val trimmed = dataUrl.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return DEFAULT_MIME
        val comma = trimmed.indexOf(',').takeIf { it >= 0 } ?: trimmed.length
        val raw = trimmed.substring("data:".length, comma).substringBefore(';').trim()
        return safeMime(raw)
    }

    /** File extension (without the dot) for [mime], or null if unknown. */
    fun extensionForMime(mime: String?): String? {
        if (mime == null) return null
        val type = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
        return MIME_EXTENSIONS[type] ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
    }

    /** MIME type for a filename/extension (covers Office & Markdown types missing from some Android ROMs). */
    fun mimeForName(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return null
        return MIME_EXTENSIONS.entries.firstOrNull { it.value == ext }?.key
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }
}
