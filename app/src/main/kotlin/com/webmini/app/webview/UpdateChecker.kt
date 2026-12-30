package com.webmini.app.webview

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.util.Log
import com.webmini.app.EmbeddedProxyManager
import com.webmini.app.LocalNotifier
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
 * - Enforces a 120 MB download cap and REQUIRES a valid GitHub API SHA-256 asset digest; a
 *   release asset without one is never auto-installed.
 * - After the mandatory SHA-256 digest check, the downloaded APK must also match this app's
 *   package name and signing certificate (dual verification).
 */
object UpdateChecker {

    private const val TAG = "UpdateChecker"
    private const val REPO_API = "https://api.github.com/repos/${SiteConfig.RELEASES_REPO}/releases"
    private val USER_AGENT: String get() = SiteConfig.UPDATER_USER_AGENT
    private const val APK_ASSET = "app-release.apk"
    private const val MAX_REDIRECTS = 6
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L
    private const val UPDATE_CACHE_DIR = "update_apks"
    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val downloading = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val notifLock = Any()

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    @Volatile
    private var downloadThread: Thread? = null

    @Volatile
    var currentStatusText: String = ""
        private set

    @Volatile
    var currentVersionLabel: String = ""
        private set

    @Volatile
    private var pendingCompletedApk: File? = null

    interface DownloadListener {
        fun onStatusChanged(statusText: String)
        fun onFinished(apkFile: File?, errorMessage: String?, wasCancelled: Boolean)
    }

    @Volatile
    private var downloadListener: DownloadListener? = null

    fun isDownloading(): Boolean = downloading.get()

    fun setDownloadListener(listener: DownloadListener?) {
        downloadListener = listener
    }

    fun consumeCompletedApk(): File? {
        val apk = pendingCompletedApk
        pendingCompletedApk = null
        return apk?.takeIf { it.isFile && it.length() > 100_000L }
    }

    fun cancelDownload(context: Context? = null) {
        synchronized(notifLock) {
            if (downloading.get()) {
                cancelled.set(true)
            }
            context?.let { LocalNotifier.cancelUpdateDownloadNotification(it.applicationContext) }
        }
        if (!downloading.get()) return
        currentStatusText = "正在取消下载…"
        downloadListener?.onStatusChanged(currentStatusText)
        val conn = activeConnection
        val worker = downloadThread
        thread(name = "update-apk-cancel", isDaemon = true) {
            runCatching { conn?.disconnect() }
            runCatching { worker?.interrupt() }
        }
    }

    private fun postProgressNotificationIfActive(appCtx: Context, versionLabel: String, percent: Int, statusText: String) {
        synchronized(notifLock) {
            if (!cancelled.get() && downloading.get()) {
                LocalNotifier.showUpdateDownloadProgress(appCtx, versionLabel, percent, statusText)
            }
        }
    }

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
     * into `cacheDir/update_apks/`, enforces the GitHub API SHA-256 digest (missing or malformed
     * digests abort the install), then verifies the APK package name and signing certificate
     * before invoking the listener on a worker thread.
     */
    fun downloadApkViaProxy(
        context: Context,
        asset: ReleaseAssetInfo,
        versionLabel: String,
    ) {
        if (!downloading.compareAndSet(false, true)) {
            downloadListener?.onStatusChanged(currentStatusText.ifEmpty { "已有更新包正在下载中，请稍候" })
            return
        }
        cancelled.set(false)
        pendingCompletedApk = null
        currentVersionLabel = versionLabel
        currentStatusText = "正在通过内置代理下载 v$versionLabel（0%）…"
        downloadListener?.onStatusChanged(currentStatusText)
        EmbeddedProxyManager.cancelIdleStop()

        val appCtx = context.applicationContext
        postProgressNotificationIfActive(appCtx, versionLabel, 0, currentStatusText)
        val worker = thread(name = "update-apk-download", isDaemon = true) {
            var tmpFile: File? = null
            var lastNotifTimeMs = 0L
            var lastNotifPct = -1
            try {
                val dir = File(appCtx.cacheDir, UPDATE_CACHE_DIR).apply { if (!exists()) mkdirs() }
                val safeVer = versionLabel.replace(Regex("[^A-Za-z0-9._-]"), "_").take(24).ifEmpty { "latest" }
                val targetFile = File(dir, "Gemini-v$safeVer.apk")
                tmpFile = File(dir, "Gemini-v$safeVer.apk.tmp")

                val primaryProxy = EmbeddedProxyManager.javaProxy()
                val attempts = if (primaryProxy != Proxy.NO_PROXY) {
                    // Retry once over embedded proxy before falling back to direct network.
                    listOf(primaryProxy, primaryProxy, Proxy.NO_PROXY)
                } else {
                    listOf(Proxy.NO_PROXY)
                }

                var lastErr = "下载失败"
                for ((attemptIdx, proxy) in attempts.withIndex()) {
                    if (cancelled.get()) break
                    try {
                        runCatching { tmpFile.delete() }
                        if (attemptIdx == 1 && proxy != Proxy.NO_PROXY) {
                            currentStatusText = "内置代理连接波动，正在自动重试 v$versionLabel…"
                            downloadListener?.onStatusChanged(currentStatusText)
                            postProgressNotificationIfActive(appCtx, versionLabel, 0, currentStatusText)
                        } else if (attemptIdx > 0 && proxy == Proxy.NO_PROXY) {
                            currentStatusText = "正在尝试直连下载 v$versionLabel…"
                            downloadListener?.onStatusChanged(currentStatusText)
                            postProgressNotificationIfActive(appCtx, versionLabel, 0, currentStatusText)
                        }
                        downloadStreamed(asset.downloadUrl, proxy, tmpFile) { pct ->
                            if (!cancelled.get()) {
                                val via = if (proxy != Proxy.NO_PROXY) "内置代理" else "直连"
                                currentStatusText = "正在通过${via}下载 v$versionLabel（$pct%）…"
                                downloadListener?.onStatusChanged(currentStatusText)
                                val nowMs = android.os.SystemClock.elapsedRealtime()
                                if (pct >= 100 || lastNotifPct < 0 || pct - lastNotifPct >= 2 || nowMs - lastNotifTimeMs >= 500L) {
                                    lastNotifPct = pct
                                    lastNotifTimeMs = nowMs
                                    postProgressNotificationIfActive(appCtx, versionLabel, pct, currentStatusText)
                                }
                            }
                        }
                        if (cancelled.get()) break

                        currentStatusText = "正在校验 v$versionLabel 完整性与签名…"
                        downloadListener?.onStatusChanged(currentStatusText)
                        postProgressNotificationIfActive(appCtx, versionLabel, 100, currentStatusText)

                        val hashErr = validateExpectedSha256(asset.expectedSha256)
                        if (hashErr != null) {
                            runCatching { tmpFile.delete() }
                            finishDownload(appCtx, null, hashErr, false)
                            return@thread
                        }
                        val expectedHash = asset.expectedSha256.orEmpty().trim()
                        val actualHash = sha256Of(tmpFile)
                        if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                            runCatching { tmpFile.delete() }
                            finishDownload(appCtx, null, "安装包 SHA-256 校验失败，已中止安装", false)
                            return@thread
                        }

                        val sigErr = verifyApkPackageAndSignature(appCtx, tmpFile)
                        if (sigErr != null) {
                            runCatching { tmpFile.delete() }
                            finishDownload(appCtx, null, sigErr, false)
                            return@thread
                        }

                        if (targetFile.exists()) targetFile.delete()
                        if (!tmpFile.renameTo(targetFile)) {
                            tmpFile.copyTo(targetFile, overwrite = true)
                            tmpFile.delete()
                        }
                        finishDownload(appCtx, targetFile, null, false)
                        return@thread
                    } catch (t: Throwable) {
                        runCatching { tmpFile.delete() }
                        if (cancelled.get()) break
                        Log.w(TAG, "APK download attempt #$attemptIdx failed (proxy=${proxy != Proxy.NO_PROXY}): ${t.javaClass.simpleName}")
                        lastErr = t.message ?: t.javaClass.simpleName
                    }
                }
                if (cancelled.get()) {
                    runCatching { tmpFile?.delete() }
                    finishDownload(appCtx, null, null, true)
                } else {
                    finishDownload(appCtx, null, lastErr, false)
                }
            } finally {
                activeConnection = null
                downloadThread = null
                downloading.set(false)
                cancelled.set(false)
                // Only schedule idle proxy stop AFTER download has completely ended.
                if (downloadListener == null && !com.webmini.app.MainActivity.isCurrentlyForeground() && EmbeddedProxyManager.isRunning()) {
                    EmbeddedProxyManager.scheduleIdleStop(15_000L)
                }
            }
        }
        downloadThread = worker
    }

    private fun finishDownload(appCtx: Context, apkFile: File?, errorMessage: String?, wasCancelled: Boolean) {
        currentStatusText = when {
            wasCancelled -> "已取消下载"
            apkFile != null -> "v$currentVersionLabel 下载完成，正在调起系统安装器…"
            else -> "下载失败：${errorMessage ?: "请检查网络或切换节点后重试"}"
        }
        synchronized(notifLock) {
            if (wasCancelled || apkFile == null) {
                LocalNotifier.cancelUpdateDownloadNotification(appCtx)
            }
        }
        val listener = downloadListener
        if (listener != null) {
            if (apkFile != null) {
                synchronized(notifLock) { LocalNotifier.cancelUpdateDownloadNotification(appCtx) }
            }
            listener.onFinished(apkFile, errorMessage, wasCancelled)
        } else if (apkFile != null && !wasCancelled) {
            // User left Settings while downloading; keep APK ready for instant install on return
            // and show a tap-to-install completion notification.
            pendingCompletedApk = apkFile
            synchronized(notifLock) {
                if (!cancelled.get()) {
                    LocalNotifier.showUpdateDownloadComplete(appCtx, currentVersionLabel)
                }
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
        var currentUri = URI(REPO_API)
        for (hop in 0..MAX_REDIRECTS) {
            requireAllowedGitHubUrl(currentUri)
            val conn = URL(currentUri.toASCIIString()).openConnection(proxy) as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location")?.trim()
                    if (loc.isNullOrEmpty()) throw IllegalStateException("GitHub API 重定向地址为空（HTTP $code）")
                    if (hop == MAX_REDIRECTS) throw IllegalStateException("GitHub API 重定向次数过多")
                    currentUri = currentUri.resolve(loc)
                    continue
                }
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub API HTTP $code")
                }
                conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > 1024 * 1024) {
                            throw IllegalStateException("GitHub API 响应体积超限（>1MB）")
                        }
                        out.write(buf, 0, n)
                    }
                    return out.toString("UTF-8")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("GitHub API 重定向次数过多")
    }

    private fun downloadStreamed(
        startUrl: String,
        proxy: Proxy,
        outFile: File,
        onProgress: (Int) -> Unit,
    ) {
        var currentUri = URI(startUrl)
        val isDirect = (proxy == Proxy.NO_PROXY)
        for (hop in 0..MAX_REDIRECTS) {
            if (cancelled.get()) throw java.io.InterruptedIOException("cancelled")
            requireAllowedGitHubUrl(currentUri)
            val conn = URL(currentUri.toASCIIString()).openConnection(proxy) as HttpURLConnection
            activeConnection = conn
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = if (isDirect) 8_000 else 15_000
                conn.readTimeout = if (isDirect) 15_000 else 35_000
                conn.setRequestProperty("User-Agent", USER_AGENT)
                val code = conn.responseCode
                if (cancelled.get()) throw java.io.InterruptedIOException("cancelled")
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
                            if (cancelled.get()) throw java.io.InterruptedIOException("cancelled")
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
                if (activeConnection === conn) activeConnection = null
                conn.disconnect()
            }
        }
        throw IllegalStateException("下载失败")
    }

    internal fun requireAllowedGitHubUrl(uri: URI) {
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

    /**
     * Mandatory self-update digest gate: auto-install is only allowed when GitHub's release API
     * supplied a well-formed 64-hex SHA-256 digest for the asset. Returns an error message when
     * the digest is missing or malformed (users are sent to GitHub Releases to verify manually),
     * or null when [expectedHash] is usable.
     */
    internal fun validateExpectedSha256(expectedHash: String?): String? {
        val trimmed = expectedHash?.trim()
        if (trimmed.isNullOrEmpty() || !SHA256_HEX_REGEX.matches(trimmed)) {
            return "发布页缺少有效的安装包 SHA-256 摘要，已中止自动安装（请前往 GitHub Releases 手动核验）"
        }
        return null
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

    /**
     * Second verification layer (after the mandatory SHA-256 digest check): always verifies that
     * the downloaded APK belongs to this app's packageName and is signed with the same signing
     * certificate as the currently installed APK.
     */
    @Suppress("DEPRECATION")
    private fun verifyApkPackageAndSignature(appCtx: Context, apkFile: File): String? {
        return try {
            val pm = appCtx.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
                ?: return "安装包解析失败或已损坏，已中止安装"
            if (archiveInfo.packageName != appCtx.packageName) {
                return "安装包应用标识不匹配（${archiveInfo.packageName}），已中止安装"
            }
            val installedInfo = pm.getPackageInfo(appCtx.packageName, flags)
            val installedCerts = extractSignerDigests(installedInfo)
            val archiveCerts = extractSignerDigests(archiveInfo)
            if (installedCerts.isEmpty() || archiveCerts.isEmpty()) {
                return "无法校验安装包签名证书，已中止安装"
            }
            if (installedCerts.intersect(archiveCerts).isEmpty()) {
                return "安装包签名证书与当前应用不一致，已中止安装"
            }
            null
        } catch (t: Throwable) {
            Log.w(TAG, "verifyApkPackageAndSignature failed", t)
            "安装包签名校验失败，已中止安装"
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSignerDigests(info: PackageInfo): Set<String> {
        val sigs: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo
            if (si == null) {
                emptyList()
            } else {
                buildList {
                    si.apkContentsSigners?.let { addAll(it) }
                    si.signingCertificateHistory?.let { addAll(it) }
                }
            }
        } else {
            info.signatures?.toList().orEmpty()
        }
        if (sigs.isEmpty()) return emptySet()
        return sigs.map { sig ->
            val md = MessageDigest.getInstance("SHA-256")
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    internal fun resolveAsset(release: JSONObject): ReleaseAssetInfo {
        val defaultPage = "https://github.com/${SiteConfig.RELEASES_REPO}/releases"
        val rawPage = if (!release.isNull("html_url")) release.optString("html_url", "").trim() else ""
        val page = if (rawPage.isNotEmpty()) {
            runCatching {
                val u = URI(rawPage)
                requireAllowedGitHubUrl(u)
                rawPage
            }.getOrDefault(defaultPage)
        } else {
            defaultPage
        }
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
