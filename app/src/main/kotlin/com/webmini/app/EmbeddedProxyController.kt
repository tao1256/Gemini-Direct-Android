package com.webmini.app

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Localhost-only Mihomo REST controller client (`http://127.0.0.1:<ctrlPort>`).
 *
 * Security invariants:
 * - Always connects via [Proxy.NO_PROXY] to `127.0.0.1:<activeCtrlPort>` only.
 * - Always authenticates with per-launch random `Authorization: Bearer <secret>` (memory-only).
 * - NEVER logs or exposes the Bearer secret, headers, or raw proxy server credentials.
 */
internal object EmbeddedProxyController {

    private const val TAG = SiteConfig.LOG_TAG
    private const val DELAY_TEST_URL = "https%3A%2F%2Fwww.google.com%2Fgenerate_204"
    private const val DEFAULT_DELAY_TIMEOUT_MS = 4500
    private const val MAX_CONCURRENT_TESTS = 5
    private const val MAX_RESPONSE_BYTES = 512 * 1024

    data class GroupStatus(
        val currentSelection: String,
        val resolvedNode: String,
        val nodes: List<String>,
    )

    /** Queries `GEMINI-SELECT` current selection, resolved actual node, and selectable node list. */
    fun fetchGroupStatus(): GroupStatus? {
        val ep = EmbeddedProxyManager.controllerEndpoint() ?: return null
        val obj = requestJson(ep, "GET", "/proxies/${encodePathSegment(EmbeddedProxyConfig.SELECT_GROUP)}")
            ?: return null
        val now = obj.optString("now", EmbeddedProxyConfig.AUTO_GROUP).ifBlank { EmbeddedProxyConfig.AUTO_GROUP }
        val allArr = obj.optJSONArray("all")
        val nodes = mutableListOf<String>()
        if (allArr != null) {
            for (i in 0 until allArr.length()) {
                val name = allArr.optString(i, "").trim()
                if (name.isNotEmpty() && name != EmbeddedProxyConfig.AUTO_GROUP && name != EmbeddedProxyConfig.SELECT_GROUP) {
                    nodes.add(name)
                }
            }
        }
        val resolved = if (now == EmbeddedProxyConfig.AUTO_GROUP) {
            resolveConcreteNode(ep, EmbeddedProxyConfig.AUTO_GROUP, maxDepth = 3) ?: now
        } else {
            now
        }
        return GroupStatus(
            currentSelection = now,
            resolvedNode = resolved,
            nodes = nodes,
        )
    }

    /** Switches `GEMINI-SELECT` to [nodeName] (use [EmbeddedProxyConfig.AUTO_GROUP] for auto mode) and persists choice. */
    fun selectNode(context: Context, nodeName: String): Boolean {
        val ep = EmbeddedProxyManager.controllerEndpoint() ?: return false
        val body = JSONObject().put("name", nodeName).toString()
        val code = requestStatus(
            ep = ep,
            method = "PUT",
            path = "/proxies/${encodePathSegment(EmbeddedProxyConfig.SELECT_GROUP)}",
            jsonBody = body,
        )
        if (code in 200..299) {
            val appCtx = context.applicationContext
            if (nodeName == EmbeddedProxyConfig.AUTO_GROUP) {
                appCtx.setEmbeddedProxyManualNode("")
            } else {
                appCtx.setEmbeddedProxyManualNode(nodeName)
            }
            return true
        }
        return false
    }

    /** Probes single-node latency via Mihomo's `/proxies/{name}/delay` endpoint. Returns ms or null on timeout/error. */
    fun testNodeDelay(nodeName: String, timeoutMs: Int = DEFAULT_DELAY_TIMEOUT_MS): Int? {
        val ep = EmbeddedProxyManager.controllerEndpoint() ?: return null
        val path = "/proxies/${encodePathSegment(nodeName)}/delay?timeout=$timeoutMs&url=$DELAY_TEST_URL"
        val obj = requestJson(ep, "GET", path, readTimeoutMs = timeoutMs + 2500) ?: return null
        val delay = obj.optInt("delay", -1)
        return if (delay > 0) delay else null
    }

    /**
     * Tests latency for all [nodes] with bounded concurrency ([MAX_CONCURRENT_TESTS]).
     * Automatically aborts remaining tasks if [isCancelled] becomes true.
     */
    fun testAllNodesAsync(
        nodes: List<String>,
        isCancelled: () -> Boolean,
        onNodeResult: (nodeName: String, delayMs: Int?) -> Unit,
        onComplete: () -> Unit,
    ) {
        if (nodes.isEmpty()) {
            onComplete()
            return
        }
        val poolSize = minOf(MAX_CONCURRENT_TESTS, nodes.size).coerceAtLeast(1)
        val pool = Executors.newFixedThreadPool(poolSize) { r ->
            Thread(r, "proxy-delay-probe").apply { isDaemon = true }
        }
        val remaining = AtomicInteger(nodes.size)
        for (node in nodes) {
            if (isCancelled()) {
                runCatching { pool.shutdownNow() }
                break
            }
            try {
                pool.execute {
                    try {
                        if (!isCancelled()) {
                            val ms = testNodeDelay(node)
                            if (!isCancelled()) {
                                onNodeResult(node, ms)
                            }
                        }
                    } catch (_: Throwable) {
                        if (!isCancelled()) {
                            onNodeResult(node, null)
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
                            runCatching { pool.shutdown() }
                            if (!isCancelled()) {
                                onComplete()
                            }
                        } else if (isCancelled()) {
                            runCatching { pool.shutdownNow() }
                        }
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                if (remaining.decrementAndGet() == 0) {
                    runCatching { pool.shutdown() }
                }
                break
            }
        }
    }

    /**
     * Restores the user's manually locked node after core startup (best-effort, non-blocking).
     * If the saved node no longer exists in the updated subscription, keeps `AI-PROXY` auto mode.
     */
    fun restoreSavedSelectionAsync(context: Context) {
        val appCtx = context.applicationContext
        val saved = appCtx.getEmbeddedProxyManualNode()
        if (saved.isEmpty()) return
        thread(name = "proxy-restore-node", isDaemon = true) {
            try {
                // Controller listener may come up a few milliseconds after mixed-port.
                var status: GroupStatus? = null
                for (attempt in 0 until 8) {
                    status = fetchGroupStatus()
                    if (status != null) break
                    Thread.sleep(100L)
                }
                val st = status ?: return@thread
                if (saved in st.nodes && st.currentSelection != saved) {
                    val ok = selectNode(appCtx, saved)
                    if (ok) {
                        Log.i(TAG, "EmbeddedProxyController: restored manual node selection")
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun resolveConcreteNode(ep: Pair<Int, String>, groupName: String, maxDepth: Int): String? {
        var current = groupName
        for (depth in 0 until maxDepth) {
            val obj = requestJson(ep, "GET", "/proxies/${encodePathSegment(current)}") ?: return current
            val next = obj.optString("now", "").trim()
            if (next.isEmpty() || next == current) return current
            val type = obj.optString("type", "")
            val isGroup = type.equals("Selector", ignoreCase = true) ||
                type.equals("Fallback", ignoreCase = true) ||
                type.equals("URLTest", ignoreCase = true) ||
                type.equals("LoadBalance", ignoreCase = true)
            if (!isGroup) return current
            current = next
        }
        return current
    }

    private fun requestJson(
        ep: Pair<Int, String>,
        method: String,
        path: String,
        jsonBody: String? = null,
        readTimeoutMs: Int = 3_500,
    ): JSONObject? {
        val (port, secret) = ep
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("http://127.0.0.1:$port$path")
            conn = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.requestMethod = method
            conn.connectTimeout = 2_000
            conn.readTimeout = readTimeoutMs
            conn.setRequestProperty("Authorization", "Bearer $secret")
            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_RESPONSE_BYTES) return null
                    out.write(buf, 0, n)
                }
                val text = out.toString("UTF-8").trim()
                if (text.isEmpty()) null else JSONObject(text)
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun requestStatus(
        ep: Pair<Int, String>,
        method: String,
        path: String,
        jsonBody: String? = null,
    ): Int {
        val (port, secret) = ep
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("http://127.0.0.1:$port$path")
            conn = url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.requestMethod = method
            conn.connectTimeout = 2_000
            conn.readTimeout = 3_500
            conn.setRequestProperty("Authorization", "Bearer $secret")
            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            conn.responseCode
        } catch (_: Throwable) {
            -1
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /**
     * Strict RFC 3986 path-segment percent encoder (UTF-8).
     * Encodes spaces as `%20` (never `+`), handles CJK, emojis, `/`, `?`, `#`, `%` safely.
     */
    internal fun encodePathSegment(segment: String): String {
        val bytes = segment.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val isUnreserved = (v in 'A'.code..'Z'.code) ||
                (v in 'a'.code..'z'.code) ||
                (v in '0'.code..'9'.code) ||
                v == '-'.code || v == '.'.code || v == '_'.code || v == '~'.code
            if (isUnreserved) {
                sb.append(v.toChar())
            } else {
                sb.append('%')
                sb.append(HEX_CHARS[(v ushr 4) and 0x0F])
                sb.append(HEX_CHARS[v and 0x0F])
            }
        }
        return sb.toString()
    }

    private const val HEX_CHARS = "0123456789ABCDEF"
}
