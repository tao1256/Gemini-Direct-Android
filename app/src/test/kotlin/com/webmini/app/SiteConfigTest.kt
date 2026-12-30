package com.webmini.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteConfigTest {

    @Test
    fun sanitizeStripsWvSuffixMarkerAndVersionToken() {
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A.240305.019.A1; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/135.0.0.0 Mobile Safari/537.36"
        val ua = SiteConfig.sanitizeWebViewUserAgent(raw)
        assertFalse(ua.contains("wv"))
        assertFalse(ua.contains("Version/"))
        assertTrue(ua.contains("Chrome/135.0.0.0"))
        assertTrue(ua.contains("AppleWebKit/537.36"))
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A.240305.019.A1) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36",
            ua,
        )
    }

    @Test
    fun sanitizeStripsWvPrefixToken() {
        val raw = "Mozilla/5.0 (Linux; Android 15; wv; Pixel 9) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/138.0.0.0 Mobile Safari/537.36"
        val ua = SiteConfig.sanitizeWebViewUserAgent(raw)
        assertFalse(ua.contains("wv"))
        assertEquals(
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36",
            ua,
        )
    }

    @Test
    fun sanitizeKeepsPlainChromeUserAgentUnchanged() {
        val raw = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/138.0.0.0 Mobile Safari/537.36"
        assertEquals(raw, SiteConfig.sanitizeWebViewUserAgent(raw))
    }

    @Test
    fun sanitizeFallsBackOnBlankOrNonChromeInput() {
        assertEquals(SiteConfig.FALLBACK_USER_AGENT, SiteConfig.sanitizeWebViewUserAgent(null))
        assertEquals(SiteConfig.FALLBACK_USER_AGENT, SiteConfig.sanitizeWebViewUserAgent(""))
        assertEquals(SiteConfig.FALLBACK_USER_AGENT, SiteConfig.sanitizeWebViewUserAgent("   "))
        // Missing Chrome/ token.
        assertEquals(
            SiteConfig.FALLBACK_USER_AGENT,
            SiteConfig.sanitizeWebViewUserAgent("Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36"),
        )
        // Missing AppleWebKit/ token.
        assertEquals(
            SiteConfig.FALLBACK_USER_AGENT,
            SiteConfig.sanitizeWebViewUserAgent("Mozilla/5.0 (Linux; Android 15; Pixel 9) Chrome/138.0.0.0"),
        )
    }

    @Test
    fun sanitizeHandlesCaseVariantsAndCollapsesWhitespace() {
        val raw = "MOZILLA/5.0  (Linux; Android 14; Pixel 8; WV)   APPLEWEBKIT/537.36 " +
            "(KHTML, like Gecko) VERSION/4.0   CHROME/135.0.0.0 MOBILE SAFARI/537.36"
        val ua = SiteConfig.sanitizeWebViewUserAgent(raw)
        assertFalse(Regex("\\bwv\\b", RegexOption.IGNORE_CASE).containsMatchIn(ua))
        assertFalse(ua.contains("VERSION/", ignoreCase = true))
        assertTrue(ua.contains("CHROME/", ignoreCase = true))
        assertFalse(ua.contains("  "))
        assertEquals(ua, ua.trim())
        assertTrue(ua.startsWith("MOZILLA/5.0 (Linux; Android 14; Pixel 8)"))
    }

    @Test
    fun sanitizeFallsBackWhenWvTokenSurvivesCleaning() {
        // A stray "wv" that the marker patterns cannot strip must force the fallback.
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8) wv AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36"
        assertEquals(SiteConfig.FALLBACK_USER_AGENT, SiteConfig.sanitizeWebViewUserAgent(raw))
    }

    @Test
    fun upstreamFallbackUserAgentMatchesDocumentedChromeToken() {
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36",
            SiteConfig.FALLBACK_USER_AGENT,
        )
        // Before resolveUserAgent() runs on a device, USER_AGENT tracks the fallback via a getter.
        assertEquals(SiteConfig.FALLBACK_USER_AGENT, SiteConfig.USER_AGENT)
    }

    @Test
    fun updaterUserAgentTracksBuildConfigVersionName() {
        assertEquals(
            "Gemini-Direct-Android-Updater/${BuildConfig.VERSION_NAME}",
            SiteConfig.UPDATER_USER_AGENT,
        )
        assertTrue(SiteConfig.UPDATER_USER_AGENT.endsWith("/${BuildConfig.VERSION_NAME}"))
        assertFalse(SiteConfig.UPDATER_USER_AGENT.contains("/5.8"))
    }
}
