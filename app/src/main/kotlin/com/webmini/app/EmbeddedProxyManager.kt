package com.webmini.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the in-app embedded Mihomo (`libmihomo.so`) core and WebView [ProxyController] override.
 *
 * Advantages over external system VPN (Clash Meta):
 * - Zero `VpnService`, zero `tun0`, zero status-bar VPN icon, zero interference with other apps.
 * - Starts in ~60-120ms on an ephemeral `127.0.0.1` loopback port in parallel with WebView init.
 * - Uses native HTTP `CONNECT` domain forwarding (zero `fake-ip`, zero `sniffer` stalls, zero DNS leaks).
 * - Automatically terminates with the app process/cgroup on swipe-kill or after background idle timeout
 *   (0% standby battery, zero `SYSTEM_ALERT_WINDOW` permission required).
 */
internal object EmbeddedProxyManager {

    private const val TAG = SiteConfig.LOG_TAG
    private const val BINARY_NAME = "libmihomo.so"
    private const val STARTUP_TIMEOUT_MS = 3_000L
    private const val POLL_INTERVAL_MS = 25L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { r -> mainHandler.post(r) }
    private val workerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "embedded-proxy-worker").apply { isDaemon = true }
    }

    private val lock = Any()
    private val generation = AtomicLong(0L)
    private var coreProcess: Process? = null

    @Volatile
    var activePort: Int = 0
        private set

    @Volatile
    var activeCtrlPort: Int = 0
        private set

    @Volatile
    private var activeCtrlSecret: String = ""

    @Volatile
    private var lastBoundPort: Int = 0

    internal fun controllerEndpoint(): Pair<Int, String>? = synchronized(lock) {
        val p = activeCtrlPort
        val s = activeCtrlSecret
        val proc = coreProcess
        if (p !in 1024..65535 || s.isEmpty() || proc == null || !isProcessAlive(proc) || activePort <= 0) {
            null
        } else {
            p to s
        }
    }

    @Volatile
    var isWebViewProxyApplied: Boolean = false
        private set

    @Volatile
    var appliedWebViewPort: Int = 0
        private set

    // Accessed on main thread only: deduplicates concurrent setProxyOverride calls for the same port.
    private var applyingWebViewPort: Int = 0
    private var applyingWebViewGen: Long = -1L
    private val pendingApplyCallbacks = mutableListOf<(Boolean) -> Unit>()

    @Volatile
    private var proxyOverridePending: Boolean = false

    @Volatile
    var lastError: String? = null
        private set

    private val idleStopRunnable = Runnable {
        if (com.webmini.app.webview.UpdateChecker.isDownloading()) {
            Log.i(TAG, "EmbeddedProxyManager: update download in progress, deferring idle stop")
            scheduleIdleStop(30_000L)
            return@Runnable
        }
        Log.i(TAG, "EmbeddedProxyManager: idle timeout reached, stopping core to save power")
        stopNow(clearWebView = true)
    }

    /** Pure filesystem check (0ms, NEVER triggers WebViewFactory/Chromium init). */
    fun hasCoreBinary(context: Context): Boolean {
        val libDir = context.applicationInfo.nativeLibraryDir ?: return false
        val bin = File(libDir, BINARY_NAME)
        return bin.isFile && bin.canExecute()
    }

    /**
     * True when the embedded core should handle Gemini's traffic right now:
     * enabled in prefs + binary present + YAML imported + no external system VPN already active.
     * Safe to call BEFORE WebView inflation (does not call WebViewFeature).
     */
    fun shouldUseEmbedded(context: Context): Boolean {
        if (!context.isEmbeddedProxyEnabled()) return false
        if (!EmbeddedProxyConfig.hasConfig(context) && !EmbeddedProxyConfig.ensurePreloadedIfAvailable(context)) {
            return false
        }
        if (!hasCoreBinary(context)) return false
        if (ClashAutoBridge.isVpnActive(context)) return false
        return true
    }

    fun isRunning(): Boolean = synchronized(lock) {
        val p = coreProcess
        p != null && isProcessAlive(p) && activePort > 0
    }

    fun isWebViewProxyBoundToCurrentPort(): Boolean {
        val port = activePort
        return port > 0 && isWebViewProxyApplied && appliedWebViewPort == port && isRunning()
    }

    /** Returns a Java [Proxy] pointing at the active loopback core for native HttpURLConnection requests. */
    fun javaProxy(): Proxy = synchronized(lock) {
        val port = activePort
        val p = coreProcess
        if (port > 0 && p != null && isProcessAlive(p)) {
            Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
        } else {
            Proxy.NO_PROXY
        }
    }

    /**
     * Ensures `libmihomo.so` is running and listening on `127.0.0.1`.
     * When [applyToWebView] is true, also applies [ProxyController.setProxyOverride] before invoking [onReady].
     * Safe to call with `applyToWebView = false` BEFORE WebView inflation (e.g. QuickAsk overlay or early onCreate).
     */
    fun ensureStarted(
        context: Context,
        applyToWebView: Boolean = true,
        onReady: ((Boolean) -> Unit)? = null,
    ) {
        val appCtx = context.applicationContext
        cancelIdleStop()
        val myGen = generation.get()

        workerExecutor.execute {
            if (myGen != generation.get()) {
                if (onReady != null) mainHandler.post { onReady(false) }
                return@execute
            }
            val readyPort = startCoreBlocking(appCtx, myGen)
            if (readyPort <= 0 || myGen != generation.get()) {
                if (onReady != null) mainHandler.post { onReady(false) }
                return@execute
            }
            if (!applyToWebView) {
                if (onReady != null) mainHandler.post { onReady(true) }
                return@execute
            }
            mainHandler.post {
                if (myGen != generation.get()) {
                    onReady?.invoke(false)
                    return@post
                }
                applyWebViewProxy(readyPort, myGen) { applied ->
                    onReady?.invoke(applied)
                }
            }
        }
    }

    /** Restarts the core cleanly after a new YAML config is imported. */
    fun restartWithNewConfig(context: Context, applyToWebView: Boolean, onReady: (Boolean) -> Unit) {
        val appCtx = context.applicationContext
        cancelIdleStop()
        val myGen = generation.incrementAndGet()
        mainHandler.post { abortPendingApplyCallbacks() }

        workerExecutor.execute {
            if (myGen != generation.get()) {
                mainHandler.post { onReady(false) }
                return@execute
            }
            stopCoreBlocking(appCtx)
            if (myGen != generation.get()) {
                mainHandler.post { onReady(false) }
                return@execute
            }
            val readyPort = startCoreBlocking(appCtx, myGen)
            if (readyPort <= 0 || myGen != generation.get()) {
                mainHandler.post { onReady(false) }
                return@execute
            }
            if (!applyToWebView) {
                mainHandler.post { onReady(true) }
                return@execute
            }
            mainHandler.post {
                if (myGen != generation.get()) {
                    onReady(false)
                    return@post
                }
                applyWebViewProxy(readyPort, myGen, onReady)
            }
        }
    }

    fun scheduleIdleStop(delayMs: Long) {
        mainHandler.removeCallbacks(idleStopRunnable)
        mainHandler.postDelayed(idleStopRunnable, delayMs)
    }

    fun cancelIdleStop() {
        mainHandler.removeCallbacks(idleStopRunnable)
    }

    /** Stops the embedded core immediately, invalidates in-flight starts, and optionally clears WebView proxy override. */
    fun stopNow(context: Context? = null, clearWebView: Boolean = true, onWebViewCleared: (() -> Unit)? = null) {
        cancelIdleStop()
        generation.incrementAndGet()
        mainHandler.post {
            abortPendingApplyCallbacks()
            if (clearWebView) {
                clearWebViewProxy(onDone = onWebViewCleared)
            } else {
                onWebViewCleared?.invoke()
            }
        }
        val appCtx = context?.applicationContext
        workerExecutor.execute {
            stopCoreBlocking(appCtx)
        }
    }

    /** Serializes stopping the core and deleting stored YAML files off the UI thread (avoids file races). */
    fun clearConfigAndStop(context: Context, onDone: () -> Unit) {
        val appCtx = context.applicationContext
        cancelIdleStop()
        generation.incrementAndGet()
        mainHandler.post {
            abortPendingApplyCallbacks()
            clearWebViewProxy()
        }
        workerExecutor.execute {
            stopCoreBlocking(appCtx)
            EmbeddedProxyConfig.clearConfig(appCtx)
            mainHandler.post { onDone() }
        }
    }

    fun clearWebViewProxy(force: Boolean = false, onDone: (() -> Unit)? = null) {
        if (!force && !isWebViewProxyApplied && !proxyOverridePending && appliedWebViewPort == 0) {
            onDone?.invoke()
            return
        }
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                proxyOverridePending = false
                ProxyController.getInstance().clearProxyOverride(mainExecutor) {
                    isWebViewProxyApplied = false
                    appliedWebViewPort = 0
                    applyingWebViewPort = 0
                    applyingWebViewGen = -1L
                    onDone?.invoke()
                }
                return
            }
        } catch (t: Throwable) {
            Log.w(TAG, "clearProxyOverride failed", t)
        }
        proxyOverridePending = false
        isWebViewProxyApplied = false
        appliedWebViewPort = 0
        applyingWebViewPort = 0
        applyingWebViewGen = -1L
        onDone?.invoke()
    }

    private fun abortPendingApplyCallbacks() {
        applyingWebViewPort = 0
        applyingWebViewGen = -1L
        if (pendingApplyCallbacks.isNotEmpty()) {
            val copy = pendingApplyCallbacks.toList()
            pendingApplyCallbacks.clear()
            for (cb in copy) cb(false)
        }
    }

    private fun applyWebViewProxy(port: Int, myGen: Long, onDone: (Boolean) -> Unit) {
        if (myGen != generation.get()) {
            onDone(false)
            return
        }
        if (isWebViewProxyApplied && appliedWebViewPort == port && !proxyOverridePending) {
            onDone(true)
            return
        }
        if (proxyOverridePending && applyingWebViewPort == port && applyingWebViewGen == myGen) {
            pendingApplyCallbacks.add(onDone)
            return
        }
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                lastError = "WebView 不支持 ProxyController"
                onDone(false)
                return
            }
            val config = ProxyConfig.Builder()
                .addProxyRule("http://127.0.0.1:$port")
                .addBypassRule("<local>")
                .addBypassRule("127.0.0.1")
                .build()
            proxyOverridePending = true
            applyingWebViewPort = port
            applyingWebViewGen = myGen
            pendingApplyCallbacks.add(onDone)
            ProxyController.getInstance().setProxyOverride(config, mainExecutor) {
                proxyOverridePending = false
                val callbacks = pendingApplyCallbacks.toList()
                pendingApplyCallbacks.clear()
                applyingWebViewPort = 0
                applyingWebViewGen = -1L
                if (myGen != generation.get() || activePort != port) {
                    // Superseded by a stopNow() or restart while in-flight: force-clear stale override!
                    clearWebViewProxy(force = true)
                    for (cb in callbacks) cb(false)
                    return@setProxyOverride
                }
                isWebViewProxyApplied = true
                appliedWebViewPort = port
                Log.i(TAG, "EmbeddedProxyManager: WebView proxy override active on 127.0.0.1:$port")
                for (cb in callbacks) cb(true)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "setProxyOverride failed", t)
            lastError = t.message
            proxyOverridePending = false
            isWebViewProxyApplied = false
            appliedWebViewPort = 0
            applyingWebViewPort = 0
            applyingWebViewGen = -1L
            val callbacks = pendingApplyCallbacks.toList()
            pendingApplyCallbacks.clear()
            for (cb in callbacks) cb(false)
        }
    }

    private fun startCoreBlocking(appCtx: Context, myGen: Long): Int {
        // Read existing state under lock, then run socket probe OUTSIDE lock so UI thread never blocks.
        val existing: Process?
        val existingPort: Int
        synchronized(lock) {
            existing = coreProcess
            existingPort = activePort
        }
        if (existing != null && isProcessAlive(existing) && existingPort > 0 && isPortListening(existingPort)) {
            return existingPort
        }

        val libDir = appCtx.applicationInfo.nativeLibraryDir ?: run {
            lastError = "缺少 nativeLibraryDir"
            return 0
        }
        val bin = File(libDir, BINARY_NAME)
        if (!bin.isFile || !bin.canExecute()) {
            lastError = "内置核心不支持当前 CPU 架构"
            return 0
        }

        // Stop any stale core and remove old active.yaml BEFORE allocating port & writing new active.yaml!
        stopCoreBlocking(appCtx)
        if (myGen != generation.get()) return 0

        val port = allocateLoopbackPort()
        if (port <= 0) {
            lastError = "无法分配本地空闲端口"
            return 0
        }
        val ctrlPort = allocateEphemeralLoopbackPort(excludePort = port)
        if (ctrlPort <= 0) {
            lastError = "无法分配控制接口端口"
            return 0
        }
        val ctrlSecret = generateRandomSecretHex()

        val activeCfg = EmbeddedProxyConfig.writeActiveConfigForPort(appCtx, port, ctrlPort, ctrlSecret)
        if (activeCfg == null) {
            lastError = "未导入内置代理配置"
            return 0
        }

        val workDir = EmbeddedProxyConfig.workDir(appCtx)
        val startedAt = System.currentTimeMillis()
        val proc = try {
            ProcessBuilder(bin.absolutePath, "-d", workDir.absolutePath, "-f", activeCfg.absolutePath)
                .directory(workDir)
                .redirectErrorStream(true)
                .start()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to exec libmihomo.so", t)
            lastError = "内核启动失败：${t.message}"
            synchronized(lock) {
                if (myGen == generation.get()) {
                    runCatching { activeCfg.delete() }
                }
            }
            return 0
        }
        // Close child's stdin immediately so it never holds an unused pipe fd.
        runCatching { proc.outputStream.close() }

        synchronized(lock) {
            if (myGen != generation.get()) {
                runCatching { proc.destroy() }
                // Do NOT delete activeCfg here: a newer generation may have already overwritten active.yaml!
                return 0
            }
            coreProcess = proc
            // Keep activePort = 0 until isPortListening(port) confirms Mihomo's socket is accepting connections!
            // Setting activePort prematurely lets isWebViewProxyBoundToCurrentPort() return true when reusing
            // lastBoundPort and fire WebView loads ~60ms before Mihomo binds the port (ERR_PROXY_CONNECTION_FAILED).
            activePort = 0
            activeCtrlPort = 0
            activeCtrlSecret = ""
            lastBoundPort = port
            lastError = null
        }

        // Drain stdout/stderr on a daemon thread so the kernel pipe buffer can never stall Mihomo.
        // Never log raw Mihomo lines in Release builds (could contain proxy hostnames/IPs/node metadata).
        Thread({
            var errorCount = 0
            try {
                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.contains("level=error", ignoreCase = true) ||
                            line.contains("level=fatal", ignoreCase = true)
                        ) {
                            errorCount++
                            if (BuildConfig.EXPERIMENTAL && errorCount <= 5) {
                                Log.w(TAG, "mihomo: ${redactLogLine(line).take(140)}")
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                if (errorCount > 0 && !BuildConfig.EXPERIMENTAL) {
                    Log.w(TAG, "EmbeddedProxyManager: core emitted $errorCount error/fatal log line(s)")
                }
            }
        }, "mihomo-log-drain").apply {
            isDaemon = true
            start()
        }

        val deadline = startedAt + STARTUP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (myGen != generation.get()) {
                stopCoreBlocking(appCtx)
                return 0
            }
            if (!isProcessAlive(proc)) {
                Log.e(TAG, "libmihomo.so exited prematurely during startup")
                lastError = "内置核心启动后异常退出"
                lastBoundPort = 0
                stopCoreBlocking(appCtx)
                return 0
            }
            if (isPortListening(port)) {
                synchronized(lock) {
                    if (myGen != generation.get() || coreProcess !== proc) {
                        return 0
                    }
                    activePort = port
                    activeCtrlPort = ctrlPort
                    activeCtrlSecret = ctrlSecret
                }
                val took = System.currentTimeMillis() - startedAt
                Log.i(TAG, "EmbeddedProxyManager: core ready on 127.0.0.1:$port in ${took}ms")
                EmbeddedProxyController.restoreSavedSelectionAsync(appCtx)
                return port
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                break
            }
        }

        Log.e(TAG, "libmihomo.so startup timed out after ${STARTUP_TIMEOUT_MS}ms")
        lastError = "内置核心启动超时"
        lastBoundPort = 0
        stopCoreBlocking(appCtx)
        return 0
    }

    private fun stopCoreBlocking(appCtx: Context?) {
        val proc: Process?
        synchronized(lock) {
            proc = coreProcess
            coreProcess = null
            activePort = 0
            activeCtrlPort = 0
            activeCtrlSecret = ""
        }
        if (proc != null) {
            runCatching { proc.destroy() }
            val exited = waitForExit(proc, 250L)
            if (!exited) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        proc.destroyForcibly()
                    } else {
                        proc.destroy()
                    }
                }
                waitForExit(proc, 250L)
            }
        }
        if (appCtx != null) {
            runCatching { EmbeddedProxyConfig.activeConfigFile(appCtx).delete() }
        }
    }

    private fun waitForExit(proc: Process, timeoutMs: Long): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    if (!isProcessAlive(proc)) return true
                    Thread.sleep(20L)
                }
                !isProcessAlive(proc)
            }
        } catch (_: Throwable) {
            !isProcessAlive(proc)
        }
    }

    private fun redactLogLine(line: String): String = line
        .replace(Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b"""), "<ip>")
        .replace(Regex("""(?:password|uuid|secret|token|auth)\s*[:=]\s*\S+""", RegexOption.IGNORE_CASE), "<redacted>")

    private fun allocateLoopbackPort(): Int {
        // Prefer re-binding the previous loopback port after idle stop so Chromium's ProxyController
        // and connection pools stay aligned without unnecessary port churn.
        val preferred = lastBoundPort
        if (preferred in 1024..65535) {
            try {
                ServerSocket(preferred, 1, InetAddress.getByName("127.0.0.1")).use { return it.localPort }
            } catch (_: Throwable) {
            }
        }
        return try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        } catch (_: Throwable) {
            0
        }
    }

    private fun allocateEphemeralLoopbackPort(excludePort: Int): Int {
        for (attempt in 0 until 4) {
            val candidate = try {
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            } catch (_: Throwable) {
                0
            }
            if (candidate in 1024..65535 && candidate != excludePort) return candidate
        }
        return 0
    }

    private fun generateRandomSecretHex(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    private fun isPortListening(port: Int): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 80)
            true
        }
    } catch (_: Throwable) {
        false
    }

    // API 21-safe process liveness check (Process.isAlive is API 26+).
    private fun isProcessAlive(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }
}
