package com.webmini.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedProxyConfigTest {

    private fun lines(text: String): List<String> = text.trimIndent().split('\n')

    @Test
    fun parseProxiesSectionReadsBlockFlowAndQuotes() {
        val yaml = lines(
            """
            proxies:
              - name: "US-Primary 01"
                type: ss
                server: 1.2.3.4
                port: 443
                cipher: aes-256-gcm
                password: "p@ss"
                plugin-opts:
                  mode: websocket
              - {name: 'HK Hot', type: trojan, server: hk.example.com, port: 443, password: x}
              - name: CN-Bad # inline comment
                type: vmess
                server: 5.6.7.8
                port: 443
            proxy-groups:
              - name: Auto
                type: url-test
            """,
        )
        val proxies = EmbeddedProxyConfig.parseProxiesSection(yaml)
        assertEquals(listOf("US-Primary 01", "HK Hot", "CN-Bad"), proxies.keys.toList())

        val block = proxies.getValue("US-Primary 01")
        assertEquals("- name: \"US-Primary 01\"", block[0])
        assertEquals("  type: ss", block[1])
        assertEquals("  server: 1.2.3.4", block[2])
        assertEquals("  plugin-opts:", block[6])
        assertEquals("    mode: websocket", block[7])

        val flow = proxies.getValue("HK Hot")
        assertEquals(
            listOf("- {name: 'HK Hot', type: trojan, server: hk.example.com, port: 443, password: x}"),
            flow,
        )
        assertTrue(proxies.getValue("CN-Bad").first().startsWith("- name: CN-Bad"))
    }

    @Test
    fun parseProxiesSectionReturnsEmptyWhenSectionMissing() {
        val proxies = EmbeddedProxyConfig.parseProxiesSection(lines("proxy-groups:\n  - name: g\n"))
        assertTrue(proxies.isEmpty())
    }

    @Test
    fun sanitizeProxyBlockKeepsValidBlocksAndStripsControlChars() {
        assertEquals(
            listOf("- name: ok", "  type: ss"),
            EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- name: ok", "  type: ss")),
        )
        // Tabs and control characters are removed/normalized.
        assertEquals(
            listOf("- name: ab", "  type: ss"),
            EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- name: a\rb", "  type: ss\u0000")),
        )
        // Blank lines and comment-only lines are dropped.
        assertEquals(
            listOf("- name: ok", "  type: ss"),
            EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(
                listOf("- name: ok", "", "  # note", "  type: ss"),
            ),
        )
        // Flow object with an allowed trailing comment keeps only the object.
        assertEquals(
            listOf("- {name: ok, type: ss}"),
            EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- {name: ok, type: ss} # comment")),
        )
    }

    @Test
    fun sanitizeProxyBlockRejectsInjectionAndMalformedBlocks() {
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(emptyList()))
        // Continuation line escaping to indent 0 would inject top-level Mihomo keys.
        assertNull(
            EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(
                listOf("- name: ok", "  type: ss", "allow-lan: true"),
            ),
        )
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- name: ok", "dns:")))
        // YAML document / directive markers are rejected outright.
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("---")))
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- name: ok", "  type: ss", "...")))
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("%YAML 1.2")))
        // First line must be a list item.
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("name: ok", "  type: ss")))
        // Flow object with trailing junk after the closing brace is rejected.
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- {name: ok, type: ss} junk")))
        // Unterminated flow object is rejected.
        assertNull(EmbeddedProxyConfig.sanitizeProxyBlockForTemplate(listOf("- {name: ok, type: ss")))
    }

    @Test
    fun parseProxyGroupsSectionReadsBlockAndFlowGroups() {
        val yaml = lines(
            """
            proxies:
              - name: 香港 01
                type: ss
              - name: 澳门 01
                type: ss
              - name: 美国 家宽
                type: ss
              - name: 中国 节点
                type: ss
              - name: 俄罗斯 节点
                type: ss
              - name: 剩余流量：100G
                type: ss
            proxy-groups:
              - name: 自动选择
                type: url-test
                proxies:
                  - 香港 01
                  - 澳门 01
                  - 美国 家宽
                  - 中国 节点
                  - 俄罗斯 节点
                  - 剩余流量：100G
                  - DIRECT
            """,
        )
        val proxies = EmbeddedProxyConfig.parseProxiesSection(yaml)
        val groups = EmbeddedProxyConfig.parseProxyGroupsSection(yaml)
        assertEquals(
            listOf("香港 01", "澳门 01", "美国 家宽", "中国 节点", "俄罗斯 节点", "剩余流量：100G", "DIRECT"),
            groups["自动选择"],
        )
        val ordered = EmbeddedProxyConfig.resolveAiProxyOrder(proxies, groups)
        assertEquals(listOf("香港 01", "澳门 01", "美国 家宽"), ordered)
    }

    @Test
    fun parseProxyGroupsSectionReadsFlowStyleAndInlineArrays() {
        val yaml = lines(
            """
            proxy-groups:
              - { name: AI 专用, type: select, proxies: ['香港 01', 美国 家宽] }
              - name: Inline
                type: select
                proxies: [香港 01, "澳门 01"]
            """,
        )
        val groups = EmbeddedProxyConfig.parseProxyGroupsSection(yaml)
        assertEquals(listOf("香港 01", "美国 家宽"), groups["AI 专用"])
        assertEquals(listOf("香港 01", "澳门 01"), groups["Inline"])
    }

    @Test
    fun resolveAiProxyOrderFallsBackToProxyOrderAndFiltersRegions() {
        val yaml = lines(
            """
            proxies:
              - name: 日本 01
                type: ss
              - name: 中国 02
                type: ss
              - name: 俄罗斯 03
                type: ss
              - name: 香港 04
                type: ss
            """,
        )
        val proxies = EmbeddedProxyConfig.parseProxiesSection(yaml)
        val ordered = EmbeddedProxyConfig.resolveAiProxyOrder(proxies, LinkedHashMap())
        assertEquals(listOf("日本 01", "香港 04"), ordered)
    }

    @Test
    fun unquoteYamlAndDecodeDoubleQuotedHandleEscapes() {
        assertEquals("Hong Kong", EmbeddedProxyConfig.unquoteYaml("'Hong Kong'"))
        assertEquals("it's", EmbeddedProxyConfig.unquoteYaml("'it''s'"))
        assertEquals("line1\nline2", EmbeddedProxyConfig.unquoteYaml("\"line1\\nline2\""))
        assertEquals("中文", EmbeddedProxyConfig.unquoteYaml("\"\\u4e2d\\u6587\""))
        assertEquals("bare", EmbeddedProxyConfig.unquoteYaml("bare # comment"))
        assertEquals("", EmbeddedProxyConfig.unquoteYaml("   "))
        assertEquals("tab\there", EmbeddedProxyConfig.decodeYamlDoubleQuoted("tab\\there"))
        assertEquals("\"q\"", EmbeddedProxyConfig.decodeYamlDoubleQuoted("\\\"q\\\""))
        assertEquals("a/b", EmbeddedProxyConfig.decodeYamlDoubleQuoted("a\\/b"))
        assertEquals("back\\slash", EmbeddedProxyConfig.decodeYamlDoubleQuoted("back\\\\slash"))
    }

    @Test
    fun upgradeLegacyTemplateInMemoryAddsControllerAndSelector() {
        val legacy = listOf(
            "mixed-port: 7890",
            "allow-lan: false",
            "proxies:",
            "- name: US-1",
            "  type: ss",
            "proxy-groups:",
            "- name: AI-PROXY",
            "  type: url-test",
            "  proxies:",
            "  - US-1",
            "rules:",
            "- MATCH,AI-PROXY",
            "",
        ).joinToString("\n")

        val upgraded = EmbeddedProxyConfig.upgradeLegacyTemplateInMemory(legacy, 7890, 9090, "secret-123")
        assertNotNull(upgraded)
        assertTrue(upgraded.contains("external-controller: 127.0.0.1:9090"))
        assertTrue(upgraded.contains("secret: 'secret-123'"))
        assertTrue(upgraded.contains("- name: GEMINI-SELECT"))
        assertTrue(upgraded.contains("  - AI-PROXY"))
        assertTrue(upgraded.contains("  - 'US-1'"))
        assertTrue(upgraded.contains("- MATCH,GEMINI-SELECT"))

        // Running the upgrade again on an already-upgraded template is a no-op.
        val again = EmbeddedProxyConfig.upgradeLegacyTemplateInMemory(upgraded, 7890, 9090, "secret-123")
        assertEquals(upgraded, again)
    }

    @Test
    fun upgradeLegacyTemplateKeepsExistingControllerAndHandlesCrlf() {
        val modern = buildString {
            append("mixed-port: 7890\r\n")
            append("external-controller: 127.0.0.1:9091\r\n")
            append("secret: 'keep'\r\n")
            append("proxies:\r\n")
            append("- name: US-1\r\n")
            append("  type: ss\r\n")
            append("proxy-groups:\r\n")
            append("- name: GEMINI-SELECT\r\n")
            append("  type: select\r\n")
            append("  proxies:\r\n")
            append("  - 'US-1'\r\n")
        }
        val upgraded = EmbeddedProxyConfig.upgradeLegacyTemplateInMemory(modern, 7890, 9090, "new-secret")
        assertTrue(upgraded.contains("external-controller: 127.0.0.1:9091"))
        assertTrue(upgraded.contains("secret: 'keep'"))
        assertEquals(1, Regex("- name: GEMINI-SELECT").findAll(upgraded).count())
        assertTrue(!upgraded.contains("\r"))
    }
}
