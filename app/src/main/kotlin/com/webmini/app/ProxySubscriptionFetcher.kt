package com.webmini.app

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.UnknownHostException
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * Fetches and compiles proxy subscriptions from an HTTPS URL for the embedded Mihomo core.
 *
 * Supported formats:
 * 1. Standard Clash / Mihomo YAML subscriptions (sent directly by most providers via Clash UA).
 * 2. Universal Base64 / plain-text node URI lists (`vmess://`, `vless://`, `trojan://`, `ss://`,
 *    `hysteria2://`, `hy2://`), automatically converted into valid Mihomo YAML `proxies:`.
 *
 * SCOPE FREEZE (P1-3, maintenance-only):
 * The built-in 5-protocol URI converter (`vmess` / `vless` / `trojan` / `ss` / `hy2`) is
 * FROZEN. It is a best-effort compatibility fallback for providers that do not offer a
 * Clash/Mihomo YAML subscription; users should prefer standard Clash/Mihomo YAML URLs or
 * convert with an external subconverter first.
 *  - Accepted changes: security fixes (SSRF / YAML injection / OOM / malformed-input crashes)
 *    and regression fixes for the existing 5 protocols only.
 *  - Rejected changes: adding a 6th protocol (e.g. `tuic://`, `anytls://`, `wireguard://`,
 *    `socks5://`, `naive://`) or provider-specific private parameters. Existing parsing code
 *    is intentionally kept and must not be deleted.
 *
 * Security invariants:
 * - HTTPS only (matches `usesCleartextTraffic="false"`).
 * - Blocks loopback, link-local, RFC1918/CGNAT/reserved IPv4, IPv6 ULA, IPv4-mapped/translated/
 *   compatible IPv6, NAT64, 6to4, and `.local`/`.internal` hosts (re-checked on every redirect).
 * - Caps response body at 2 MB and redirects at 5 hops.
 * - Sanitizes all emitted YAML scalars (strips newlines & control chars) to prevent YAML injection.
 * - Never logs or toasts full subscription URLs or query tokens.
 */
internal object ProxySubscriptionFetcher {

    private const val TAG = SiteConfig.LOG_TAG
    private const val MAX_BODY_BYTES = 2 * 1024 * 1024
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val SUB_USER_AGENT = "clash-verge/v2.0.0"
    private const val AUTO_REFRESH_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val AUTO_REFRESH_COOLDOWN_MS = 6L * 60L * 60L * 1000L
    private val autoRefreshInFlight = AtomicBoolean(false)

    private val YAML_CTRL_REGEX = Regex("""[\r\n\t\u0000-\u001F\u007F\u0085\u2028\u2029]""")

    /**
     * Silently refreshes the saved HTTPS subscription on a low-priority daemon thread when:
     * - embedded proxy is enabled,
     * - 7-day auto-refresh is enabled,
     * - an HTTPS subscription URL is saved,
     * - >= 7 days have elapsed since the last successful import, and
     * - >= 6 hours have elapsed since the last attempt (prevents tight retry loops offline).
     * Never blocks cold start; on failure, preserves the existing compiled template intact.
     */
    fun maybeAutoRefreshSubscription(context: Context) {
        val appCtx = context.applicationContext
        if (!appCtx.isEmbeddedProxyEnabled()) return
        if (!appCtx.isEmbeddedProxyAutoUpdateSubEnabled()) return
        val savedUrl = appCtx.getEmbeddedProxySubUrl()
        if (!savedUrl.startsWith("https://", ignoreCase = true)) return

        val now = System.currentTimeMillis()
        val lastSuccess = appCtx.getEmbeddedProxyLastSubUpdateMs()
        if (lastSuccess > 0L && now >= lastSuccess && now - lastSuccess < AUTO_REFRESH_INTERVAL_MS) return
        val lastAttempt = appCtx.getEmbeddedProxyLastSubAttemptMs()
        if (lastAttempt > 0L && now >= lastAttempt && now - lastAttempt < AUTO_REFRESH_COOLDOWN_MS) return
        if (!autoRefreshInFlight.compareAndSet(false, true)) return

        val worker = Thread({
            try {
                appCtx.setEmbeddedProxyLastSubAttemptMs(System.currentTimeMillis())
                val res = importFromUrl(appCtx, savedUrl)
                if (res.success) {
                    Log.i(TAG, "ProxySubscriptionFetcher: 7-day auto-refresh succeeded (${res.nodeCount} nodes)")
                } else {
                    Log.w(TAG, "ProxySubscriptionFetcher: 7-day auto-refresh skipped/failed (${res.errorMessage})")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ProxySubscriptionFetcher: 7-day auto-refresh error: ${t.javaClass.simpleName}")
            } finally {
                autoRefreshInFlight.set(false)
            }
        }, "proxy-sub-auto-refresh")
        worker.isDaemon = true
        worker.priority = Thread.MIN_PRIORITY
        worker.start()
    }

    /** Downloads, validates, and compiles a subscription URL off the UI thread. */
    fun importFromUrl(context: Context, rawUrl: String): EmbeddedProxyConfig.ImportResult {
        val appCtx = context.applicationContext
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return EmbeddedProxyConfig.ImportResult(false, errorMessage = "请输入订阅链接")
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return EmbeddedProxyConfig.ImportResult(
                false,
                errorMessage = "出于安全限制仅支持 https:// 订阅链接（请改用 https 或下载 YAML 后本地导入）",
            )
        }
        val initialUri = try {
            URI(trimmed)
        } catch (_: Throwable) {
            return EmbeddedProxyConfig.ImportResult(false, errorMessage = "订阅链接格式无效")
        }

        val fetched = fetchBody(initialUri)
        if (fetched.error != null || fetched.body == null) {
            return EmbeddedProxyConfig.ImportResult(false, errorMessage = fetched.error ?: "拉取订阅失败")
        }

        val hostLabel = initialUri.host?.trimEnd('.')?.take(36)?.let { "订阅:$it" } ?: "URL 订阅"
        val body = fetched.body
        val yamlToCompile = if (looksLikeClashYaml(body)) {
            body
        } else {
            convertUriSubscriptionToYaml(body)
                ?: return EmbeddedProxyConfig.ImportResult(
                    false,
                    errorMessage = "未识别到标准 Clash/Mihomo YAML；兼容 URI 转换器（已冻结，仅支持 " +
                        "vmess/vless/trojan/ss/hy2）无法解析该订阅。请改用机场提供的 Clash/Mihomo YAML " +
                        "订阅链接，或先用 subconverter 转换后再导入",
                )
        }

        val result = EmbeddedProxyConfig.compileAndSave(appCtx, yamlToCompile, hostLabel)
        if (result.success) {
            appCtx.setEmbeddedProxySubUrl(trimmed)
            appCtx.setEmbeddedProxyLastSubUpdateMs(System.currentTimeMillis())
        }
        return result
    }

    private data class FetchResult(val body: String? = null, val error: String? = null)

    private fun fetchBody(startUri: URI): FetchResult {
        var currentUri = startUri
        for (hop in 0..MAX_REDIRECTS) {
            val err = validateHttpsTarget(currentUri)
            if (err != null) return FetchResult(error = err)

            var conn: HttpURLConnection? = null
            try {
                // Always use direct/system network (embedded loopback core allowlists only Google/GitHub).
                conn = URL(currentUri.toASCIIString()).openConnection(Proxy.NO_PROXY) as HttpURLConnection
                if (conn is HttpsURLConnection) {
                    conn.sslSocketFactory = ValidatingSslSocketFactory(
                        SSLSocketFactory.getDefault() as SSLSocketFactory,
                    )
                }
                conn.instanceFollowRedirects = false
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", SUB_USER_AGENT)
                conn.setRequestProperty("Accept", "text/yaml, text/plain, */*")

                val code = conn.responseCode
                Log.i(TAG, "ProxySubscriptionFetcher: host=${currentUri.host} status=$code")

                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val loc = conn.getHeaderField("Location")?.trim()
                    if (loc.isNullOrEmpty()) return FetchResult(error = "订阅重定向地址为空（HTTP $code）")
                    if (hop == MAX_REDIRECTS) return FetchResult(error = "订阅重定向次数过多")
                    currentUri = currentUri.resolve(loc)
                    continue
                }
                if (code !in 200..299) {
                    return FetchResult(error = "订阅服务器返回错误（HTTP $code）")
                }

                val stream = conn.inputStream ?: return FetchResult(error = "订阅返回空内容")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                val readDeadlineMs = SystemClock.elapsedRealtime() + 30_000L
                stream.use { input ->
                    while (true) {
                        if (SystemClock.elapsedRealtime() > readDeadlineMs) {
                            return FetchResult(error = "读取订阅内容超时")
                        }
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_BODY_BYTES) {
                            return FetchResult(error = "订阅内容超过 2 MB 上限")
                        }
                        out.write(buf, 0, n)
                    }
                }
                val text = out.toString("UTF-8").removePrefix("\uFEFF")
                if (text.isBlank()) return FetchResult(error = "订阅内容为空")
                return FetchResult(body = text)
            } catch (t: Throwable) {
                Log.w(TAG, "ProxySubscriptionFetcher failed for host=${currentUri.host}: ${t.javaClass.simpleName}")
                // Never echo t.message in Toast (could embed the full subscription URL/token).
                return FetchResult(error = "网络拉取失败（${t.javaClass.simpleName}），请检查订阅链接或网络")
            } finally {
                conn?.disconnect()
            }
        }
        return FetchResult(error = "订阅拉取失败")
    }

    internal fun validateHttpsTarget(uri: URI): String? {
        if (!"https".equals(uri.scheme, ignoreCase = true)) {
            return "仅支持 https:// 订阅链接"
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return "订阅链接端口无效"
        }
        val host = uri.host?.trim()?.trimEnd('.')?.lowercase().orEmpty()
        if (host.isEmpty()) return "订阅链接缺少域名"
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal")
        ) {
            return "不允许访问本地或内网地址"
        }
        val addrs = try {
            InetAddress.getAllByName(host)
        } catch (_: Throwable) {
            return "无法解析订阅域名：$host"
        }
        if (addrs.isEmpty()) return "无法解析订阅域名：$host"
        for (addr in addrs) {
            if (isForbiddenAddress(addr)) {
                return "出于安全限制，拒绝连接本地或私有内网地址"
            }
        }
        return null
    }

    internal fun isForbiddenAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val b = addr.address
        if (b.size == 4) {
            return isForbiddenIpv4(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF, b[3].toInt() and 0xFF)
        }
        if (b.size == 16) {
            val u0 = b[0].toInt() and 0xFF
            val u1 = b[1].toInt() and 0xFF
            val u2 = b[2].toInt() and 0xFF
            val u3 = b[3].toInt() and 0xFF
            // fc00::/7 Unique Local, fe80::/10 Link-Local, ff00::/8 Multicast
            if ((u0 and 0xFE) == 0xFC || (u0 == 0xFE && (u1 and 0xC0) == 0x80) || u0 == 0xFF) return true
            // 2001:db8::/32 documentation, 2001::/32 Teredo, 100::/64 discard-only
            if (u0 == 0x20 && u1 == 0x01 && ((u2 == 0x0D && u3 == 0xB8) || (u2 == 0x00 && u3 == 0x00))) return true
            if (u0 == 0x01 && u1 == 0x00 && (2..7).all { b[it].toInt() == 0 }) return true
            // 2002::/16 6to4 (embeds IPv4 in bytes 2..5)
            if (u0 == 0x20 && u1 == 0x02) {
                return isForbiddenIpv4(u2, u3, b[4].toInt() and 0xFF, b[5].toInt() and 0xFF)
            }
            // ::ffff:0:0/96 (IPv4-mapped), ::/96 (IPv4-compatible), ::ffff:0:0:0/96 (IPv4-translated),
            // 64:ff9b::/96 & 64:ff9b:1::/48 (NAT64) all carry embedded IPv4 in last 4 bytes!
            val isAllZero0to7 = (0..7).all { b[it].toInt() == 0 }
            val isZero8to9 = b[8].toInt() == 0 && b[9].toInt() == 0
            val isFf10to11 = (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF
            val isZero10to11 = b[10].toInt() == 0 && b[11].toInt() == 0
            val isIpv4Translated = isAllZero0to7 && (b[8].toInt() and 0xFF) == 0xFF && (b[9].toInt() and 0xFF) == 0xFF && isZero10to11
            val isNat64 = u0 == 0x00 && u1 == 0x64 && u2 == 0xFF && u3 == 0x9B
            if ((isAllZero0to7 && isZero8to9 && (isFf10to11 || isZero10to11)) || isIpv4Translated || isNat64) {
                return isForbiddenIpv4(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF, b[15].toInt() and 0xFF)
            }
        }
        return false
    }

    internal fun isForbiddenIpv4(b0: Int, b1: Int, b2: Int, @Suppress("UNUSED_PARAMETER") b3: Int): Boolean {
        return when {
            b0 == 0 -> true // 0.0.0.0/8
            b0 == 10 -> true // 10.0.0.0/8 RFC1918
            b0 == 100 && b1 in 64..127 -> true // 100.64.0.0/10 CGNAT
            b0 == 127 -> true // 127.0.0.0/8 loopback
            b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 link-local / cloud metadata
            b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12 RFC1918
            b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2) -> true // 192.0.0.0/24 IETF protocol & 192.0.2.0/24 TEST-NET-1
            b0 == 192 && b1 == 88 && b2 == 99 -> true // 192.88.99.0/24 6to4 relay anycast
            b0 == 192 && b1 == 168 -> true // 192.168.0.0/16 RFC1918
            b0 == 198 && (b1 == 18 || b1 == 19) -> true // 198.18.0.0/15 benchmark
            b0 == 198 && b1 == 51 && b2 == 100 -> true // 198.51.100.0/24 TEST-NET-2
            b0 == 203 && b1 == 0 && b2 == 113 -> true // 203.0.113.0/24 TEST-NET-3
            b0 >= 224 -> true // multicast & 240.0.0.0/4 reserved / broadcast
            else -> false
        }
    }

    internal fun looksLikeClashYaml(text: String): Boolean =
        Regex("""(?m)^\s*proxies\s*:\s*(?:#.*)?$""").containsMatchIn(text)

    /**
     * Decodes universal Base64 or plain multi-line proxy URIs (`vmess://`, `vless://`, `trojan://`,
     * `ss://`, `hysteria2://`, `hy2://`) into a clean Clash/Mihomo `proxies:` YAML document.
     *
     * SCOPE FREEZE: maintenance-only fallback converter. Do not add new protocols or
     * non-standard parameters here; only crash/security/regression fixes for the existing
     * 5 protocols are accepted (see the object KDoc). Keep the existing parsers intact.
     */
    internal fun convertUriSubscriptionToYaml(rawBody: String): String? {
        val trimmed = rawBody.trim()
        val decodedText = if (containsShareScheme(trimmed)) {
            trimmed
        } else {
            decodeBase64Flexible(trimmed) ?: return null
        }
        if (!containsShareScheme(decodedText)) return null

        val usedNames = LinkedHashSet<String>()
        val yamlBlocks = mutableListOf<String>()
        val lines = decodedText.replace("\r\n", "\n").replace("\r", "\n").split('\n')

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val block = when {
                line.startsWith("vmess://", ignoreCase = true) -> parseVmess(line, usedNames)
                line.startsWith("vless://", ignoreCase = true) -> parseVless(line, usedNames)
                line.startsWith("trojan://", ignoreCase = true) -> parseTrojan(line, usedNames)
                line.startsWith("ss://", ignoreCase = true) -> parseShadowsocks(line, usedNames)
                line.startsWith("hysteria2://", ignoreCase = true) ||
                    line.startsWith("hy2://", ignoreCase = true) -> parseHysteria2(line, usedNames)
                else -> null
            }
            if (block != null) yamlBlocks.add(block)
        }

        if (yamlBlocks.isEmpty()) return null
        val sb = StringBuilder(yamlBlocks.size * 220)
        sb.append("proxies:\n")
        for (b in yamlBlocks) sb.append(b)
        return sb.toString()
    }

    private fun containsShareScheme(text: String): Boolean =
        Regex("""(?i)\b(?:vmess|vless|trojan|ss|hysteria2|hy2)://""").containsMatchIn(text)

    internal fun decodeBase64Flexible(input: String): String? {
        val compact = input.replace(Regex("""\s+"""), "")
        if (compact.length < 4) return null
        val normalized = compact.replace('-', '+').replace('_', '/')
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            else -> normalized
        }
        // android.util.Base64 is a stub under plain JVM unit tests
        // (unitTests.returnDefaultValues = true yields null), so fall back to the pure-Kotlin
        // RFC 4648 decoder below whenever the platform decoder returns nothing or throws.
        val decoded = try {
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
        if (!decoded.isNullOrEmpty()) return decoded
        val fallback = decodeBase64Rfc4648(padded) ?: return null
        return String(fallback, Charsets.UTF_8)
    }

    /**
     * Pure Kotlin RFC 4648 Base64 decoder (standard alphabet, tolerates url-safe `-`/`_`,
     * embedded whitespace and missing padding). Deliberately does NOT use java.util.Base64
     * (API 26+), so it is safe on Android 5.0-7.1 and in plain JVM unit tests.
     */
    private fun decodeBase64Rfc4648(padded: String): ByteArray? {
        if (padded.isEmpty()) return null
        val out = ByteArrayOutputStream(padded.length * 3 / 4 + 3)
        var buffer = 0
        var bits = 0
        for (ch in padded) {
            if (ch == '=' || ch == '\n' || ch == '\r' || ch == ' ' || ch == '\t') continue
            val value = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in 'a'..'z' -> ch - 'a' + 26
                in '0'..'9' -> ch - '0' + 52
                '+', '-' -> 62
                '/', '_' -> 63
                else -> return null
            }
            buffer = ((buffer shl 6) or value) and 0xFFFFFF
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return if (out.size() == 0) null else out.toByteArray()
    }

    private data class ParsedShareUri(
        val userInfo: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>,
        val fragment: String,
    )

    /**
     * Tolerant share-URI splitter that never fails on unencoded spaces/pipes/brackets/emoji in `#fragment`
     * and strips brackets from IPv6 literal hosts cleanly.
     */
    private fun splitShareUri(withoutScheme: String, defaultPort: Int = -1): ParsedShareUri? {
        val hashIdx = withoutScheme.indexOf('#')
        val rawFrag = if (hashIdx >= 0) withoutScheme.substring(hashIdx + 1) else ""
        val beforeFrag = if (hashIdx >= 0) withoutScheme.substring(0, hashIdx) else withoutScheme

        val qIdx = beforeFrag.indexOf('?')
        val rawQuery = if (qIdx >= 0) beforeFrag.substring(qIdx + 1) else ""
        val authority = (if (qIdx >= 0) beforeFrag.substring(0, qIdx) else beforeFrag).substringBefore('/')

        val atIdx = authority.lastIndexOf('@')
        if (atIdx <= 0) return null
        val userInfo = urlDecode(authority.substring(0, atIdx))
        val hostPortStr = authority.substring(atIdx + 1)
        val hp = splitHostPort(hostPortStr, defaultPort) ?: return null
        return ParsedShareUri(
            userInfo = userInfo,
            host = hp.first,
            port = hp.second,
            query = parseQuery(rawQuery),
            fragment = urlDecode(rawFrag),
        )
    }

    private fun uniqueName(rawName: String?, fallback: String, used: MutableSet<String>): String {
        val clean = (rawName?.trim()?.ifEmpty { null } ?: fallback)
            .replace(YAML_CTRL_REGEX, " ")
            .trim()
            .take(64)
            .ifEmpty { fallback }
        if (used.add(clean)) return clean
        var idx = 2
        while (true) {
            val candidate = "$clean #$idx"
            if (used.add(candidate)) return candidate
            idx++
        }
    }

    /** YAML single-quoted scalar with newline/control-character sanitization (prevents YAML injection). */
    private fun q(v: String): String {
        val safe = v.replace(YAML_CTRL_REGEX, "")
        return "'${safe.replace("'", "''")}'"
    }

    private fun urlDecode(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        return try {
            URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (_: Throwable) {
            s
        }
    }

    private fun parseQuery(query: String?): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        if (query.isNullOrEmpty()) return map
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = urlDecode(part.substring(0, eq)).lowercase()
            val v = urlDecode(part.substring(eq + 1))
            if (k.isNotEmpty()) map[k] = v
        }
        return map
    }

    private fun isTruthyFlag(v: String?): Boolean =
        v == "1" || v.equals("true", ignoreCase = true)

    private fun parseVmess(line: String, used: MutableSet<String>): String? {
        val b64 = line.substring(8).trim()
        val jsonText = decodeBase64Flexible(b64) ?: return null
        return try {
            val obj = JSONObject(jsonText)
            val server = obj.optString("add").trim().trim('[', ']')
            val port = obj.optString("port").trim().toIntOrNull() ?: obj.optInt("port", 0)
            val uuid = obj.optString("id").trim()
            if (server.isEmpty() || port !in 1..65535 || uuid.isEmpty()) return null

            val name = uniqueName(obj.optString("ps"), "vmess-$server", used)
            val aid = obj.optString("aid").trim().toIntOrNull() ?: obj.optInt("aid", 0)
            val cipher = obj.optString("scy").trim().ifEmpty { "auto" }
            val net = obj.optString("net").trim().lowercase().ifEmpty { "tcp" }
            val tls = obj.optString("tls").trim().equals("tls", ignoreCase = true)
            val sni = obj.optString("sni").trim().ifEmpty { obj.optString("host").trim() }
            val host = obj.optString("host").trim()
            val path = obj.optString("path").trim()

            buildString {
                append("- name: ").append(q(name)).append('\n')
                append("  type: vmess\n")
                append("  server: ").append(q(server)).append('\n')
                append("  port: ").append(port).append('\n')
                append("  uuid: ").append(q(uuid)).append('\n')
                append("  alterId: ").append(aid).append('\n')
                append("  cipher: ").append(q(cipher)).append('\n')
                append("  udp: true\n")
                if (tls) {
                    append("  tls: true\n")
                    if (sni.isNotEmpty()) append("  servername: ").append(q(sni)).append('\n')
                }
                if (net == "ws") {
                    append("  network: ws\n")
                    append("  ws-opts:\n")
                    append("    path: ").append(q(path.ifEmpty { "/" })).append('\n')
                    if (host.isNotEmpty()) {
                        append("    headers:\n")
                        append("      Host: ").append(q(host)).append('\n')
                    }
                } else if (net == "grpc") {
                    append("  network: grpc\n")
                    if (path.isNotEmpty()) {
                        append("  grpc-opts:\n")
                        append("    grpc-service-name: ").append(q(path)).append('\n')
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseTrojan(line: String, used: MutableSet<String>): String? {
        val parsed = splitShareUri(line.substring(9)) ?: return null
        if (parsed.userInfo.isEmpty()) return null
        val params = parsed.query
        val name = uniqueName(parsed.fragment, "trojan-${parsed.host}", used)
        val sni = params["sni"] ?: params["peer"] ?: ""
        val insecure = isTruthyFlag(params["allowinsecure"]) || isTruthyFlag(params["insecure"])
        val net = params["type"]?.lowercase().orEmpty()
        val fp = params["fp"].orEmpty()

        return buildString {
            append("- name: ").append(q(name)).append('\n')
            append("  type: trojan\n")
            append("  server: ").append(q(parsed.host)).append('\n')
            append("  port: ").append(parsed.port).append('\n')
            append("  password: ").append(q(parsed.userInfo)).append('\n')
            append("  udp: true\n")
            if (sni.isNotEmpty()) append("  sni: ").append(q(sni)).append('\n')
            if (insecure) append("  skip-cert-verify: true\n")
            if (fp.isNotEmpty()) append("  client-fingerprint: ").append(q(fp)).append('\n')
            if (net == "ws") {
                append("  network: ws\n")
                append("  ws-opts:\n")
                append("    path: ").append(q(params["path"].orEmpty().ifEmpty { "/" })).append('\n')
                val host = params["host"].orEmpty()
                if (host.isNotEmpty()) {
                    append("    headers:\n")
                    append("      Host: ").append(q(host)).append('\n')
                }
            } else if (net == "grpc") {
                append("  network: grpc\n")
                val svc = params["servicename"].orEmpty()
                if (svc.isNotEmpty()) {
                    append("  grpc-opts:\n")
                    append("    grpc-service-name: ").append(q(svc)).append('\n')
                }
            }
        }
    }

    private fun parseVless(line: String, used: MutableSet<String>): String? {
        val parsed = splitShareUri(line.substring(8)) ?: return null
        if (parsed.userInfo.isEmpty()) return null
        val params = parsed.query
        val name = uniqueName(parsed.fragment, "vless-${parsed.host}", used)
        val security = params["security"]?.lowercase().orEmpty()
        val sni = params["sni"].orEmpty()
        val fp = params["fp"].orEmpty()
        val flow = params["flow"].orEmpty()
        val net = params["type"]?.lowercase().orEmpty()
        val insecure = isTruthyFlag(params["allowinsecure"]) || isTruthyFlag(params["insecure"])

        return buildString {
            append("- name: ").append(q(name)).append('\n')
            append("  type: vless\n")
            append("  server: ").append(q(parsed.host)).append('\n')
            append("  port: ").append(parsed.port).append('\n')
            append("  uuid: ").append(q(parsed.userInfo)).append('\n')
            append("  udp: true\n")
            if (security == "tls" || security == "reality") {
                append("  tls: true\n")
                if (sni.isNotEmpty()) append("  servername: ").append(q(sni)).append('\n')
                if (fp.isNotEmpty()) append("  client-fingerprint: ").append(q(fp)).append('\n')
                if (insecure) append("  skip-cert-verify: true\n")
                if (security == "reality") {
                    val pbk = params["pbk"].orEmpty()
                    val sid = params["sid"].orEmpty()
                    if (pbk.isNotEmpty()) {
                        append("  reality-opts:\n")
                        append("    public-key: ").append(q(pbk)).append('\n')
                        if (sid.isNotEmpty()) append("    short-id: ").append(q(sid)).append('\n')
                    }
                }
            }
            if (flow.isNotEmpty()) append("  flow: ").append(q(flow)).append('\n')
            if (net == "ws") {
                append("  network: ws\n")
                append("  ws-opts:\n")
                append("    path: ").append(q(params["path"].orEmpty().ifEmpty { "/" })).append('\n')
                val host = params["host"].orEmpty()
                if (host.isNotEmpty()) {
                    append("    headers:\n")
                    append("      Host: ").append(q(host)).append('\n')
                }
            } else if (net == "grpc") {
                append("  network: grpc\n")
                val svc = params["servicename"].orEmpty()
                if (svc.isNotEmpty()) {
                    append("  grpc-opts:\n")
                    append("    grpc-service-name: ").append(q(svc)).append('\n')
                }
            }
        }
    }

    private fun parseShadowsocks(line: String, used: MutableSet<String>): String? {
        return try {
            val withoutScheme = line.substring(5)
            val hashIdx = withoutScheme.indexOf('#')
            val rawFrag = if (hashIdx >= 0) withoutScheme.substring(hashIdx + 1) else ""
            val mainPart = (if (hashIdx >= 0) withoutScheme.substring(0, hashIdx) else withoutScheme)
                .substringBefore('?')

            val method: String
            val password: String
            val server: String
            val port: Int

            val atIdx = mainPart.lastIndexOf('@')
            if (atIdx > 0) {
                val userPart = mainPart.substring(0, atIdx)
                val hostPort = mainPart.substring(atIdx + 1)
                val urlDecodedUser = urlDecode(userPart)
                val decodedUser = if (urlDecodedUser.contains(':')) {
                    urlDecodedUser
                } else {
                    decodeBase64Flexible(userPart) ?: return null
                }
                val colon = decodedUser.indexOf(':')
                if (colon <= 0) return null
                method = decodedUser.substring(0, colon)
                password = decodedUser.substring(colon + 1)

                val parsedHostPort = splitHostPort(hostPort) ?: return null
                server = parsedHostPort.first
                port = parsedHostPort.second
            } else {
                val decoded = decodeBase64Flexible(mainPart) ?: return null
                val innerAt = decoded.lastIndexOf('@')
                if (innerAt <= 0) return null
                val cred = decoded.substring(0, innerAt)
                val colon = cred.indexOf(':')
                if (colon <= 0) return null
                method = cred.substring(0, colon)
                password = cred.substring(colon + 1)

                val parsedHostPort = splitHostPort(decoded.substring(innerAt + 1)) ?: return null
                server = parsedHostPort.first
                port = parsedHostPort.second
            }

            if (server.isEmpty() || port !in 1..65535 || method.isEmpty()) return null
            val name = uniqueName(urlDecode(rawFrag), "ss-$server", used)

            buildString {
                append("- name: ").append(q(name)).append('\n')
                append("  type: ss\n")
                append("  server: ").append(q(server)).append('\n')
                append("  port: ").append(port).append('\n')
                append("  cipher: ").append(q(method)).append('\n')
                append("  password: ").append(q(password)).append('\n')
                append("  udp: true\n")
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseHysteria2(line: String, used: MutableSet<String>): String? {
        val withoutScheme = if (line.startsWith("hy2://", ignoreCase = true)) {
            line.substring(6)
        } else {
            line.substring(12)
        }
        val parsed = splitShareUri(withoutScheme, defaultPort = 443) ?: return null
        if (parsed.userInfo.isEmpty()) return null
        val params = parsed.query
        val name = uniqueName(parsed.fragment, "hy2-${parsed.host}", used)
        val sni = params["sni"].orEmpty()
        val insecure = isTruthyFlag(params["insecure"]) || isTruthyFlag(params["allowinsecure"])
        val obfs = params["obfs"].orEmpty()
        val obfsPass = params["obfs-password"].orEmpty()

        return buildString {
            append("- name: ").append(q(name)).append('\n')
            append("  type: hysteria2\n")
            append("  server: ").append(q(parsed.host)).append('\n')
            append("  port: ").append(parsed.port).append('\n')
            append("  password: ").append(q(parsed.userInfo)).append('\n')
            if (sni.isNotEmpty()) append("  sni: ").append(q(sni)).append('\n')
            if (insecure) append("  skip-cert-verify: true\n")
            if (obfs.isNotEmpty()) {
                append("  obfs: ").append(q(obfs)).append('\n')
                if (obfsPass.isNotEmpty()) append("  obfs-password: ").append(q(obfsPass)).append('\n')
            }
        }
    }

    private fun splitHostPort(hostPort: String, defaultPort: Int = -1): Pair<String, Int>? {
        val clean = hostPort.trim().substringBefore('/')
        if (clean.isEmpty()) return null
        // Handle bracketed IPv6: [2001:db8::1]:443 or [2001:db8::1]
        if (clean.startsWith("[")) {
            val close = clean.indexOf(']')
            if (close <= 1) return null
            val host = clean.substring(1, close)
            val rest = clean.substring(close + 1)
            val port = when {
                rest.startsWith(":") -> rest.substring(1).toIntOrNull() ?: return null
                rest.isEmpty() && defaultPort in 1..65535 -> defaultPort
                else -> return null
            }
            return if (port in 1..65535) Pair(host, port) else null
        }
        val lastColon = clean.lastIndexOf(':')
        if (lastColon <= 0) {
            return if (defaultPort in 1..65535) Pair(clean, defaultPort) else null
        }
        val host = clean.substring(0, lastColon).trim()
        val port = clean.substring(lastColon + 1).toIntOrNull() ?: return null
        return if (host.isNotEmpty() && port in 1..65535) Pair(host, port) else null
    }

    /**
     * Re-validates the actual connected peer IP right before TLS handshake / HTTP request so
     * DNS rebinding (public IP on pre-check -> loopback/RFC1918 on connect) cannot bypass SSRF guards.
     */
    private class ValidatingSslSocketFactory(
        private val delegate: SSLSocketFactory,
    ) : SSLSocketFactory() {

        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        private fun checkSocket(s: Socket): Socket {
            val addr = s.inetAddress
            if (addr != null && isForbiddenAddress(addr)) {
                runCatching { s.close() }
                throw SecurityException("blocked rebinding target")
            }
            return s
        }

        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket {
            checkSocket(s)
            return checkSocket(delegate.createSocket(s, host, port, autoClose))
        }

        private fun createValidatedSocket(
            host: String,
            port: Int,
            localHost: InetAddress?,
            localPort: Int,
        ): Socket {
            val addrs = InetAddress.getAllByName(host)
            if (addrs.isEmpty()) throw UnknownHostException(host)
            for (addr in addrs) {
                if (isForbiddenAddress(addr)) throw SecurityException("blocked rebinding target")
            }
            var lastErr: Throwable? = null
            val deadlineMs = SystemClock.elapsedRealtime() + 20_000L
            for (addr in addrs) {
                val remainingMs = (deadlineMs - SystemClock.elapsedRealtime()).toInt()
                if (remainingMs <= 0) {
                    throw lastErr ?: java.net.SocketTimeoutException("connect deadline exceeded")
                }
                val plain = Socket()
                try {
                    if (localHost != null) {
                        plain.bind(InetSocketAddress(localHost, localPort))
                    }
                    plain.connect(InetSocketAddress(addr, port), minOf(CONNECT_TIMEOUT_MS, remainingMs))
                    val ssl = delegate.createSocket(plain, host, port, true)
                    checkSocket(ssl)
                    return ssl
                } catch (t: Throwable) {
                    runCatching { plain.close() }
                    if (t is SecurityException) throw t
                    lastErr = t
                }
            }
            throw lastErr ?: java.io.IOException("connect failed")
        }

        private fun createValidatedAddressSocket(
            addr: InetAddress,
            port: Int,
            localAddress: InetAddress?,
            localPort: Int,
        ): Socket {
            if (isForbiddenAddress(addr)) throw SecurityException("blocked rebinding target")
            val plain = Socket()
            try {
                if (localAddress != null) {
                    plain.bind(InetSocketAddress(localAddress, localPort))
                }
                plain.connect(InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS)
                val ssl = delegate.createSocket(plain, addr.hostAddress, port, true)
                checkSocket(ssl)
                return ssl
            } catch (t: Throwable) {
                runCatching { plain.close() }
                throw t
            }
        }

        override fun createSocket(host: String, port: Int): Socket =
            createValidatedSocket(host, port, null, 0)

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            createValidatedSocket(host, port, localHost, localPort)

        override fun createSocket(host: InetAddress, port: Int): Socket =
            createValidatedAddressSocket(host, port, null, 0)

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            createValidatedAddressSocket(address, port, localAddress, localPort)
    }
}
