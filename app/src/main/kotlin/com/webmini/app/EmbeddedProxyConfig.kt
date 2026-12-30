package com.webmini.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.util.LinkedHashMap
import java.util.LinkedHashSet

/**
 * Parses a user-imported Clash/Mihomo YAML profile and compiles a hardened, minimal
 * localhost-only runtime template inside app-private `noBackupFilesDir/embedded_proxy/` (`0600`,
 * `allowBackup="false"`, outside FileProvider paths).
 *
 * Security & performance properties:
 * - Zero hardcoded credentials in APK assets or code.
 * - Extracts ONLY real proxy nodes needed for Gemini AI routing (strips TUN, fake-ip,
 *   sniffer, Country.mmdb, and hundreds of unrelated rules -> parses in <15ms).
 * - Preserves relative nested block indentation (VMess/VLESS Reality/WS/gRPC/Hysteria2) and
 *   supports both indentless and indented YAML sequences plus flow-style entries.
 * - Strict allowlist routing: ONLY Google / Gemini / OAuth / reCAPTCHA / GitHub domains
 *   traverse the proxy; everything else hits `MATCH,REJECT` so no other local app can
 *   abuse the loopback port.
 */
internal object EmbeddedProxyConfig {

    private const val TAG = SiteConfig.LOG_TAG
    private const val DIR_NAME = "embedded_proxy"
    private const val TEMPLATE_FILE = "runtime_template.yaml"
    private const val ACTIVE_FILE = "active.yaml"
    private const val PORT_PLACEHOLDER = "__WEBMINI_LOCAL_PORT__"
    private const val CTRL_PORT_PLACEHOLDER = "__WEBMINI_CTRL_PORT__"
    private const val CTRL_SECRET_PLACEHOLDER = "__WEBMINI_CTRL_SECRET__"
    const val SELECT_GROUP = "GEMINI-SELECT"
    const val AUTO_GROUP = "AI-PROXY"
    private const val MAX_IMPORT_BYTES = 2 * 1024 * 1024 // 2 MB cap
    private const val MAX_FALLBACK_NODES = 30

    private val INFO_NODE_REGEX = Regex(
        "(剩余流量|套餐到期|过期时间|官网|到期|流量|重置|网址|更新订阅|expire|traffic)",
        RegexOption.IGNORE_CASE,
    )
    // Exclude strictly unsupported regions (CN/RU) automatically; keep HK/MO as lower-priority fallback
    // so users with unlocked HK/MO nodes (or HK/MO-only subscriptions) can still use them seamlessly.
    private val UNSUPPORTED_GEMINI_REGION_REGEX = Regex(
        "(中国|中國|俄罗斯|俄羅斯|🇨🇳|🇷🇺|\\b(?:CN|RU)\\b)",
        RegexOption.IGNORE_CASE,
    )
    private val DEPRIORITIZED_REGION_REGEX = Regex(
        "(香港|澳門|澳门|🇭🇰|🇲🇴|\\b(?:HK|MO)\\b|Hong\\s*Kong|Macau)",
        RegexOption.IGNORE_CASE,
    )
    // Pay-per-GB / metered backup providers stay strictly in fallback tier so they burn 0 bytes unless primary is down.
    private val BACKUP_TIER_REGEX = Regex("(备用|按量|backup|metered)", RegexOption.IGNORE_CASE)
    // Residential / home-broadband IPs have the lowest Google captcha risk: pin as Tier-1 primary in fallback order.
    private val RESIDENTIAL_PRIORITY_REGEX = Regex("(家宽|住宅|原生家宽)", RegexOption.IGNORE_CASE)
    private val YAML_CTRL_REGEX = Regex("""[\r\n\t\u0000-\u001F\u007F\u0085\u2028\u2029]""")
    private val BUILTIN_TARGETS = setOf("DIRECT", "REJECT", "REJECT-DROP", "PASS", "COMPATIBLE")

    data class ImportResult(
        val success: Boolean,
        val nodeCount: Int = 0,
        val sourceName: String = "",
        val errorMessage: String? = null,
    )

    fun workDir(context: Context): File {
        val appCtx = context.applicationContext
        // Store under noBackupFilesDir (API 21+) so credentials never leave the device and stay outside FileProvider.
        return File(appCtx.noBackupFilesDir, DIR_NAME).apply {
            if (!exists()) mkdirs()
            setReadable(false, false)
            setReadable(true, true)
            setWritable(false, false)
            setWritable(true, true)
            setExecutable(false, false)
            setExecutable(true, true)
        }
    }

    fun templateFile(context: Context): File = File(workDir(context), TEMPLATE_FILE)

    fun activeConfigFile(context: Context): File = File(workDir(context), ACTIVE_FILE)

    fun hasConfig(context: Context): Boolean {
        val f = templateFile(context)
        if (f.isFile && f.length() > 64L) return true
        return migrateLegacyConfigIfNeeded(context)
    }

    /**
     * One-time silent migration for v5.4-v5.8 (including private preloaded builds) that stored
     * `runtime_template.yaml` under `filesDir/embedded_proxy/` before v6.0 moved it to `noBackupFilesDir`.
     */
    @Synchronized
    private fun migrateLegacyConfigIfNeeded(context: Context): Boolean {
        val appCtx = context.applicationContext
        val dst = templateFile(appCtx)
        if (dst.isFile && dst.length() > 64L) return true
        val legacyDir = File(appCtx.filesDir, DIR_NAME)
        val legacyTpl = File(legacyDir, TEMPLATE_FILE)
        if (!legacyTpl.isFile) return false
        val len = legacyTpl.length()
        if (len <= 64L || len > MAX_IMPORT_BYTES) return false
        return try {
            val content = legacyTpl.readText(Charsets.UTF_8)
            writePrivateAtomic(dst, content)
            if (!(dst.isFile && dst.length() > 64L)) {
                Log.w(TAG, "EmbeddedProxyConfig: migrated template verification failed; preserving legacy file")
                return false
            }
            runCatching { legacyTpl.delete() }
            runCatching { File(legacyDir, ACTIVE_FILE).delete() }
            if (appCtx.getEmbeddedProxyNodeCount() <= 0) {
                val nodeCount = countProxyNodesInTemplate(content)
                if (nodeCount > 0) {
                    val src = appCtx.getEmbeddedProxySourceName().ifEmpty { "内置优选配置" }
                    appCtx.setEmbeddedProxyMeta(nodeCount, src)
                }
            }
            Log.i(TAG, "EmbeddedProxyConfig: migrated legacy template from filesDir to noBackupFilesDir")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "EmbeddedProxyConfig: legacy migration failed", t)
            false
        }
    }

    private fun countProxyNodesInTemplate(yaml: String): Int =
        parseProxiesSection(yaml.replace("\r\n", "\n").replace("\r", "\n").split('\n')).size

    /**
     * One-time auto-provisioning for private preloaded builds that bundle `assets/preloaded_proxy.yaml`.
     * Public/GitHub builds omit this asset and return false immediately in <1ms.
     */
    @Synchronized
    fun ensurePreloadedIfAvailable(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (hasConfig(appCtx)) return true
        if (appCtx.isEmbeddedProxyPreloadDone()) return false
        val rawYaml = try {
            appCtx.assets.open("preloaded_proxy.yaml").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            appCtx.markEmbeddedProxyPreloadDone()
            return false
        }
        val res = compileAndSave(appCtx, rawYaml, "内置优选配置")
        appCtx.markEmbeddedProxyPreloadDone()
        if (res.success) {
            appCtx.setEmbeddedProxyEnabled(true)
            return true
        }
        return false
    }

    fun clearConfig(context: Context) {
        val appCtx = context.applicationContext
        for (base in listOf(appCtx.noBackupFilesDir, appCtx.filesDir)) {
            val dir = File(base, DIR_NAME)
            runCatching {
                dir.listFiles()?.forEach { it.delete() }
            }
        }
        appCtx.setEmbeddedProxyMeta(0, "")
        appCtx.setEmbeddedProxySubUrl("")
        appCtx.setEmbeddedProxyManualNode("")
        appCtx.setEmbeddedProxyLastSubUpdateMs(0L)
        appCtx.setEmbeddedProxyLastSubAttemptMs(0L)
    }

    /**
     * Generates a per-launch `active.yaml` bound strictly to `127.0.0.1:[port]` and
     * `external-controller: 127.0.0.1:[ctrlPort]` with random Bearer [ctrlSecret] (`0600`).
     *
     * Also upgrades legacy v6.0.x templates in memory (injecting `external-controller`, `secret`,
     * and the top-level `GEMINI-SELECT` group) so existing users can switch & test nodes immediately
     * without re-importing their subscription.
     */
    fun writeActiveConfigForPort(context: Context, port: Int, ctrlPort: Int, ctrlSecret: String): File? {
        val tpl = templateFile(context)
        if (!tpl.isFile) return null
        return try {
            var content = tpl.readText(Charsets.UTF_8)
                .replaceFirst("mixed-port: $PORT_PLACEHOLDER", "mixed-port: $port")
            if (content.contains(CTRL_PORT_PLACEHOLDER)) {
                content = content.replaceFirst(CTRL_PORT_PLACEHOLDER, ctrlPort.toString())
            }
            if (content.contains(CTRL_SECRET_PLACEHOLDER)) {
                content = content.replaceFirst(CTRL_SECRET_PLACEHOLDER, ctrlSecret)
            }
            content = upgradeLegacyTemplateInMemory(content, port, ctrlPort, ctrlSecret)
            val out = activeConfigFile(context)
            writePrivateAtomic(out, content)
            out
        } catch (t: Throwable) {
            Log.e(TAG, "writeActiveConfigForPort failed", t)
            null
        }
    }

    internal fun upgradeLegacyTemplateInMemory(
        rawContent: String,
        port: Int,
        ctrlPort: Int,
        ctrlSecret: String,
    ): String {
        var content = rawContent.replace("\r\n", "\n").replace("\r", "\n")
        if (!content.contains("external-controller:")) {
            val ctrlHeader = "external-controller: 127.0.0.1:$ctrlPort\nsecret: '$ctrlSecret'\n"
            content = when {
                content.contains("allow-lan: false\n") ->
                    content.replaceFirst("allow-lan: false\n", "allow-lan: false\n$ctrlHeader")
                content.contains("mixed-port: $port\n") ->
                    content.replaceFirst("mixed-port: $port\n", "mixed-port: $port\n$ctrlHeader")
                else -> ctrlHeader + content
            }
        }
        if (!content.contains("- name: $SELECT_GROUP")) {
            val lines = content.split('\n')
            val proxyNames = parseProxiesSection(lines).keys
            if (proxyNames.isNotEmpty() && content.contains("proxy-groups:\n")) {
                val selectBlock = StringBuilder()
                selectBlock.append("- name: ").append(SELECT_GROUP).append('\n')
                selectBlock.append("  type: select\n")
                selectBlock.append("  proxies:\n")
                selectBlock.append("  - ").append(AUTO_GROUP).append('\n')
                for (name in proxyNames) {
                    selectBlock.append("  - ").append(yamlQuote(name)).append('\n')
                }
                content = content.replaceFirst("proxy-groups:\n", "proxy-groups:\n$selectBlock")
                val rulesIdx = content.indexOf("\nrules:\n")
                if (rulesIdx >= 0) {
                    val head = content.substring(0, rulesIdx + 8)
                    val autoRuleRegex = Regex(",${Regex.escape(AUTO_GROUP)}(?=[ \\t]*(?:#.*)?$)", RegexOption.MULTILINE)
                    val rulesBody = content.substring(rulesIdx + 8).replace(autoRuleRegex, ",$SELECT_GROUP")
                    content = head + rulesBody
                }
            }
        }
        return content
    }

    /** Reads, validates, and compiles a Clash/Mihomo YAML from a SAF [uri] off the UI thread. */
    fun importFromUri(context: Context, uri: Uri): ImportResult {
        val appCtx = context.applicationContext
        val sourceName = resolveFileName(appCtx, uri)
        val rawText = try {
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_IMPORT_BYTES) {
                        return ImportResult(false, errorMessage = "配置文件过大（超过 2 MB）")
                    }
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            } ?: return ImportResult(false, errorMessage = "无法读取所选文件")
        } catch (t: Throwable) {
            Log.w(TAG, "importFromUri read failed", t)
            return ImportResult(false, errorMessage = "读取失败：${t.message ?: "权限不足"}")
        }

        return compileAndSave(appCtx, rawText, sourceName)
    }

    /** Compiles raw Clash YAML text into our minimal allowlist template and saves it privately. */
    fun compileAndSave(context: Context, rawYaml: String, sourceName: String): ImportResult {
        return try {
            compileAndSaveInternal(context, rawYaml, sourceName)
        } catch (t: Throwable) {
            Log.e(TAG, "EmbeddedProxyConfig compile failed", t)
            ImportResult(false, errorMessage = "解析代理配置失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun compileAndSaveInternal(context: Context, rawYaml: String, sourceName: String): ImportResult {
        val lines = rawYaml.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        val allProxies = parseProxiesSection(lines)
        if (allProxies.isEmpty()) {
            return ImportResult(false, errorMessage = "未在文件中找到有效的 proxies 节点配置")
        }

        val groups = parseProxyGroupsSection(lines)
        val selectedNames = resolveAiProxyOrder(allProxies, groups)
        if (selectedNames.isEmpty()) {
            return ImportResult(false, errorMessage = "未提取到可用代理节点")
        }

        val sb = StringBuilder(8192)
        sb.append("# Gemini Standalone Embedded Core Runtime Config (Auto-Generated)\n")
        sb.append("mixed-port: ").append(PORT_PLACEHOLDER).append('\n')
        sb.append("bind-address: 127.0.0.1\n")
        sb.append("allow-lan: false\n")
        sb.append("external-controller: 127.0.0.1:").append(CTRL_PORT_PLACEHOLDER).append('\n')
        sb.append("secret: '").append(CTRL_SECRET_PLACEHOLDER).append("'\n")
        sb.append("mode: rule\n")
        sb.append("log-level: warning\n")
        sb.append("ipv6: false\n")
        sb.append("unified-delay: true\n")
        sb.append("tcp-concurrent: true\n")
        sb.append("keep-alive-interval: 25\n")
        sb.append("keep-alive-idle: 60\n")
        // Android has no /etc/resolv.conf: supply direct domestic DNS for proxy-server domain lookup only (no DNS listener).
        sb.append("dns:\n")
        sb.append("  enable: true\n")
        sb.append("  ipv6: false\n")
        sb.append("  default-nameserver:\n")
        sb.append("  - 223.5.5.5\n")
        sb.append("  - 119.29.29.29\n")
        sb.append("  nameserver:\n")
        sb.append("  - 223.5.5.5\n")
        sb.append("  - 119.29.29.29\n")
        sb.append("  proxy-server-nameserver:\n")
        sb.append("  - 223.5.5.5\n")
        sb.append("  - 119.29.29.29\n")

        sb.append("proxies:\n")
        val emittedNames = mutableListOf<String>()
        for (name in selectedNames) {
            val block = allProxies[name] ?: continue
            val sanitizedBlock = sanitizeProxyBlockForTemplate(block) ?: continue
            emittedNames.add(name)
            for (line in sanitizedBlock) {
                sb.append(line).append('\n')
            }
        }
        if (emittedNames.isEmpty()) {
            return ImportResult(false, errorMessage = "未提取到合法可用的代理节点")
        }

        val backupNodes = emittedNames.filter { BACKUP_TIER_REGEX.containsMatchIn(it) }
        val nonBackupNodes = emittedNames.filterNot { BACKUP_TIER_REGEX.containsMatchIn(it) }
        val hkMoNodes = nonBackupNodes.filter { DEPRIORITIZED_REGION_REGEX.containsMatchIn(it) }
        val primaryNodes = nonBackupNodes.filterNot { DEPRIORITIZED_REGION_REGEX.containsMatchIn(it) }
        val pinnedHomeNodes = primaryNodes.filter { RESIDENTIAL_PRIORITY_REGEX.containsMatchIn(it) }
        val otherPrimaryNodes = primaryNodes.filterNot { RESIDENTIAL_PRIORITY_REGEX.containsMatchIn(it) }

        sb.append("proxy-groups:\n")
        // Top-level selector so users can either stay on automatic tiered routing (AI-PROXY)
        // or manually pin any individual node from Settings without editing YAML.
        sb.append("- name: ").append(SELECT_GROUP).append('\n')
        sb.append("  type: select\n")
        sb.append("  proxies:\n")
        sb.append("  - ").append(AUTO_GROUP).append('\n')
        for (n in emittedNames) {
            sb.append("  - ").append(yamlQuote(n)).append('\n')
        }
        val hasPrimary = pinnedHomeNodes.isNotEmpty() || otherPrimaryNodes.isNotEmpty()
        val useTiered = pinnedHomeNodes.isNotEmpty() ||
            (hasPrimary && (hkMoNodes.isNotEmpty() || backupNodes.isNotEmpty())) ||
            (hkMoNodes.isNotEmpty() && backupNodes.isNotEmpty())
        if (useTiered) {
            // Tiered routing:
            //   Tier 1: Non-HK/MO residential/home-broadband nodes pinned first (lowest captcha risk).
            //   Tier 2: PRIMARY-AUTO (url-test across remaining non-HK/MO primary nodes).
            //   Tier 3: HKMO-AI (HK/MO nodes kept intact as lower-priority fallback — prevents locked HK
            //           nodes from winning latency probes while still supporting unlocked/HK-only configs).
            //   Tier 4: BACKUP-AI (metered backup nodes, lazy: true -> 0 bytes unless primary/HKMO fail).
            sb.append("- name: AI-PROXY\n")
            sb.append("  type: fallback\n")
            sb.append("  url: https://www.google.com/generate_204\n")
            sb.append("  expected-status: '204'\n")
            sb.append("  interval: 600\n")
            sb.append("  timeout: 5000\n")
            sb.append("  lazy: false\n")
            sb.append("  proxies:\n")
            for (name in pinnedHomeNodes) {
                sb.append("  - ").append(yamlQuote(name)).append('\n')
            }
            if (otherPrimaryNodes.isNotEmpty()) {
                sb.append("  - PRIMARY-AUTO\n")
            }
            if (hkMoNodes.isNotEmpty()) {
                sb.append("  - HKMO-AI\n")
            }
            if (backupNodes.isNotEmpty()) {
                sb.append("  - BACKUP-AI\n")
            }
            if (otherPrimaryNodes.isNotEmpty()) {
                sb.append("- name: PRIMARY-AUTO\n")
                sb.append("  type: url-test\n")
                sb.append("  url: https://www.google.com/generate_204\n")
                sb.append("  expected-status: '204'\n")
                sb.append("  interval: 600\n")
                sb.append("  timeout: 5000\n")
                sb.append("  tolerance: 150\n")
                sb.append("  lazy: ").append(if (pinnedHomeNodes.isNotEmpty()) "true" else "false").append('\n')
                sb.append("  proxies:\n")
                for (name in otherPrimaryNodes) {
                    sb.append("  - ").append(yamlQuote(name)).append('\n')
                }
            }
            if (hkMoNodes.isNotEmpty()) {
                sb.append("- name: HKMO-AI\n")
                sb.append("  type: url-test\n")
                sb.append("  url: https://www.google.com/generate_204\n")
                sb.append("  expected-status: '204'\n")
                sb.append("  interval: 600\n")
                sb.append("  timeout: 5000\n")
                sb.append("  tolerance: 150\n")
                sb.append("  lazy: ").append(if (hasPrimary) "true" else "false").append('\n')
                sb.append("  proxies:\n")
                for (name in hkMoNodes) {
                    sb.append("  - ").append(yamlQuote(name)).append('\n')
                }
            }
            if (backupNodes.isNotEmpty()) {
                sb.append("- name: BACKUP-AI\n")
                sb.append("  type: url-test\n")
                sb.append("  url: https://www.google.com/generate_204\n")
                sb.append("  expected-status: '204'\n")
                sb.append("  interval: 900\n")
                sb.append("  timeout: 5000\n")
                sb.append("  tolerance: 150\n")
                sb.append("  lazy: true\n")
                sb.append("  proxies:\n")
                for (name in backupNodes) {
                    sb.append("  - ").append(yamlQuote(name)).append('\n')
                }
            }
        } else {
            sb.append("- name: AI-PROXY\n")
            sb.append("  type: url-test\n")
            sb.append("  url: https://www.google.com/generate_204\n")
            sb.append("  expected-status: '204'\n")
            sb.append("  interval: 600\n")
            sb.append("  timeout: 5000\n")
            sb.append("  tolerance: 150\n")
            sb.append("  lazy: false\n")
            sb.append("  proxies:\n")
            for (name in emittedNames) {
                sb.append("  - ").append(yamlQuote(name)).append('\n')
            }
        }

        // Strict allowlist: ONLY Google/Gemini/OAuth/reCAPTCHA/GitHub hosts are proxied;
        // everything else is REJECTed so no other app on loopback can abuse the proxy!
        sb.append("rules:\n")
        for (rule in ALLOWED_RULES) {
            sb.append("- ").append(rule).append('\n')
        }
        sb.append("- MATCH,REJECT\n")

        return try {
            writePrivateAtomic(templateFile(context), sb.toString())
            context.setEmbeddedProxyMeta(emittedNames.size, sourceName)
            Log.i(TAG, "EmbeddedProxyConfig: compiled ${emittedNames.size} node(s) from $sourceName")
            ImportResult(true, nodeCount = emittedNames.size, sourceName = sourceName)
        } catch (t: Throwable) {
            Log.e(TAG, "EmbeddedProxyConfig save failed", t)
            ImportResult(false, errorMessage = "保存配置失败：${t.message}")
        }
    }

    /**
     * Parses `proxies:` into an ordered map of `nodeName -> normalized YAML lines`.
     * Tracks the sequence item's own indentation (`itemIndent`) so nested sub-maps
     * (`ws-opts`, `reality-opts`, `grpc-opts`, `headers`) and sub-lists (`alpn:\n  - h2`)
     * keep their exact relative indentation intact.
     */
    internal fun parseProxiesSection(lines: List<String>): LinkedHashMap<String, List<String>> {
        val result = LinkedHashMap<String, List<String>>()
        var inProxies = false
        var itemIndent = -1
        val currentBlock = mutableListOf<String>()

        fun flushBlock() {
            if (currentBlock.isEmpty()) return
            val name = extractProxyName(currentBlock)
            if (!name.isNullOrBlank() && !result.containsKey(name)) {
                result[name] = normalizeProxyBlock(currentBlock)
            }
            currentBlock.clear()
        }

        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val indent = leadingIndent(raw)
            val isDash = trimmed == "-" || trimmed.startsWith("- ")
            if (indent == 0 && !isDash) {
                if (trimmed == "proxies:" || trimmed.startsWith("proxies: #")) {
                    inProxies = true
                    itemIndent = -1
                    continue
                }
                if (inProxies) {
                    flushBlock()
                    break
                }
                continue
            }
            if (!inProxies) continue

            if (itemIndent < 0 && isDash) {
                itemIndent = indent
            }
            val isListStart = itemIndent >= 0 && indent == itemIndent && isDash
            if (isListStart) {
                flushBlock()
                val afterDash = trimmed.removePrefix("-").trimStart()
                val normalized = if (afterDash.isEmpty()) "-" else "- $afterDash"
                currentBlock.add(normalized)
            } else if (currentBlock.isNotEmpty() && itemIndent >= 0) {
                // Shift left by exactly itemIndent visual columns (handles tabs safely without OOB/truncation).
                val shifted = if (indent >= itemIndent) {
                    stripIndentColumns(raw, itemIndent)
                } else {
                    "  $trimmed"
                }
                currentBlock.add(shifted)
            }
        }
        flushBlock()
        return result
    }

    private fun extractProxyName(block: List<String>): String? {
        val first = block.firstOrNull() ?: return null
        if (first.startsWith("- {")) {
            val joined = block.joinToString(" ") { it.trim() }
            return extractFlowField(joined, "name")
        }
        for (line in block) {
            val t = line.trim()
            val m = Regex("""^(?:-\s+)?name\s*:\s*(.+)$""").find(t)
            if (m != null) {
                return unquoteYaml(m.groupValues[1].trim())
            }
        }
        return null
    }

    private fun normalizeProxyBlock(block: List<String>): List<String> {
        val first = block.firstOrNull() ?: return block
        if (first.startsWith("- {")) {
            // Merge multi-line flow objects safely before stripping desktop-only 3Gbps HY2 overrides.
            val joined = "- " + block.joinToString(" ") { it.trim() }.removePrefix("-").trimStart()
            val cleaned = stripHighSpeedFlowUpDown(joined)
            return listOf(cleaned)
        }
        // If a list item starts with a bare "-" line, preserve standard valid YAML without altering nested maps.
        return block.toList()
    }

    /**
     * Hardens a parsed proxy block before emitting under `proxies:` so untrusted subscription lines
     * can never break out to indent 0 and inject top-level Mihomo keys (`allow-lan`, `dns`, `rules`,
     * `external-controller`, `tun`, YAML document markers, or control characters).
     */
    internal fun sanitizeProxyBlockForTemplate(block: List<String>): List<String>? {
        if (block.isEmpty()) return null
        val out = ArrayList<String>(block.size)
        for (rawLine in block) {
            // Convert tabs to 2 spaces first, then strip any embedded control characters or line separators.
            val line = YAML_CTRL_REGEX.replace(rawLine.replace("\t", "  "), "")
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            // Reject YAML document / directive markers outright.
            if (trimmed == "---" || trimmed == "..." || trimmed.startsWith("%YAML") || trimmed.startsWith("%TAG")) {
                return null
            }
            if (out.isEmpty()) {
                if (trimmed != "-" && !trimmed.startsWith("- ")) return null
                // For single-line flow objects `- { ... }` (including multiple spaces after `-`), require balanced braces with nothing (except optional # comment) after `}`.
                val body = trimmed.removePrefix("- ").trimStart()
                if (trimmed.startsWith("- ") && body.startsWith("{")) {
                    var depth = 0
                    var inSingle = false
                    var inDouble = false
                    var escaped = false
                    var closeIdx = -1
                    for (i in body.indices) {
                        val c = body[i]
                        if (escaped) {
                            escaped = false
                            continue
                        }
                        if (inDouble && c == '\\') {
                            escaped = true
                            continue
                        }
                        if (!inDouble && c == '\'') inSingle = !inSingle
                        else if (!inSingle && c == '"') inDouble = !inDouble
                        else if (!inSingle && !inDouble) {
                            if (c == '{') depth++
                            else if (c == '}') {
                                depth--
                                if (depth < 0) return null
                                if (depth == 0) {
                                    closeIdx = i
                                    break
                                }
                            }
                        }
                    }
                    if (depth != 0 || closeIdx < 0 || inSingle || inDouble) return null
                    val trailing = body.substring(closeIdx + 1).trim()
                    if (trailing.isNotEmpty() && !trailing.startsWith("#")) return null
                    out.add("- " + body.substring(0, closeIdx + 1))
                } else {
                    out.add(trimmed)
                }
            } else {
                // Every continuation line MUST stay indented inside this list item (indent >= 2).
                val lead = leadingIndent(line)
                if (lead < 2) return null
                out.add(line)
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses `proxy-groups:` into `groupName -> ordered member names`.
     * Records the group item's exact indent (`groupIndent`) so indentless member lists
     * (`indent == 2` when `groupIndent == 0`) are never misclassified as new groups.
     * Supports block-style groups, flow-style groups (`- { name: ..., proxies: [...] }`),
     * and inline `proxies: [a, b]` arrays.
     */
    internal fun parseProxyGroupsSection(lines: List<String>): LinkedHashMap<String, List<String>> {
        val groups = LinkedHashMap<String, List<String>>()
        var inGroups = false
        var groupIndent = -1
        var curName: String? = null
        var inMemberList = false
        var proxiesKeyIndent = -1
        var members = mutableListOf<String>()

        fun flushGroup() {
            val name = curName
            if (!name.isNullOrBlank() && members.isNotEmpty() && !groups.containsKey(name)) {
                groups[name] = members.toList()
            }
            curName = null
            inMemberList = false
            proxiesKeyIndent = -1
            members = mutableListOf()
        }

        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val indent = leadingIndent(raw)
            val isDash = trimmed == "-" || trimmed.startsWith("- ")
            if (indent == 0 && !isDash) {
                if (trimmed == "proxy-groups:" || trimmed.startsWith("proxy-groups: #")) {
                    inGroups = true
                    groupIndent = -1
                    continue
                }
                if (inGroups) {
                    flushGroup()
                    break
                }
                continue
            }
            if (!inGroups) continue

            if (groupIndent < 0 && isDash) {
                groupIndent = indent
            }
            val isGroupStart = groupIndent >= 0 && indent == groupIndent && isDash
            if (isGroupStart) {
                flushGroup()
                val afterDash = trimmed.removePrefix("-").trimStart()
                if (afterDash.startsWith("{")) {
                    // Single-line flow-style proxy group: - { name: ..., proxies: [a, b] }
                    val gName = extractFlowField(afterDash, "name")
                    val gMembers = extractFlowArrayField(afterDash, "proxies")
                    if (!gName.isNullOrBlank() && gMembers.isNotEmpty() && !groups.containsKey(gName)) {
                        groups[gName] = gMembers
                    }
                    continue
                }
                val m = Regex("""^name\s*:\s*(.+)$""").find(afterDash)
                if (m != null) curName = unquoteYaml(m.groupValues[1].trim())
                val mInline = Regex("""^proxies\s*:\s*\[(.*)]\s*(?:#.*)?$""").find(afterDash)
                if (mInline != null) {
                    members.addAll(parseFlowListItems(mInline.groupValues[1]))
                }
                continue
            }

            if (inMemberList) {
                if (isDash && indent >= proxiesKeyIndent && indent > groupIndent) {
                    val value = trimmed.removePrefix("-").trim()
                    if (value.isNotEmpty()) {
                        members.add(unquoteYaml(value))
                    }
                    continue
                } else {
                    inMemberList = false
                    proxiesKeyIndent = -1
                }
            }

            val mName = Regex("""^name\s*:\s*(.+)$""").find(trimmed)
            if (mName != null) {
                curName = unquoteYaml(mName.groupValues[1].trim())
                continue
            }
            if (trimmed == "proxies:" || trimmed.startsWith("proxies: #")) {
                inMemberList = true
                proxiesKeyIndent = indent
                continue
            }
            val mInlineProxies = Regex("""^proxies\s*:\s*\[(.*)]\s*(?:#.*)?$""").find(trimmed)
            if (mInlineProxies != null) {
                members.addAll(parseFlowListItems(mInlineProxies.groupValues[1]))
            }
        }
        flushGroup()
        return groups
    }

    internal fun resolveAiProxyOrder(
        allProxies: LinkedHashMap<String, List<String>>,
        groups: LinkedHashMap<String, List<String>>,
    ): List<String> {
        val ordered = LinkedHashSet<String>()
        val visitedGroups = HashSet<String>()

        fun collectGroup(groupName: String) {
            if (!visitedGroups.add(groupName)) return
            val members = groups[groupName] ?: return
            for (m in members) {
                if (m in BUILTIN_TARGETS) continue
                if (allProxies.containsKey(m)) {
                    if (!INFO_NODE_REGEX.containsMatchIn(m)) ordered.add(m)
                } else if (groups.containsKey(m)) {
                    collectGroup(m)
                }
            }
        }

        // Prefer our tuned AI groups first; otherwise fall back to auto/select groups or raw proxies.
        val preferredGroups = listOf("⚡ 自动优选", "🤖 AI 专用", "AI 专用", "自动选择", "节点选择")
        for (g in preferredGroups) {
            if (groups.containsKey(g)) {
                collectGroup(g)
                if (ordered.isNotEmpty()) break
            }
        }

        if (ordered.isEmpty()) {
            for (name in allProxies.keys) {
                if (INFO_NODE_REGEX.containsMatchIn(name)) continue
                ordered.add(name)
                if (ordered.size >= MAX_FALLBACK_NODES) break
            }
        }
        val regionSafe = ordered.filterNot { UNSUPPORTED_GEMINI_REGION_REGEX.containsMatchIn(it) }
        return if (regionSafe.isNotEmpty()) regionSafe else ordered.toList()
    }

    /** Extracts a scalar field from a YAML flow mapping `{ ... }` without confusing `server-name:` with `name:`. */
    private fun extractFlowField(flowText: String, key: String): String? {
        val keyRegex = Regex("""(?:^|[{,]\s*)${Regex.escape(key)}\s*:\s*""")
        val match = keyRegex.find(flowText) ?: return null
        val start = match.range.last + 1
        if (start >= flowText.length) return null
        val firstChar = flowText[start]
        if (firstChar == '\'' || firstChar == '"') {
            val endIdx = findClosingQuote(flowText, start, firstChar)
            if (endIdx > start) {
                return unquoteYaml(flowText.substring(start, endIdx + 1))
            }
        }
        val endIdx = flowText.indexOfAny(charArrayOf(',', '}'), start).let { if (it < 0) flowText.length else it }
        return unquoteYaml(flowText.substring(start, endIdx).trim())
    }

    private fun extractFlowArrayField(flowText: String, key: String): List<String> {
        val keyRegex = Regex("""(?:^|[{,]\s*)${Regex.escape(key)}\s*:\s*\[""")
        val match = keyRegex.find(flowText) ?: return emptyList()
        val start = match.range.last + 1
        var i = start
        var inSingle = false
        var inDouble = false
        while (i < flowText.length) {
            val c = flowText[i]
            if (inSingle) {
                if (c == '\'' && (i + 1 >= flowText.length || flowText[i + 1] != '\'')) inSingle = false
                else if (c == '\'') i++
            } else if (inDouble) {
                if (c == '\\') i++
                else if (c == '"') inDouble = false
            } else {
                when (c) {
                    '\'' -> inSingle = true
                    '"' -> inDouble = true
                    ']' -> return parseFlowListItems(flowText.substring(start, i))
                }
            }
            i++
        }
        return emptyList()
    }

    private fun parseFlowListItems(inner: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < inner.length) {
            val c = inner[i]
            if (inSingle) {
                cur.append(c)
                if (c == '\'' && i + 1 < inner.length && inner[i + 1] == '\'') {
                    cur.append(inner[++i])
                } else if (c == '\'') {
                    inSingle = false
                }
            } else if (inDouble) {
                cur.append(c)
                if (c == '\\' && i + 1 < inner.length) {
                    cur.append(inner[++i])
                } else if (c == '"') {
                    inDouble = false
                }
            } else {
                when (c) {
                    '\'' -> {
                        inSingle = true
                        cur.append(c)
                    }
                    '"' -> {
                        inDouble = true
                        cur.append(c)
                    }
                    ',' -> {
                        val item = unquoteYaml(cur.toString().trim())
                        if (item.isNotEmpty()) out.add(item)
                        cur.setLength(0)
                    }
                    else -> cur.append(c)
                }
            }
            i++
        }
        val last = unquoteYaml(cur.toString().trim())
        if (last.isNotEmpty()) out.add(last)
        return out
    }

    /** Removes desktop-only >=100Mbps/Gbps `up`/`down` fields from flow proxy entries cleanly without leaving stray units. */
    private fun stripHighSpeedFlowUpDown(flowLine: String): String {
        val midOrEnd = Regex("""\s*,\s*(?:up|down)\s*:\s*(?:'[^']*\d{3,}[^']*'|"[^"]*\d{3,}[^"]*"|[^,}]*\b\d{3,}\b[^,}]*)""")
        val atStart = Regex("""(\{\s*)(?:up|down)\s*:\s*(?:'[^']*\d{3,}[^']*'|"[^"]*\d{3,}[^"]*"|[^,}]*\b\d{3,}\b[^,}]*)\s*,\s*""")
        return flowLine.replace(midOrEnd, "").replace(atStart, "$1")
    }

    private fun leadingIndent(raw: String): Int {
        var count = 0
        for (c in raw) {
            if (c == ' ') count++
            else if (c == '\t') count += 2
            else break
        }
        return count
    }

    /** Strips [cols] leading visual columns (treating '\t' as 2 spaces) without char-index OOB or key truncation. */
    private fun stripIndentColumns(raw: String, cols: Int): String {
        var consumed = 0
        var idx = 0
        while (idx < raw.length && consumed < cols) {
            when (raw[idx]) {
                ' ' -> {
                    consumed++
                    idx++
                }
                '\t' -> {
                    if (consumed + 2 <= cols) {
                        consumed += 2
                        idx++
                    } else {
                        // Half of a 2-col tab remains as 1 leading space.
                        return " " + raw.substring(idx + 1)
                    }
                }
                else -> break
            }
        }
        // Normalize any remaining leading tabs to 2 spaces so emitted YAML stays strictly valid.
        val rest = raw.substring(idx)
        val sb = StringBuilder(rest.length)
        var leading = true
        for (c in rest) {
            if (leading && c == '\t') {
                sb.append("  ")
            } else {
                leading = false
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun findClosingQuote(s: String, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            if (quote == '\'') {
                if (c == '\'') {
                    if (i + 1 < s.length && s[i + 1] == '\'') {
                        i += 2
                        continue
                    }
                    return i
                }
            } else {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '"') return i
            }
            i++
        }
        return -1
    }

    /** Unquotes YAML single-quoted, double-quoted (with standard escapes & Unicode), or bare scalars (stripping inline `#` comments). */
    internal fun unquoteYaml(rawVal: String): String {
        val v = rawVal.trim()
        if (v.isEmpty()) return ""
        if (v.startsWith("'")) {
            val end = findClosingQuote(v, 0, '\'')
            if (end > 0) {
                return v.substring(1, end).replace("''", "'")
            }
        }
        if (v.startsWith("\"")) {
            val end = findClosingQuote(v, 0, '"')
            if (end > 0) {
                return decodeYamlDoubleQuoted(v.substring(1, end))
            }
        }
        // Strip unquoted inline comment (" #...")
        val commentIdx = v.indexOf(" #")
        return (if (commentIdx >= 0) v.substring(0, commentIdx) else v).trim()
    }

    internal fun decodeYamlDoubleQuoted(inner: String): String {
        val sb = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val c = inner[i]
            if (c == '\\' && i + 1 < inner.length) {
                when (val next = inner[i + 1]) {
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'u' -> {
                        val hex = inner.substringOrNull(i + 2, i + 6)
                        val cp = hex?.toIntOrNull(16)
                        if (cp != null) {
                            sb.append(cp.toChar())
                            i += 6
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    'U' -> {
                        val hex = inner.substringOrNull(i + 2, i + 10)
                        val cp = hex?.toIntOrNull(16)
                        if (cp != null && Character.isValidCodePoint(cp)) {
                            sb.append(Character.toChars(cp))
                            i += 10
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun String.substringOrNull(start: Int, end: Int): String? =
        if (start >= 0 && end <= length && start <= end) substring(start, end) else null

    private fun yamlQuote(v: String): String {
        val safe = v.replace(YAML_CTRL_REGEX, " ").trim()
        return "'${safe.replace("'", "''")}'"
    }

    private fun writePrivateAtomic(target: File, content: String) {
        val parent = target.parentFile ?: throw IllegalStateException("missing parent")
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        tmp.setReadable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(false, false)
        tmp.setWritable(true, true)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
        target.setReadable(false, false)
        target.setReadable(true, true)
        target.setWritable(false, false)
        target.setWritable(true, true)
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "proxy.yaml"
    }

    private val ALLOWED_RULES = listOf(
        "DOMAIN,accounts.youtube.com,GEMINI-SELECT",
        // Allow localized Google account SSO bounce domains (e.g. accounts.google.com.sg / .co.uk / .co.kr / .de)
        "DOMAIN-REGEX,^accounts\\.google\\.[a-z]{2,3}(\\.[a-z]{2})?$,GEMINI-SELECT",
        "DOMAIN-SUFFIX,googleapis.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,googleapis.cn,GEMINI-SELECT",
        "DOMAIN-SUFFIX,google.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,google.com.hk,GEMINI-SELECT",
        "DOMAIN-SUFFIX,google.com.tw,GEMINI-SELECT",
        "DOMAIN-SUFFIX,google.co.jp,GEMINI-SELECT",
        "DOMAIN-SUFFIX,google,GEMINI-SELECT",
        "DOMAIN-SUFFIX,googleusercontent.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,gstatic.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,gstatic.cn,GEMINI-SELECT",
        "DOMAIN-SUFFIX,withgoogle.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,goog,GEMINI-SELECT",
        "DOMAIN-SUFFIX,google.dev,GEMINI-SELECT",
        "DOMAIN-SUFFIX,recaptcha.net,GEMINI-SELECT",
        "DOMAIN-SUFFIX,g.co,GEMINI-SELECT",
        "DOMAIN-SUFFIX,goo.gl,GEMINI-SELECT",
        "DOMAIN-SUFFIX,gvt0.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,gvt1.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,gvt2.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,gvt3.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,1e100.net,GEMINI-SELECT",
        "DOMAIN-SUFFIX,ggpht.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,deepmind.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,github.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,githubusercontent.com,GEMINI-SELECT",
        "DOMAIN-SUFFIX,githubassets.com,GEMINI-SELECT",
    )
}
