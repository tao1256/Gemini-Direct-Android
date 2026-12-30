package com.webmini.app

import android.content.Context
import android.content.SharedPreferences

/** The app's single SharedPreferences file. */
internal val Context.appPrefs: SharedPreferences
    get() = getSharedPreferences(App.PREFS_NAME, Context.MODE_PRIVATE)

/** Preference keys and limits for custom UI features. */
const val PREF_PAGE_ZOOM = "page_zoom_percent"
const val PREF_PENDING_RELOAD = "pending_reload"
const val PREF_PENDING_LAYOUT_DIAG = "pending_layout_diag"
const val PREF_LAST_PAGE_DARK = "last_page_is_dark"
const val PREF_IOS_AMBIENT = "ios_ambient_effects"
const val PREF_POWER_SAVER = "power_saver_mode"
const val PREF_MCP_CHIP = "mcp_quick_chip_enabled"
const val PREF_MCP_NAME = "mcp_custom_name"
internal const val PREF_MCP_AUTO_ALLOW = "mcp_auto_allow"
const val DEFAULT_MCP_NAME = "我的电脑"
const val PREF_BG_NOTIFY = "background_local_notify"
const val PREF_QUICK_ASK_BANNER = "quick_ask_banner_enabled"
const val PREF_AUTO_CLASH = "auto_clash_meta_enabled"
const val PREF_AUTO_CLASH_OWNED = "auto_clash_meta_owned"
const val PREF_EMBEDDED_PROXY_ENABLED = "embedded_proxy_enabled"
const val PREF_EMBEDDED_PROXY_NODES = "embedded_proxy_node_count"
const val PREF_EMBEDDED_PROXY_SOURCE = "embedded_proxy_source_name"
const val PREF_EMBEDDED_PROXY_SUB_URL = "embedded_proxy_sub_url"
const val PREF_EMBEDDED_PROXY_MANUAL_NODE = "embedded_proxy_manual_node"
const val PREF_EMBEDDED_PROXY_AUTO_UPDATE_SUB = "embedded_proxy_auto_update_sub"
const val PREF_EMBEDDED_PROXY_LAST_SUB_UPDATE_MS = "embedded_proxy_last_sub_update_ms"
const val PREF_EMBEDDED_PROXY_LAST_SUB_ATTEMPT_MS = "embedded_proxy_last_sub_attempt_ms"
const val PREF_EMBEDDED_PROXY_PRELOAD_DONE = "embedded_proxy_preload_done"
const val PREF_SMART_IMAGE_COMPRESS = "smart_image_compress_enabled"
const val PREF_INTERNAL_INTENT_TOKEN = "internal_intent_token"
const val PREF_NOTIF_PROMPTED = "notif_permission_prompted"
const val PREF_RECENT_CHATS = "recent_chat_shortcuts"
const val PREF_MODEL_CATALOG_JSON = "cached_model_catalog_json"
const val PREF_SAFE_MODE = "safe_mode_disable_ui_fixes"
const val DEFAULT_PAGE_ZOOM = 95
const val MIN_PAGE_ZOOM = 80
const val MAX_PAGE_ZOOM = 110

/** Returns the saved page zoom percentage, clamped to [MIN_PAGE_ZOOM]..[MAX_PAGE_ZOOM]. */
internal fun Context.getPageZoomPercent(): Int {
    val percent = appPrefs.getInt(PREF_PAGE_ZOOM, DEFAULT_PAGE_ZOOM)
    return percent.coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM)
}

/** Persists the page zoom percentage, clamped to [MIN_PAGE_ZOOM]..[MAX_PAGE_ZOOM]. */
internal fun Context.setPageZoomPercent(percent: Int) {
    appPrefs.edit()
        .putInt(PREF_PAGE_ZOOM, percent.coerceIn(MIN_PAGE_ZOOM, MAX_PAGE_ZOOM))
        .apply()
}

/** Marks that the main WebView should reload the next time it resumes. */
internal fun Context.requestReload() {
    appPrefs.edit().putBoolean(PREF_PENDING_RELOAD, true).apply()
}

/** Reads and clears the pending reload flag. */
internal fun Context.consumePendingReload(): Boolean {
    if (!appPrefs.getBoolean(PREF_PENDING_RELOAD, false)) return false
    appPrefs.edit().putBoolean(PREF_PENDING_RELOAD, false).apply()
    return true
}

/** Marks that the main WebView should capture layout diagnostics on next resume. */
internal fun Context.requestLayoutDiagnostics() {
    appPrefs.edit().putBoolean(PREF_PENDING_LAYOUT_DIAG, true).apply()
}

/** Reads and clears the pending layout-diagnostics flag. */
internal fun Context.consumePendingLayoutDiagnostics(): Boolean {
    if (!appPrefs.getBoolean(PREF_PENDING_LAYOUT_DIAG, false)) return false
    appPrefs.edit().putBoolean(PREF_PENDING_LAYOUT_DIAG, false).apply()
    return true
}

/** Remembers whether the Gemini web page was dark on the last session (defaults to dark to avoid white splash flash). */
internal fun Context.getLastPageIsDark(): Boolean =
    appPrefs.getBoolean(PREF_LAST_PAGE_DARK, true)

internal fun Context.setLastPageIsDark(dark: Boolean) {
    appPrefs.edit().putBoolean(PREF_LAST_PAGE_DARK, dark).apply()
}

/** Controls the iOS-inspired ambient glow, frosted glass composer, and subtle motion. */
internal fun Context.isIosAmbientEnabled(): Boolean =
    appPrefs.getBoolean(PREF_IOS_AMBIENT, true)

internal fun Context.setIosAmbientEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_IOS_AMBIENT, enabled).apply()
}

/** Extreme power-saving mode: disables ambient motion/blur and shortens the background freeze delay. */
internal fun Context.isPowerSaverEnabled(): Boolean =
    appPrefs.getBoolean(PREF_POWER_SAVER, false)

internal fun Context.setPowerSaverEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_POWER_SAVER, enabled).apply()
}

/** Shows the compact click-to-mount "@电脑" pill docked at the top-left of the composer. */
internal fun Context.isMcpChipEnabled(): Boolean =
    appPrefs.getBoolean(PREF_MCP_CHIP, true)

internal fun Context.setMcpChipEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_MCP_CHIP, enabled).apply()
}

/** Sanitizes a user-configured MCP connector name (strips leading @/whitespace/controls, falls back to default). */
internal fun sanitizeMcpConnectorName(raw: String?): String {
    val cleaned = raw.orEmpty()
        .replace(Regex("""[\r\n\t\u0000-\u001F]"""), "")
        .trim()
        .trimStart('@', '＠')
        .trim()
        .take(32)
    return cleaned.ifEmpty { DEFAULT_MCP_NAME }
}

/** Returns the configured MCP connector name mounted when tapping the laptop icon (default: "我的电脑"). */
internal fun Context.getMcpConnectorName(): String =
    sanitizeMcpConnectorName(appPrefs.getString(PREF_MCP_NAME, DEFAULT_MCP_NAME))

internal fun Context.setMcpConnectorName(raw: String) {
    appPrefs.edit().putString(PREF_MCP_NAME, sanitizeMcpConnectorName(raw)).apply()
}

/** Auto-clicks "Always allow" (fallback "Allow once") ONLY on approval cards matching the user's configured MCP name (default OFF). */
internal fun Context.isMcpAutoAllowEnabled(): Boolean =
    appPrefs.getBoolean(PREF_MCP_AUTO_ALLOW, false)

internal fun Context.setMcpAutoAllowEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_MCP_AUTO_ALLOW, enabled).apply()
}

/** Sends a local notification if Gemini finishes or requests MCP approval within 30s of backgrounding. */
internal fun Context.isBackgroundNotifyEnabled(): Boolean =
    appPrefs.getBoolean(PREF_BG_NOTIFY, true)

internal fun Context.setBackgroundNotifyEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_BG_NOTIFY, enabled).apply()
}

/** Shows a silent persistent Quick-Ask banner in the notification shade (off by default; widget is preferred). */
internal fun Context.isQuickAskBannerEnabled(): Boolean =
    appPrefs.getBoolean(PREF_QUICK_ASK_BANNER, false)

internal fun Context.setQuickAskBannerEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_QUICK_ASK_BANNER, enabled).apply()
}

/** Auto-starts Clash Meta on Gemini launch when VPN is off, and stops it on double-back exit. */
internal fun Context.isAutoClashEnabled(): Boolean =
    appPrefs.getBoolean(PREF_AUTO_CLASH, true)

internal fun Context.setAutoClashEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_AUTO_CLASH, enabled).apply()
}

internal fun Context.isAutoClashSessionOwned(): Boolean =
    appPrefs.getBoolean(PREF_AUTO_CLASH_OWNED, false)

internal fun Context.setAutoClashSessionOwned(owned: Boolean) {
    appPrefs.edit().putBoolean(PREF_AUTO_CLASH_OWNED, owned).apply()
}

/** Uses the built-in Mihomo core via WebView ProxyController (zero system VPN, ~80ms start) once a YAML is imported. */
internal fun Context.isEmbeddedProxyEnabled(): Boolean =
    appPrefs.getBoolean(PREF_EMBEDDED_PROXY_ENABLED, true)

internal fun Context.setEmbeddedProxyEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_EMBEDDED_PROXY_ENABLED, enabled).apply()
}

internal fun Context.getEmbeddedProxyNodeCount(): Int =
    appPrefs.getInt(PREF_EMBEDDED_PROXY_NODES, 0)

internal fun Context.getEmbeddedProxySourceName(): String =
    appPrefs.getString(PREF_EMBEDDED_PROXY_SOURCE, "").orEmpty()

internal fun Context.getEmbeddedProxySubUrl(): String =
    appPrefs.getString(PREF_EMBEDDED_PROXY_SUB_URL, "").orEmpty()

internal fun Context.setEmbeddedProxySubUrl(url: String) {
    appPrefs.edit().putString(PREF_EMBEDDED_PROXY_SUB_URL, url.trim()).apply()
}

internal fun Context.getEmbeddedProxyManualNode(): String =
    appPrefs.getString(PREF_EMBEDDED_PROXY_MANUAL_NODE, "")?.trim().orEmpty()

internal fun Context.setEmbeddedProxyManualNode(nodeName: String) {
    appPrefs.edit().putString(PREF_EMBEDDED_PROXY_MANUAL_NODE, nodeName.trim()).apply()
}

internal fun Context.isEmbeddedProxyAutoUpdateSubEnabled(): Boolean =
    appPrefs.getBoolean(PREF_EMBEDDED_PROXY_AUTO_UPDATE_SUB, true)

internal fun Context.setEmbeddedProxyAutoUpdateSubEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_EMBEDDED_PROXY_AUTO_UPDATE_SUB, enabled).apply()
}

internal fun Context.getEmbeddedProxyLastSubUpdateMs(): Long =
    appPrefs.getLong(PREF_EMBEDDED_PROXY_LAST_SUB_UPDATE_MS, 0L)

internal fun Context.setEmbeddedProxyLastSubUpdateMs(tsMs: Long) {
    appPrefs.edit().putLong(PREF_EMBEDDED_PROXY_LAST_SUB_UPDATE_MS, tsMs).apply()
}

internal fun Context.getEmbeddedProxyLastSubAttemptMs(): Long =
    appPrefs.getLong(PREF_EMBEDDED_PROXY_LAST_SUB_ATTEMPT_MS, 0L)

internal fun Context.setEmbeddedProxyLastSubAttemptMs(tsMs: Long) {
    appPrefs.edit().putLong(PREF_EMBEDDED_PROXY_LAST_SUB_ATTEMPT_MS, tsMs).apply()
}

internal fun Context.setEmbeddedProxyMeta(nodeCount: Int, sourceName: String) {
    appPrefs.edit()
        .putInt(PREF_EMBEDDED_PROXY_NODES, nodeCount)
        .putString(PREF_EMBEDDED_PROXY_SOURCE, sourceName)
        .apply()
}

internal fun Context.isEmbeddedProxyPreloadDone(): Boolean =
    appPrefs.getBoolean(PREF_EMBEDDED_PROXY_PRELOAD_DONE, false)

internal fun Context.markEmbeddedProxyPreloadDone() {
    appPrefs.edit().putBoolean(PREF_EMBEDDED_PROXY_PRELOAD_DONE, true).apply()
}

/** High-clarity smart image compression for faster uploads (>=450KB photos/screenshots; enabled by default). */
internal fun Context.isSmartImageCompressEnabled(): Boolean =
    appPrefs.getBoolean(PREF_SMART_IMAGE_COMPRESS, true)

internal fun Context.setSmartImageCompressEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_SMART_IMAGE_COMPRESS, enabled).apply()
}

internal fun Context.hasPromptedNotificationPermission(): Boolean =
    appPrefs.getBoolean(PREF_NOTIF_PROMPTED, false)

internal fun Context.markNotificationPermissionPrompted() {
    appPrefs.edit().putBoolean(PREF_NOTIF_PROMPTED, true).apply()
}

/** Private per-install random token used to authenticate internal ACTION_QUICK_ASK intents. */
internal fun Context.getOrCreateInternalIntentToken(): String {
    val existing = appPrefs.getString(PREF_INTERNAL_INTENT_TOKEN, null)
    if (!existing.isNullOrBlank()) return existing
    val created = java.util.UUID.randomUUID().toString()
    appPrefs.edit().putString(PREF_INTERNAL_INTENT_TOKEN, created).apply()
    return created
}

private const val PREF_LAST_CONSUMED_QUICK_ASK_ID = "last_consumed_quick_ask_submit_id"

internal fun Context.getLastConsumedQuickAskId(): String =
    appPrefs.getString(PREF_LAST_CONSUMED_QUICK_ASK_ID, "").orEmpty()

internal fun Context.setLastConsumedQuickAskId(submitId: String) {
    appPrefs.edit().putString(PREF_LAST_CONSUMED_QUICK_ASK_ID, submitId).commit()
}

/**
 * Safe mode: temporarily disables all page-enhancement scripts (UI fixes, MCP chip,
 * model-menu probing) and falls back to the stock Gemini web page. Off by default.
 */
internal fun Context.isSafeModeEnabled(): Boolean =
    appPrefs.getBoolean(PREF_SAFE_MODE, false)

internal fun Context.setSafeModeEnabled(enabled: Boolean) {
    appPrefs.edit().putBoolean(PREF_SAFE_MODE, enabled).apply()
}
