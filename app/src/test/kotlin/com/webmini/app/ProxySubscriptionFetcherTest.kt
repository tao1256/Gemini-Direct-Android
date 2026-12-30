package com.webmini.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.URI

class ProxySubscriptionFetcherTest {

    @Test
    fun validateHttpsTargetAllowsPublicHttps() {
        assertNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("https://1.1.1.1/sub?token=abc")))
        assertNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("https://8.8.8.8/sub")))
    }

    @Test
    fun validateHttpsTargetRejectsBadSchemesAndHosts() {
        assertEquals(
            "仅支持 https:// 订阅链接",
            ProxySubscriptionFetcher.validateHttpsTarget(URI("http://1.1.1.1/sub")),
        )
        assertNotNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("file:///etc/passwd")))
        assertNotNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("ftp://1.1.1.1/sub")))
        assertNotNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("https:///no-host/sub")))
        assertNotNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("https://localhost/sub")))
        assertNotNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("https://router.local/sub")))
        assertNotNull(ProxySubscriptionFetcher.validateHttpsTarget(URI("https://metadata.internal/sub")))
    }

    @Test
    fun validateHttpsTargetRejectsPrivateAndLoopbackLiterals() {
        val forbidden = listOf(
            "https://127.0.0.1/sub",
            "https://10.0.0.1/sub",
            "https://172.16.0.1/sub",
            "https://192.168.1.1/sub",
            "https://169.254.169.254/latest/meta-data",
            "https://100.64.0.1/sub",
            "https://0.0.0.0/sub",
            "https://[::1]/sub",
        )
        for (url in forbidden) {
            val err = ProxySubscriptionFetcher.validateHttpsTarget(URI(url))
            assertNotNull("expected rejection for $url", err)
        }
    }

    @Test
    fun isForbiddenAddressBlocksPrivateLoopbackAndReservedRanges() {
        val forbidden = listOf(
            "127.0.0.1",
            "10.0.0.1",
            "172.16.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fc00::1",
            "fe80::1",
        )
        for (literal in forbidden) {
            assertTrue(
                "expected forbidden: $literal",
                ProxySubscriptionFetcher.isForbiddenAddress(InetAddress.getByName(literal)),
            )
        }
        // IPv4-mapped IPv6 (::ffff:127.0.0.1) built from raw bytes so the mapped branch is exercised.
        val mapped = ByteArray(10) + byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 127, 0, 0, 1)
        assertTrue(ProxySubscriptionFetcher.isForbiddenAddress(InetAddress.getByAddress(mapped)))
    }

    @Test
    fun isForbiddenAddressAllowsPublicAddresses() {
        val allowed = listOf("1.1.1.1", "8.8.8.8", "2606:4700:4700::1111")
        for (literal in allowed) {
            assertFalse(
                "expected allowed: $literal",
                ProxySubscriptionFetcher.isForbiddenAddress(InetAddress.getByName(literal)),
            )
        }
    }

    @Test
    fun isForbiddenIpv4CoversReservedRanges() {
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(0, 0, 0, 0))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(10, 0, 0, 1))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(100, 64, 0, 1))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(127, 0, 0, 1))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(169, 254, 169, 254))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(172, 16, 0, 1))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(172, 31, 255, 255))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(192, 168, 1, 1))
        assertTrue(ProxySubscriptionFetcher.isForbiddenIpv4(224, 0, 0, 1))
        assertFalse(ProxySubscriptionFetcher.isForbiddenIpv4(172, 32, 0, 1))
        assertFalse(ProxySubscriptionFetcher.isForbiddenIpv4(1, 1, 1, 1))
        assertFalse(ProxySubscriptionFetcher.isForbiddenIpv4(8, 8, 8, 8))
        assertFalse(ProxySubscriptionFetcher.isForbiddenIpv4(192, 169, 1, 1))
    }

    @Test
    fun looksLikeClashYamlDetectsProxiesSection() {
        assertTrue(ProxySubscriptionFetcher.looksLikeClashYaml("proxies:\n  - name: a\n"))
        assertTrue(ProxySubscriptionFetcher.looksLikeClashYaml("# comment\nproxies: # nodes\n  - name: a"))
        assertFalse(ProxySubscriptionFetcher.looksLikeClashYaml("proxies: []"))
        assertFalse(ProxySubscriptionFetcher.looksLikeClashYaml("vmess://abc"))
        assertFalse(ProxySubscriptionFetcher.looksLikeClashYaml(""))
    }

    @Test
    fun decodeBase64FlexibleHandlesStandardUrlSafeAndMissingPadding() {
        assertEquals("hello", ProxySubscriptionFetcher.decodeBase64Flexible("aGVsbG8="))
        assertEquals("hello", ProxySubscriptionFetcher.decodeBase64Flexible("aGVsbG8"))
        assertEquals("hello", ProxySubscriptionFetcher.decodeBase64Flexible("  aGVs\nbG8=  "))
        // url-safe alphabet (- and _) without padding
        assertEquals("~~~", ProxySubscriptionFetcher.decodeBase64Flexible("fn5-"))
        assertNull(ProxySubscriptionFetcher.decodeBase64Flexible("!!!!"))
        assertNull(ProxySubscriptionFetcher.decodeBase64Flexible("ab"))
    }

    @Test
    fun convertVmessUriToYaml() {
        val payload = """{"add":"a.example.com","port":"443","id":"11111111-2222-3333-4444-555555555555",""" +
            """"aid":"0","scy":"auto","net":"ws","path":"/ws","host":"cdn.example.com","tls":"tls","ps":"US VMess"}"""
        val yaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml("vmess://${b64(payload)}")
        assertNotNull(yaml)
        yaml!!
        assertTrue(yaml.startsWith("proxies:\n"))
        assertTrue(yaml.contains("- name: 'US VMess'"))
        assertTrue(yaml.contains("  type: vmess"))
        assertTrue(yaml.contains("  server: 'a.example.com'"))
        assertTrue(yaml.contains("  port: 443"))
        assertTrue(yaml.contains("  uuid: '11111111-2222-3333-4444-555555555555'"))
        assertTrue(yaml.contains("  tls: true"))
        assertTrue(yaml.contains("  servername: 'cdn.example.com'"))
        assertTrue(yaml.contains("  network: ws"))
        assertTrue(yaml.contains("    path: '/ws'"))
        assertTrue(yaml.contains("      Host: 'cdn.example.com'"))
    }

    @Test
    fun convertVlessUriToYaml() {
        val uri = "vless://11111111-2222-3333-4444-555555555555@vless.example.com:443" +
            "?security=reality&sni=www.microsoft.com&fp=chrome&pbk=PUBKEY123&sid=abcd" +
            "&type=tcp&flow=xtls-rprx-vision#US%20VLESS"
        val yaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(uri)
        assertNotNull(yaml)
        yaml!!
        assertTrue(yaml.contains("- name: 'US VLESS'"))
        assertTrue(yaml.contains("  type: vless"))
        assertTrue(yaml.contains("  server: 'vless.example.com'"))
        assertTrue(yaml.contains("  port: 443"))
        assertTrue(yaml.contains("  uuid: '11111111-2222-3333-4444-555555555555'"))
        assertTrue(yaml.contains("  tls: true"))
        assertTrue(yaml.contains("  servername: 'www.microsoft.com'"))
        assertTrue(yaml.contains("  client-fingerprint: 'chrome'"))
        assertTrue(yaml.contains("    public-key: 'PUBKEY123'"))
        assertTrue(yaml.contains("    short-id: 'abcd'"))
        assertTrue(yaml.contains("  flow: 'xtls-rprx-vision'"))
    }

    @Test
    fun convertTrojanUriToYaml() {
        val uri = "trojan://pass123@trojan.example.com:443" +
            "?sni=trojan.example.com&type=ws&path=%2Fws&host=cdn.example.com#Trojan%20Node"
        val yaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(uri)
        assertNotNull(yaml)
        yaml!!
        assertTrue(yaml.contains("- name: 'Trojan Node'"))
        assertTrue(yaml.contains("  type: trojan"))
        assertTrue(yaml.contains("  server: 'trojan.example.com'"))
        assertTrue(yaml.contains("  port: 443"))
        assertTrue(yaml.contains("  password: 'pass123'"))
        assertTrue(yaml.contains("  sni: 'trojan.example.com'"))
        assertTrue(yaml.contains("  network: ws"))
        assertTrue(yaml.contains("    path: '/ws'"))
        assertTrue(yaml.contains("      Host: 'cdn.example.com'"))
    }

    @Test
    fun convertShadowsocksUriToYaml() {
        val sip002 = "ss://${b64("aes-256-gcm:password")}@ss.example.com:8388#SS%20Node"
        val yaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(sip002)
        assertNotNull(yaml)
        yaml!!
        assertTrue(yaml.contains("- name: 'SS Node'"))
        assertTrue(yaml.contains("  type: ss"))
        assertTrue(yaml.contains("  server: 'ss.example.com'"))
        assertTrue(yaml.contains("  port: 8388"))
        assertTrue(yaml.contains("  cipher: 'aes-256-gcm'"))
        assertTrue(yaml.contains("  password: 'password'"))

        // Legacy fully base64-encoded form (no @ in the payload).
        val legacy = "ss://${b64("aes-256-gcm:password@legacy.example.com:8388")}#Legacy"
        val legacyYaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(legacy)
        assertNotNull(legacyYaml)
        assertTrue(legacyYaml!!.contains("  server: 'legacy.example.com'"))
        assertTrue(legacyYaml.contains("  port: 8388"))
        assertTrue(legacyYaml.contains("- name: 'Legacy'"))
    }

    @Test
    fun convertHysteria2UriToYaml() {
        val uri = "hy2://secretpass@hy.example.com:8443" +
            "?sni=hy.example.com&insecure=1&obfs=salamander&obfs-password=xyz#HY2%20Node"
        val yaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(uri)
        assertNotNull(yaml)
        yaml!!
        assertTrue(yaml.contains("- name: 'HY2 Node'"))
        assertTrue(yaml.contains("  type: hysteria2"))
        assertTrue(yaml.contains("  server: 'hy.example.com'"))
        assertTrue(yaml.contains("  port: 8443"))
        assertTrue(yaml.contains("  password: 'secretpass'"))
        assertTrue(yaml.contains("  sni: 'hy.example.com'"))
        assertTrue(yaml.contains("  skip-cert-verify: true"))
        assertTrue(yaml.contains("  obfs: 'salamander'"))
        assertTrue(yaml.contains("  obfs-password: 'xyz'"))
    }

    @Test
    fun convertPlainAndBase64UriListToYaml() {
        val uris = listOf(
            "vless://11111111-2222-3333-4444-555555555555@vless.example.com:443?security=tls&type=tcp#Node%201",
            "trojan://pass123@trojan.example.com:443?sni=trojan.example.com#Node%202",
            "ss://${b64("aes-256-gcm:password")}@ss.example.com:8388#Node%203",
            "hy2://secretpass@hy.example.com:8443?sni=hy.example.com#Node%204",
        ).joinToString("\n")

        val plainYaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(uris)
        assertNotNull(plainYaml)
        assertEquals(4, Regex("(?m)^- name: ").findAll(plainYaml!!).count())
        assertTrue(plainYaml.contains("  type: vless"))
        assertTrue(plainYaml.contains("  type: trojan"))
        assertTrue(plainYaml.contains("  type: ss"))
        assertTrue(plainYaml.contains("  type: hysteria2"))

        val encodedYaml = ProxySubscriptionFetcher.convertUriSubscriptionToYaml(b64(uris))
        assertNotNull(encodedYaml)
        assertEquals(4, Regex("(?m)^- name: ").findAll(encodedYaml!!).count())
    }

    @Test
    fun convertInvalidOrEmptyInputReturnsNullSafely() {
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml(""))
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml("   \n\t  "))
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml("not a subscription"))
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml("ftp://example.com/node"))
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml("vmess://%%%"))
        // Valid Base64 but not a share-URI list.
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml(b64("just some text")))
        // Share scheme present, but the URI itself is unparseable (missing host:port/userinfo).
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml("trojan://@"))
        assertNull(ProxySubscriptionFetcher.convertUriSubscriptionToYaml("vless://@"))
    }

    private fun b64(text: String): String {
        val table = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val bytes = text.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else -1
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else -1
            sb.append(table[b0 shr 2])
            if (b1 < 0) {
                sb.append(table[(b0 and 0x03) shl 4])
                sb.append("==")
            } else {
                sb.append(table[((b0 and 0x03) shl 4) or (b1 shr 4)])
                if (b2 < 0) {
                    sb.append(table[(b1 and 0x0F) shl 2])
                    sb.append('=')
                } else {
                    sb.append(table[((b1 and 0x0F) shl 2) or (b2 shr 6)])
                    sb.append(table[b2 and 0x3F])
                }
            }
            i += 3
        }
        return sb.toString()
    }
}
