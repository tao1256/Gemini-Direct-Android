package com.webmini.app.webview

import android.content.Context
import android.util.Log
import com.webmini.app.EmbeddedProxyManager
import com.webmini.app.SiteConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.FilenameFilter
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Checks GitHub releases and downloads signed APK updates over the in-app embedded proxy
 * (so users without an external Clash/VPN can still check and install updates seamlessly).
 *
 * Security invariants:
 * - Strictly allows HTTPS requests to `github.com` / `api.github.com` / `*.githubusercontent.com`
 *   (re-verified on every redirect hop).
 * - Enforces a 120 MB download cap and verifies the GitHub API SHA-256 asset digest when present.
 */
object UpdateChecker {

    private const val TAG = "UpdateChecker"
    private const val REPO_API = "https://api.github.com/repos/${SiteConfig.RELEASES_REPO}/releases"
    private const val USER_AGENT = SiteConfig.UPDATER_USER_AGENT
    private const val APK_ASSET = "app-release.apk"
    private const val MAX_REDIRECTS = 6
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L
    private const val UPDATE_CACHE_DIR = "update_apks"
    private val downloading = AtomicBoolean(false)

    fun isDownloading(): Boolean = downloading.get()

    data class ReleaseAssetInfo(
        val downloadUrl: String,
        val pageUrl: String,
        val fileName: String,
        val expectedSha256: String?,
        val isDirectApk: Boolean,
    )

    fun interface Callback {
        fun onResult(
            updateAvailable: Boolean,
            latestVersion: String,
            asset: ReleaseAssetInfo?,
            errorMessage: String?,
        )
    }

    /**
     * Fetches GitHub releases over the active embedded proxy (falling back to system network if
     * embedded core is not running) and compares the latest stable tag with [currentVersion].
     */
    @JvmStatic
    fun checkForUpdates(currentVersion: String, cb: Callback) {
        thread(name = "update-check", isDaemon = true) {
            val releases = try {
                JSONArray(fetchJsonWithProxyFallback())
            } catch (e: Exception) {
                Log.e(TAG, "checkForUpdates failed", e)
                cb.onResult(false, currentVersion, null, e.message ?: e.javaClass.simpleName)
                return@thread
            }
            if (releases.length() == 0) {
                cb.onResult(false, currentVersion, null, "暂无已发布版本")
                return@thread
            }
            val latest = (0 until releases.length())
                .mapNotNull { releases.optJSONObject(it) }
                .firstOrNull { !it.optBoolean("prerelease", false) && !it.optBoolean("draft", false) }
            if (latest == null) {
                cb.onResult(false, currentVersion, null, null)
                return@thread
            }
            val latestVersion = normalizeVersion(latest.optString("tag_name", ""))
            val asset = resolveAsset(latest)
            cb.onResult(compareVersions(latestVersion, currentVersion) > 0, latestVersion, asset, null)
        }
    }

    /**
     * Downloads the release APK via [EmbeddedProxyManager.javaProxy] (with system-network fallback)
     * into `cacheDir/update_apks/`, verifies its SHA-256 digest when provided by GitHub, and invokes
     * [onComplete] on a worker thread.
     */
    fun downloadApkViaProxy(
        context: Context,
        asset: ReleaseAssetInfo,
        versionLabel: String,
        onProgress: (percent: Int) -> Unit,
        onComplete: (apkFile: File?, errorMessage: String?) -> Unit,
    ) {
        if (!downloading.compareAndSet(false, true)) {
            onComplete(null, "已有更新包正在下载中，请稍候")
            return
        }
        val appCtx = context.applicationContext
        thread(name = "update-apk-download", isDaemon = true) {
            try {
                val dir = File(appCtx.cacheDir, UPDATE_CACHE_DIR).apply { if (!exists()) mkdirs() }
                val safeVer = versionLabel.replace(Regex("[^A-Za-z0-9._-]"), "_").take(24).ifEmpty { "latest" }
                val targetFile = File(dir, "Gemini-v$safeVer.apk")
                val tmpFile = File(dir, "Gemini-v$safeVer.apk.tmp")

                val primaryProxy = EmbeddedProxyManager.javaProxy()
                val proxiesToTry = if (primaryProxy != Proxy.NO_PROXY) {
                    listOf(primaryProxy, Proxy.NO_PROXY)
                } else {
                    listOf(Proxy.NO_PROXY)
                }

                var lastErr = "下载失败"
                for (proxy in proxiesToTry) {
                    try {
                        runCatching { tmpFile.delete() }
                        downloadStreamed(asset.downloadUrl, proxy, tmpFile, onProgress)

                        val expectedHash = asset.expectedSha256
                        if (!expectedHash.isNullOrBlank()) {
                            val actualHash = sha256Of(tmpFile)
                            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                                runCatching { tmpFile.delete() }
                                onComplete(null, "安装包 SHA-256 校验失败，已中止安装")
                                return@thread
                            }
                        }

                        if (targetFile.exists()) targetFile.delete()
                        if (!tmpFile.renameTo(targetFile)) {
                            tmpFile.copyTo(targetFile, overwrite = true)
                            tmpFile.delete()
                        }
                        onComplete(targetFile, null)
                        return@thread
                    } catch (t: Throwable) {
                        runCatching { tmpFile.delete() }
                        Log.w(TAG, "APK download attempt failed (proxy=${proxy != Proxy.NO_PROXY}): ${t.javaClass.simpleName}")
                        lastErr = t.message ?: t.javaClass.simpleName
                    }
                }
                onComplete(null, lastErr)
            } finally {
                downloading.set(false)
            }
        }
    }

    /** Cleans up old cached update APKs older than 24 hours. */
    fun sweepUpdateCache(context: Context) {
        val dir = File(context.applicationContext.cacheDir, UPDATE_CACHE_DIR)
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        runCatching {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.lastModified() < cutoff) f.delete()
            }
        }
    }

    private fun fetchJsonWithProxyFallback(): String {
        val proxy = EmbeddedProxyManager.javaProxy()
        return if (proxy != Proxy.NO_PROXY) {
            try {
                downloadJson(proxy)
            } catch (firstErr: Exception) {
                Log.w(TAG, "Update check via embedded proxy failed, trying direct fallback: ${firstErr.message}")
                downloadJson(Proxy.NO_PROXY)
            }
        } else {
            downloadJson(Proxy.NO_PROXY)
        }
    }

    private fun downloadJson(proxy: Proxy): String {
        val conn = URL(REPO_API).openConnection(proxy) as HttpURLConnection
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub API HTTP $code")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadStreamed(
        startUrl: String,
        proxy: Proxy,
        outFile: File,
        onProgress: (Int) -> Unit,
    ) {
        var currentUri = URI(startUrl)
        for (hop in 0..MAX_REDIRECTS) {
            requireAllowedGitHubUrl(currentUri)
            val conn = URL(currentUri.toASCIIString()).openConnection(proxy) as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 45_000
                conn.setRequestProperty("User-Agent", USER_AGENT)
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location")?.trim()
                    if (loc.isNullOrEmpty()) throw IllegalStateException("重定向地址为空（HTTP $code）")
                    if (hop == MAX_REDIRECTS) throw IllegalStateException("重定向次数过多")
                    currentUri = currentUri.resolve(loc)
                    continue
                }
                if (code !in 200..299) {
                    throw IllegalStateException("服务器返回 HTTP $code")
                }
                val contentLen = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    conn.contentLengthLong
                } else {
                    conn.contentLength.toLong()
                }
                if (contentLen > MAX_APK_BYTES) {
                    throw IllegalStateException("安装包体积异常超过上限")
                }

                var total = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { fos ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_APK_BYTES) {
                                throw IllegalStateException("安装包体积超过 120 MB 上限")
                            }
                            fos.write(buf, 0, n)
                            if (contentLen > 0L) {
                                val pct = ((total * 100L) / contentLen).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
                if (total < 100_000L) {
                    throw IllegalStateException("下载的安装包不完整")
                }
                onProgress(100)
                return
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("下载失败")
    }

    private fun requireAllowedGitHubUrl(uri: URI) {
        if (!"https".equals(uri.scheme, ignoreCase = true)) {
            throw SecurityException("仅允许 HTTPS 下载链接")
        }
        val host = uri.host?.trim()?.trimEnd('.')?.lowercase().orEmpty()
        val allowed = host == "github.com" ||
            host.endsWith(".github.com") ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
        if (!allowed) {
            throw SecurityException("拒绝非 GitHub 官方域名的更新跳转：$host")
        }
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun resolveAsset(release: JSONObject): ReleaseAssetInfo {
        val page = release.optString("html_url", "https://github.com/${SiteConfig.RELEASES_REPO}/releases")
        val assets = release.optJSONArray("assets")
        if (assets != null) {
            var fallback: ReleaseAssetInfo? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (url.isEmpty() || !name.endsWith(".apk", ignoreCase = true)) continue
                val rawDigest = asset.optString("digest", "").trim()
                val sha = if (rawDigest.startsWith("sha256:", ignoreCase = true)) {
                    rawDigest.substring(7).trim().takeIf { it.length == 64 }
                } else {
                    null
                }
                val info = ReleaseAssetInfo(
                    downloadUrl = url,
                    pageUrl = page,
                    fileName = name,
                    expectedSha256 = sha,
                    isDirectApk = true,
                )
                if (name == APK_ASSET || name.startsWith("Gemini-v", ignoreCase = true)) {
                    return info
                }
                if (fallback == null) fallback = info
            }
            if (fallback != null) return fallback
        }
        return ReleaseAssetInfo(
            downloadUrl = page,
            pageUrl = page,
            fileName = "",
            expectedSha256 = null,
            isDirectApk = false,
        )
    }

    @JvmStatic
    fun findDownloadedApk(context: Context): File? =
        context.getExternalFilesDir(null)
            ?.listFiles(FilenameFilter { _, name -> name.startsWith("v") && name.endsWith(".apk") })
            ?.firstOrNull()

    /** "v6.18-release" -> "6.18", "v6.18" -> "6.18", "6.18" -> "6.18". */
    @JvmStatic
    fun normalizeVersion(tag: String?): String {
        var t = tag.orEmpty().trim()
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1)
        val dash = t.indexOf('-')
        if (dash > 0) t = t.substring(0, dash)
        return t.trim()
    }

    /** Compares dotted version numbers component by component. Missing components count as 0. */
    @JvmStatic
    fun compareVersions(a: String, b: String): Int {
        val left = normalizeVersion(a).split('.')
        val right = normalizeVersion(b).split('.')
        for (i in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrNull(i)?.let(::leadingNumber) ?: 0
            val r = right.getOrNull(i)?.let(::leadingNumber) ?: 0
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    private fun leadingNumber(s: String): Int = s.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
}
