package com.webmini.app

import com.webmini.app.webview.UpdateChecker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URI

class UpdateCheckerTest {

    @Test
    fun normalizeVersionStripsPrefixesAndSuffixes() {
        assertEquals("6.18", UpdateChecker.normalizeVersion("v6.18-release"))
        assertEquals("6.18", UpdateChecker.normalizeVersion("v6.18"))
        assertEquals("6.18", UpdateChecker.normalizeVersion("6.18"))
        assertEquals("6.2.1", UpdateChecker.normalizeVersion("V6.2.1"))
        assertEquals("6.2.1", UpdateChecker.normalizeVersion("  6.2.1  "))
        assertEquals("", UpdateChecker.normalizeVersion(null))
        assertEquals("", UpdateChecker.normalizeVersion("   "))
    }

    @Test
    fun compareVersionsComparesEachNumericSegment() {
        assertTrue(UpdateChecker.compareVersions("6.10", "6.2") > 0)
        assertTrue(UpdateChecker.compareVersions("6.2", "6.10") < 0)
        assertTrue(UpdateChecker.compareVersions("6.2.1", "6.2") > 0)
        assertEquals(0, UpdateChecker.compareVersions("6.2", "6.2.0"))
        assertEquals(0, UpdateChecker.compareVersions("v6.2.1", "6.2.1"))
        assertEquals(0, UpdateChecker.compareVersions("6.2.1-rc1", "6.2.1"))
        assertTrue(UpdateChecker.compareVersions("6.2.1-beta1", "6.2.0") > 0)
        assertTrue(UpdateChecker.compareVersions("6.2.1-beta1", "6.2") > 0)
        assertTrue(UpdateChecker.compareVersions("7.0", "6.99.99") > 0)
        assertEquals(0, UpdateChecker.compareVersions("6.2.1", "6.2.1"))
    }

    @Test
    fun requireAllowedGitHubUrlAllowsOnlyOfficialHttpsHosts() {
        UpdateChecker.requireAllowedGitHubUrl(
            URI("https://github.com/tao1256/Gemini-Direct-Android/releases/download/v6.2.1/app-release.apk"),
        )
        UpdateChecker.requireAllowedGitHubUrl(
            URI("https://api.github.com/repos/tao1256/Gemini-Direct-Android/releases"),
        )
        UpdateChecker.requireAllowedGitHubUrl(
            URI("https://objects.githubusercontent.com/github-production-release-asset/1/2"),
        )
        UpdateChecker.requireAllowedGitHubUrl(URI("https://github.com./tao1256"))
    }

    @Test
    fun requireAllowedGitHubUrlRejectsHttpAndLookalikeHosts() {
        val rejected = listOf(
            "http://github.com/tao1256/x",
            "http://api.github.com/repos/x",
            "https://evilgithub.com/x",
            "https://github.com.evil.com/x",
            "https://github.com@evil.com/x",
            "https://raw.githubusercontent.com.evil.com/x",
            "https://evil.com/github.com/x",
            "file:///tmp/app.apk",
        )
        for (url in rejected) {
            try {
                UpdateChecker.requireAllowedGitHubUrl(URI(url))
                fail("expected SecurityException for $url")
            } catch (_: SecurityException) {
                // expected
            }
        }
    }

    @Test
    fun resolveAssetExtractsDigestAndPrefersReleaseApk() {
        val sha = "a".repeat(64)
        val release = JSONObject()
            .put("html_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/tag/v6.3.0")
            .put(
                "assets",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("name", "notes.txt")
                            .put("browser_download_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/download/v6.3.0/notes.txt"),
                    )
                    .put(
                        JSONObject()
                            .put("name", "app-release.apk")
                            .put("browser_download_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/download/v6.3.0/app-release.apk")
                            .put("digest", "sha256:$sha"),
                    ),
            )
        val asset = UpdateChecker.resolveAsset(release)
        assertEquals("app-release.apk", asset.fileName)
        assertEquals(sha, asset.expectedSha256)
        assertEquals(
            "https://github.com/tao1256/Gemini-Direct-Android/releases/download/v6.3.0/app-release.apk",
            asset.downloadUrl,
        )
        assertEquals(
            "https://github.com/tao1256/Gemini-Direct-Android/releases/tag/v6.3.0",
            asset.pageUrl,
        )
        assertTrue(asset.isDirectApk)
    }

    @Test
    fun resolveAssetReturnsNullDigestWhenMissingOrMalformedAndFiltersIllegalPageUrl() {
        val release = JSONObject()
            .put("html_url", "https://evil.example.com/releases/tag/v6.3.0")
            .put(
                "assets",
                JSONArray().put(
                    JSONObject()
                        .put("name", "Gemini-v6.3.0.apk")
                        .put("browser_download_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/download/v6.3.0/Gemini-v6.3.0.apk"),
                ),
            )
        val asset = UpdateChecker.resolveAsset(release)
        assertNull(asset.expectedSha256)
        assertEquals("Gemini-v6.3.0.apk", asset.fileName)
        assertEquals("https://github.com/${SiteConfig.RELEASES_REPO}/releases", asset.pageUrl)
        assertTrue(asset.isDirectApk)

        val malformed = JSONObject()
            .put("html_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/tag/v6.3.0")
            .put(
                "assets",
                JSONArray().put(
                    JSONObject()
                        .put("name", "app-release.apk")
                        .put("browser_download_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/download/v6.3.0/app-release.apk")
                        .put("digest", "sha256:deadbeef"),
                ),
            )
        assertNull(UpdateChecker.resolveAsset(malformed).expectedSha256)
    }

    @Test
    fun resolveAssetFallsBackToReleasePageWithoutApkAssets() {
        val release = JSONObject()
            .put("html_url", "https://github.com/tao1256/Gemini-Direct-Android/releases/tag/v6.3.0")
        val asset = UpdateChecker.resolveAsset(release)
        assertFalse(asset.isDirectApk)
        assertNull(asset.expectedSha256)
        assertEquals(asset.pageUrl, asset.downloadUrl)
        assertEquals("", asset.fileName)
    }

    @Test
    fun validateExpectedSha256RequiresAWellFormedDigest() {
        val expectedMsg = "发布页缺少有效的安装包 SHA-256 摘要，已中止自动安装（请前往 GitHub Releases 手动核验）"
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256(null))
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256(""))
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256("   "))
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256("a".repeat(63)))
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256("a".repeat(65)))
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256("g".repeat(64)))
        assertEquals(expectedMsg, UpdateChecker.validateExpectedSha256("sha256:" + "a".repeat(64)))

        assertNull(UpdateChecker.validateExpectedSha256("a".repeat(64)))
        assertNull(UpdateChecker.validateExpectedSha256("A".repeat(64)))
        assertNull(UpdateChecker.validateExpectedSha256("  " + "0123456789abcdef".repeat(4) + "  "))
        assertNotNull(UpdateChecker.validateExpectedSha256("deadbeef"))
    }
}
