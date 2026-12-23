package com.webmini.app

import android.app.Activity
import android.app.role.RoleManager
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.IdRes
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.webmini.app.webview.UpdateChecker
import com.webmini.app.webview.WebViewManagerDialog
import kotlin.math.abs

class SettingsActivity : Activity() {

    private lateinit var checkUpdateButton: Button
    private lateinit var updateStatus: TextView
    private lateinit var pageZoomValue: TextView
    private lateinit var pageZoomSeekBar: SeekBar
    private lateinit var clashBgStopPermButton: Button
    private lateinit var embeddedProxyStatus: TextView
    private lateinit var embeddedProxySwitch: MaterialSwitch
    private lateinit var embeddedProxyImportButton: Button
    private lateinit var embeddedProxyClearButton: Button
    private var suppressEmbeddedSwitchListener: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<Button>(R.id.assistant_button).setOnClickListener { openAssistantSettings() }
        findViewById<Button>(R.id.webview_manager_button).setOnClickListener { showWebViewManager() }

        // Persists immediately; takes effect after "Apply & restart". Default ON since v4.6.
        bindPrefSwitch(R.id.webview_optimize_switch, App.PREF_WEBVIEW_OPTIMIZE, "Optimize WebView", App.DEFAULT_WEBVIEW_OPTIMIZE)
        // Off by default. MainActivity re-reads it whenever the loading screen
        // appears, so it applies on the next page load without a restart.
        bindPrefSwitch(R.id.loading_progress_switch, App.PREF_LOADING_PROGRESS, "Loading progress bar")
        findViewById<MaterialSwitch>(R.id.ios_ambient_switch).apply {
            isChecked = isIosAmbientEnabled()
            setOnCheckedChangeListener { _, checked ->
                setIosAmbientEnabled(checked)
                Log.i(TAG, "iOS ambient effects -> $checked")
            }
        }
        findViewById<MaterialSwitch>(R.id.power_saver_switch).apply {
            isChecked = isPowerSaverEnabled()
            setOnCheckedChangeListener { _, checked ->
                setPowerSaverEnabled(checked)
                Log.i(TAG, "Power saver mode -> $checked")
            }
        }
        findViewById<MaterialSwitch>(R.id.mcp_chip_switch).apply {
            isChecked = isMcpChipEnabled()
            setOnCheckedChangeListener { _, checked ->
                setMcpChipEnabled(checked)
                Log.i(TAG, "MCP quick chip -> $checked")
            }
        }
        findViewById<MaterialSwitch>(R.id.bg_notify_switch).apply {
            isChecked = isBackgroundNotifyEnabled()
            setOnCheckedChangeListener { _, checked ->
                setBackgroundNotifyEnabled(checked)
                Log.i(TAG, "Background local notify -> $checked")
                if (checked) LocalNotifier.requestPermissionIfNeeded(this@SettingsActivity, force = true)
            }
        }
        findViewById<MaterialSwitch>(R.id.quick_ask_banner_switch).apply {
            isChecked = isQuickAskBannerEnabled()
            setOnCheckedChangeListener { _, checked ->
                setQuickAskBannerEnabled(checked)
                Log.i(TAG, "Quick-Ask banner -> $checked")
                if (checked) {
                    LocalNotifier.requestPermissionIfNeeded(this@SettingsActivity, force = true)
                }
                LocalNotifier.syncQuickAskBanner(this@SettingsActivity)
            }
        }
        findViewById<MaterialSwitch>(R.id.smart_image_compress_switch).apply {
            isChecked = isSmartImageCompressEnabled()
            setOnCheckedChangeListener { _, checked ->
                setSmartImageCompressEnabled(checked)
                Log.i(TAG, "Smart image compress -> $checked")
            }
        }
        embeddedProxyStatus = findViewById(R.id.embedded_proxy_status)
        embeddedProxySwitch = findViewById(R.id.embedded_proxy_switch)
        embeddedProxyImportButton = findViewById(R.id.embedded_proxy_import_button)
        embeddedProxyClearButton = findViewById(R.id.embedded_proxy_clear_button)
        embeddedProxySwitch.isChecked = isEmbeddedProxyEnabled()
        embeddedProxySwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressEmbeddedSwitchListener) return@setOnCheckedChangeListener
            setEmbeddedProxyEnabled(checked)
            if (!checked) {
                EmbeddedProxyManager.stopNow(applicationContext, clearWebView = true)
            } else if (EmbeddedProxyConfig.hasConfig(this@SettingsActivity)) {
                EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = false) {
                    runOnUiThread { if (!isFinishing && !isDestroyed) refreshEmbeddedProxyUi() }
                }
            }
            requestReload()
            refreshEmbeddedProxyUi()
            Log.i(TAG, "Embedded proxy -> $checked")
        }
        embeddedProxyImportButton.setOnClickListener { openYamlImportPicker() }
        embeddedProxyClearButton.setOnClickListener {
            embeddedProxyClearButton.isEnabled = false
            EmbeddedProxyManager.clearConfigAndStop(applicationContext) {
                if (isFinishing || isDestroyed) return@clearConfigAndStop
                embeddedProxyClearButton.isEnabled = true
                requestReload()
                refreshEmbeddedProxyUi()
                Toast.makeText(this@SettingsActivity, "已清除内置代理配置", Toast.LENGTH_SHORT).show()
            }
        }
        refreshEmbeddedProxyUi()

        findViewById<MaterialSwitch>(R.id.auto_clash_switch).apply {
            isChecked = isAutoClashEnabled()
            setOnCheckedChangeListener { _, checked ->
                setAutoClashEnabled(checked)
                if (!checked) ClashTaskGuardService.disarm(this@SettingsActivity)
                Log.i(TAG, "Auto Clash Meta -> $checked")
            }
        }
        clashBgStopPermButton = findViewById(R.id.clash_bg_stop_perm_button)
        clashBgStopPermButton.setOnClickListener { openOverlayPermissionSettings() }
        refreshClashOverlayPermButton()

        setupPageZoom()
        setupReloadPage()

        checkUpdateButton = findViewById(R.id.check_update_button)
        updateStatus = findViewById(R.id.update_status)
        checkUpdateButton.setText(R.string.check_for_updates)
        checkUpdateButton.setOnClickListener { checkForUpdates() }

        findViewById<TextView>(R.id.about_version).text = appVersion

        // The toggles persist on their own. This button restarts the process so
        // changes that need a fresh start (the optimize hook) take effect.
        findViewById<Button>(R.id.apply_button).setOnClickListener { restartApp() }

        // Collect directly from the live MainActivity instance when available (avoids about:blank).
        findViewById<Button>(R.id.layout_diag_button).setOnClickListener {
            if (!MainActivity.runLiveDiagnosticsFromSettings()) {
                requestLayoutDiagnostics()
            }
            finish()
        }

        // Remove any APK left over from the old in-app update flow off the UI thread.
        val appCtx = applicationContext
        kotlin.concurrent.thread(name = "cleanup-old-apk", isDaemon = true) {
            runCatching { UpdateChecker.findDownloadedApk(appCtx)?.delete() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::clashBgStopPermButton.isInitialized) {
            refreshClashOverlayPermButton()
        }
        if (::embeddedProxyStatus.isInitialized) {
            refreshEmbeddedProxyUi()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !MainActivity.isCurrentlyForeground() && EmbeddedProxyManager.isRunning()) {
            EmbeddedProxyManager.scheduleIdleStop(15_000L)
        }
    }

    @Suppress("DEPRECATION")
    private fun openYamlImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQUEST_IMPORT_PROXY_YAML)
        } catch (t: Throwable) {
            Log.w(TAG, "openYamlImportPicker failed", t)
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_IMPORT_PROXY_YAML && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            embeddedProxyImportButton.isEnabled = false
            embeddedProxyStatus.text = "正在解析并启动内置核心…"
            val appCtx = applicationContext
            kotlin.concurrent.thread(name = "import-proxy-yaml", isDaemon = true) {
                val res = EmbeddedProxyConfig.importFromUri(appCtx, uri)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    embeddedProxyImportButton.isEnabled = true
                    if (res.success) {
                        setEmbeddedProxyEnabled(true)
                        suppressEmbeddedSwitchListener = true
                        embeddedProxySwitch.isChecked = true
                        suppressEmbeddedSwitchListener = false
                        requestReload()
                        EmbeddedProxyManager.restartWithNewConfig(appCtx, applyToWebView = false) { started ->
                            runOnUiThread {
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                refreshEmbeddedProxyUi()
                                val msg = if (started) {
                                    "已导入 ${res.nodeCount} 个优选节点并启动内置核心！"
                                } else {
                                    "已导入 ${res.nodeCount} 个节点（${EmbeddedProxyManager.lastError ?: "返回主页后生效"}）"
                                }
                                Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    } else {
                        refreshEmbeddedProxyUi()
                        Toast.makeText(this@SettingsActivity, res.errorMessage ?: "导入失败", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun refreshEmbeddedProxyUi() {
        val hasBin = EmbeddedProxyManager.hasCoreBinary(this)
        val hasCfg = EmbeddedProxyConfig.hasConfig(this)
        val enabled = isEmbeddedProxyEnabled()
        val nodes = getEmbeddedProxyNodeCount()
        val src = getEmbeddedProxySourceName()
        embeddedProxyClearButton.visibility = if (hasCfg) android.view.View.VISIBLE else android.view.View.GONE
        embeddedProxyStatus.text = when {
            !hasBin -> "当前设备架构不支持内置核心（请使用外部 Clash Meta）"
            !hasCfg -> "未导入配置 · 点下方导入 Clash YAML 即可免开 Clash 秒连"
            !enabled -> "已停用 · 已存 $nodes 个节点（$src）"
            EmbeddedProxyManager.isRunning() -> "运行中 · $nodes 个优选节点（127.0.0.1:${EmbeddedProxyManager.activePort} · $src）"
            else -> "已就绪 · $nodes 个优选节点（$src · 返回主页自动启动）"
        }
    }

    private fun refreshClashOverlayPermButton() {
        val granted = ClashAutoBridge.canDrawOverlays(this)
        clashBgStopPermButton.setText(
            if (granted) R.string.clash_bg_stop_perm_granted else R.string.clash_bg_stop_perm_grant,
        )
        clashBgStopPermButton.alpha = if (granted) 0.72f else 1f
    }

    private fun openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (_: Throwable) {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LocalNotifier.REQ_POST_NOTIFICATIONS) {
            LocalNotifier.syncQuickAskBanner(this, force = true)
        }
    }

    /**
     * Android 10+ shows the system's own "set as default assistant" dialog (the assistant
     * role). Older versions, and a device that refuses the request, open the voice-input
     * settings screen, which holds the assistant picker. The role dialog must be started
     * for a result; the result itself is not needed.
     */
    @Suppress("DEPRECATION")
    private fun openAssistantSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                try {
                    startActivityForResult(
                        roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT),
                        REQUEST_ASSISTANT_ROLE
                    )
                    return
                } catch (t: Exception) {
                    Log.w(TAG, "assistant role request failed", t)
                }
            }
        }
        try {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (t: Exception) {
            Log.w(TAG, "voice input settings unavailable", t)
            Toast.makeText(this, R.string.assistant_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun showWebViewManager() {
        lateinit var dialog: WebViewManagerDialog
        dialog = WebViewManagerDialog(this, DialogInterface.OnDismissListener {
            if (dialog.changedWebView()) {
                Toast.makeText(this, R.string.webview_restart_required, Toast.LENGTH_LONG).show()
                restartApp()
            }
        })
        dialog.show()
    }

    private fun bindPrefSwitch(@IdRes id: Int, key: String, label: String, defaultValue: Boolean = false) {
        findViewById<MaterialSwitch>(id).apply {
            isChecked = appPrefs.getBoolean(key, defaultValue)
            setOnCheckedChangeListener { _, checked ->
                appPrefs.edit().putBoolean(key, checked).apply()
                Log.i(TAG, "$label -> $checked")
            }
        }
    }

    private fun setupPageZoom() {
        pageZoomValue = findViewById(R.id.page_zoom_value)
        pageZoomSeekBar = findViewById(R.id.page_zoom_seekbar)
        pageZoomSeekBar.max = PAGE_ZOOM_VALUES.lastIndex

        val initialPercent = getPageZoomPercent()
        pageZoomSeekBar.progress = nearestZoomIndex(initialPercent)
        updatePageZoomLabel(initialPercent)

        pageZoomSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val percent = PAGE_ZOOM_VALUES[progress.coerceIn(0, PAGE_ZOOM_VALUES.lastIndex)]
                updatePageZoomLabel(percent)
                if (fromUser) setPageZoomPercent(percent)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        findViewById<Button>(R.id.page_zoom_reset_button).setOnClickListener {
            pageZoomSeekBar.progress = nearestZoomIndex(PAGE_ZOOM_RESET_PERCENT)
            updatePageZoomLabel(PAGE_ZOOM_RESET_PERCENT)
            setPageZoomPercent(PAGE_ZOOM_RESET_PERCENT)
        }
    }

    private fun setupReloadPage() {
        findViewById<Button>(R.id.reload_page_button).setOnClickListener {
            requestReload()
            finish()
        }
    }

    private fun updatePageZoomLabel(percent: Int) {
        pageZoomValue.text = "$percent%"
    }

    private fun nearestZoomIndex(percent: Int): Int {
        var bestIndex = 0
        var bestDiff = Int.MAX_VALUE
        PAGE_ZOOM_VALUES.forEachIndexed { index, value ->
            val diff = abs(value - percent)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIndex = index
            }
        }
        return bestIndex
    }

    private fun checkForUpdates() {
        updateStatus.setText(R.string.update_checking)
        checkUpdateButton.isEnabled = false
        UpdateChecker.checkForUpdates(appVersion) { updateAvailable, latestVersion, releaseUrl, errorMessage ->
            runOnUiThread {
                // The check can outlive the screen: showing a dialog on a finished activity
                // throws WindowManager.BadTokenException.
                if (isFinishing || isDestroyed) return@runOnUiThread
                showUpdateResult(updateAvailable, latestVersion, releaseUrl, errorMessage)
            }
        }
    }

    private fun showUpdateResult(
        updateAvailable: Boolean,
        latestVersion: String,
        releaseUrl: String?,
        errorMessage: String?
    ) {
        checkUpdateButton.isEnabled = true
        when {
            errorMessage != null -> updateStatus.text = "检查失败：$errorMessage"
            !updateAvailable || releaseUrl == null ->
                updateStatus.text = getString(R.string.update_up_to_date) + " (v$appVersion)"
            else -> {
                updateStatus.text = getString(R.string.update_available, latestVersion)
                MaterialAlertDialogBuilder(this)
                    .setTitle("发现新版本")
                    .setMessage("上游已有 v$latestVersion 版本。是否在浏览器中打开下载页？")
                    .setPositiveButton("打开") { _, _ -> openInBrowser(releaseUrl) }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
    }

    private val appVersion: String
        @Suppress("DEPRECATION")
        get() = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
        } catch (e: PackageManager.NameNotFoundException) {
            "0"
        }

    private companion object {
        const val TAG = "SettingsActivity"
        const val REQUEST_ASSISTANT_ROLE = 1
        const val REQUEST_IMPORT_PROXY_YAML = 2
        const val PAGE_ZOOM_RESET_PERCENT = 100
        val PAGE_ZOOM_VALUES = intArrayOf(80, 85, 90, 95, 100, 105, 110)
    }
}
