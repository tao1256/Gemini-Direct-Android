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
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.IdRes
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.webmini.app.webview.UpdateChecker
import com.webmini.app.webview.WebViewManagerDialog
import kotlin.math.abs

class SettingsActivity : Activity() {

    private lateinit var checkUpdateButton: Button
    private lateinit var cancelUpdateButton: Button
    private lateinit var updateStatus: TextView
    private lateinit var pageZoomValue: TextView
    private lateinit var pageZoomSeekBar: SeekBar
    private lateinit var embeddedProxyStatus: TextView
    private lateinit var embeddedProxySwitch: MaterialSwitch
    private lateinit var embeddedProxyImportUrlButton: Button
    private lateinit var embeddedProxyImportButton: Button
    private lateinit var embeddedProxyNodesButton: Button
    private lateinit var embeddedProxyClearButton: Button
    private lateinit var embeddedProxyAutoUpdateRow: android.view.View
    private lateinit var embeddedProxyAutoUpdateSummary: TextView
    private lateinit var embeddedProxyAutoUpdateSwitch: MaterialSwitch
    private lateinit var mcpNameStatus: TextView
    private var suppressEmbeddedSwitchListener: Boolean = false
    private var suppressAutoUpdateSwitchListener: Boolean = false
    private var preloadInFlight: Boolean = false
    private var userTouchedEmbeddedSwitch: Boolean = false
    private var pendingInstallApk: java.io.File? = null
    private var isResumedNow: Boolean = false
    private var activeGithubDialog: android.app.Dialog? = null
    private var activeNodeDialog: androidx.appcompat.app.AlertDialog? = null

    private val updateDownloadListener = object : UpdateChecker.DownloadListener {
        override fun onStatusChanged(statusText: String) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                updateStatus.text = statusText
                syncUpdateButtons()
            }
        }

        override fun onFinished(apkFile: java.io.File?, errorMessage: String?, wasCancelled: Boolean) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                syncUpdateButtons()
                when {
                    wasCancelled -> {
                        updateStatus.text = "已取消下载"
                        Toast.makeText(this@SettingsActivity, "已取消更新包下载", Toast.LENGTH_SHORT).show()
                    }
                    apkFile != null -> {
                        if (isResumedNow) {
                            updateStatus.text = "v${UpdateChecker.currentVersionLabel} 下载完成，正在调起系统安装器…"
                            launchApkInstaller(apkFile)
                        } else {
                            pendingInstallApk = apkFile
                            updateStatus.text = "v${UpdateChecker.currentVersionLabel} 已下载完成，回到设置页将自动安装"
                        }
                    }
                    else -> {
                        updateStatus.text = "下载失败：${errorMessage ?: "请检查网络或切换节点后重试"}"
                        Toast.makeText(this@SettingsActivity, "下载失败：${errorMessage ?: "未知错误"}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        findViewById<Button>(R.id.assistant_button).setOnClickListener { openAssistantSettings() }
        findViewById<Button>(R.id.webview_manager_button).setOnClickListener { showWebViewManager() }

        // Persists immediately; takes effect after "Apply & restart". Default ON since v4.6.
        bindPrefSwitch(R.id.webview_optimize_switch, App.PREF_WEBVIEW_OPTIMIZE, "Optimize WebView", App.DEFAULT_WEBVIEW_OPTIMIZE)
        // Off by default. MainActivity re-reads it whenever the loading screen appears.
        bindPrefSwitch(R.id.loading_progress_switch, App.PREF_LOADING_PROGRESS, "Loading progress bar")
        // Safe mode: unloads/reloads document_start enhancement scripts and reloads the main page.
        findViewById<MaterialSwitch>(R.id.safe_mode_switch).apply {
            isChecked = isSafeModeEnabled()
            setOnCheckedChangeListener { _, checked ->
                setSafeModeEnabled(checked)
                WebViewPrewarmer.invalidateForSafeModeChange()
                requestReload()
                Toast.makeText(
                    this@SettingsActivity,
                    if (checked) R.string.safe_mode_toast_enabled else R.string.safe_mode_toast_disabled,
                    Toast.LENGTH_SHORT,
                ).show()
                Log.i(TAG, "Safe mode -> $checked")
            }
        }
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
                refreshMcpNameUi()
                Log.i(TAG, "MCP quick chip -> $checked")
            }
        }
        mcpNameStatus = findViewById(R.id.mcp_name_status)
        findViewById<Button>(R.id.mcp_name_edit_button).setOnClickListener { showEditMcpNameDialog() }
        findViewById<Button>(R.id.mcp_guide_button).setOnClickListener {
            openGitHubViaProxyOrBrowser(SiteConfig.MCP_GUIDE_URL, "MCP 连接教程")
        }
        refreshMcpNameUi()
        findViewById<MaterialSwitch>(R.id.mcp_auto_allow_switch).apply {
            isChecked = isMcpAutoAllowEnabled()
            setOnCheckedChangeListener { _, checked ->
                setMcpAutoAllowEnabled(checked)
                Log.i(TAG, "MCP auto-allow -> $checked")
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
        embeddedProxyImportUrlButton = findViewById(R.id.embedded_proxy_import_url_button)
        embeddedProxyImportButton = findViewById(R.id.embedded_proxy_import_button)
        embeddedProxyNodesButton = findViewById(R.id.embedded_proxy_nodes_button)
        embeddedProxyClearButton = findViewById(R.id.embedded_proxy_clear_button)
        embeddedProxyAutoUpdateRow = findViewById(R.id.embedded_proxy_auto_update_row)
        embeddedProxyAutoUpdateSummary = findViewById(R.id.embedded_proxy_auto_update_summary)
        embeddedProxyAutoUpdateSwitch = findViewById(R.id.embedded_proxy_auto_update_switch)
        embeddedProxySwitch.isChecked = isEmbeddedProxyEnabled()
        embeddedProxySwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressEmbeddedSwitchListener) return@setOnCheckedChangeListener
            userTouchedEmbeddedSwitch = true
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
        embeddedProxyImportUrlButton.setOnClickListener { showImportSubUrlDialog() }
        embeddedProxyImportButton.setOnClickListener { openYamlImportPicker() }
        embeddedProxyNodesButton.setOnClickListener { showNodeSelectorDialog() }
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
        embeddedProxyAutoUpdateSwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressAutoUpdateSwitchListener) return@setOnCheckedChangeListener
            setEmbeddedProxyAutoUpdateSubEnabled(checked)
            Log.i(TAG, "Embedded proxy 7-day auto-update -> $checked")
        }
        refreshEmbeddedProxyUi()

        setupPageZoom()
        setupReloadPage()

        checkUpdateButton = findViewById(R.id.check_update_button)
        cancelUpdateButton = findViewById(R.id.cancel_update_button)
        updateStatus = findViewById(R.id.update_status)
        checkUpdateButton.setText(R.string.check_for_updates)
        checkUpdateButton.setOnClickListener { checkForUpdates() }
        cancelUpdateButton.setOnClickListener { UpdateChecker.cancelDownload(applicationContext) }
        findViewById<Button>(R.id.open_github_button).setOnClickListener {
            openGitHubViaProxyOrBrowser("https://github.com/${SiteConfig.RELEASES_REPO}", "GitHub 开源仓库")
        }

        findViewById<TextView>(R.id.about_version).text = "v$appVersion"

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
        isResumedNow = true
        if (::embeddedProxyStatus.isInitialized) {
            refreshEmbeddedProxyUi()
        }
        if (::mcpNameStatus.isInitialized) {
            refreshMcpNameUi()
        }
        if (::checkUpdateButton.isInitialized) {
            UpdateChecker.setDownloadListener(updateDownloadListener)
            syncUpdateButtons()
            if (UpdateChecker.isDownloading() && UpdateChecker.currentStatusText.isNotEmpty()) {
                updateStatus.text = UpdateChecker.currentStatusText
            }
        }
        UpdateChecker.consumeCompletedApk()?.let { completed ->
            pendingInstallApk = completed
            LocalNotifier.cancelUpdateDownloadNotification(this)
        }
        pendingInstallApk?.let { apk ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                pendingInstallApk = null
                launchApkInstaller(apk)
            }
        }
    }

    private fun syncUpdateButtons() {
        val active = UpdateChecker.isDownloading()
        checkUpdateButton.isEnabled = !active
        cancelUpdateButton.visibility = if (active) android.view.View.VISIBLE else android.view.View.GONE
    }

    override fun onPause() {
        isResumedNow = false
        UpdateChecker.setDownloadListener(null)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Never kill the embedded proxy process while an update APK download is still running!
        if (!isChangingConfigurations &&
            !UpdateChecker.isDownloading() &&
            !MainActivity.isCurrentlyForeground() &&
            EmbeddedProxyManager.isRunning()
        ) {
            EmbeddedProxyManager.scheduleIdleStop(15_000L)
        }
    }

    override fun onDestroy() {
        runCatching { activeGithubDialog?.dismiss() }
        activeGithubDialog = null
        runCatching { activeNodeDialog?.dismiss() }
        activeNodeDialog = null
        super.onDestroy()
    }

    private fun refreshMcpNameUi() {
        val name = getMcpConnectorName()
        mcpNameStatus.text = if (isMcpChipEnabled()) {
            "当前挂载：@$name（点电脑图标自动挂载 @$name）"
        } else {
            "当前名称：@$name（电脑快捷图标已关闭，仍用于小组件与自动授权匹配）"
        }
    }

    private fun showEditMcpNameDialog() {
        val d = resources.displayMetrics.density
        val input = EditText(this).apply {
            setText(getMcpConnectorName())
            hint = "例如：我的电脑、助手"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            setSelection(text.length)
        }
        val box = FrameLayout(this).apply {
            setPadding((22 * d).toInt(), (10 * d).toInt(), (22 * d).toInt(), (4 * d).toInt())
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("自定义 MCP 挂载名称")
            .setMessage("请填写你在网页版 Gemini 中为电脑 MCP 连接器设置的名称（留空则恢复默认「我的电脑」）：")
            .setView(box)
            .setPositiveButton("保存") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                setMcpConnectorName(raw)
                val saved = getMcpConnectorName()
                refreshMcpNameUi()
                LocalNotifier.syncQuickAskBanner(this, force = true)
                Toast.makeText(this, "已设为 @$saved（返回主页即时生效）", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("恢复默认") { _, _ ->
                setMcpConnectorName(DEFAULT_MCP_NAME)
                refreshMcpNameUi()
                LocalNotifier.syncQuickAskBanner(this, force = true)
                Toast.makeText(this, "已恢复默认 @$DEFAULT_MCP_NAME", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showImportSubUrlDialog() {
        val d = resources.displayMetrics.density
        val savedUrl = getEmbeddedProxySubUrl()
        val input = EditText(this).apply {
            setText(savedUrl)
            hint = "粘贴 https:// 订阅链接（支持 Clash YAML / 通用 Base64）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            setSelection(text.length)
        }
        val box = FrameLayout(this).apply {
            setPadding((22 * d).toInt(), (10 * d).toInt(), (22 * d).toInt(), (4 * d).toInt())
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (savedUrl.isNotEmpty()) "更新 / 修改订阅链接" else "从订阅链接导入")
            .setMessage("支持常见机场 Clash YAML 订阅以及通用 Base64 / 节点链接订阅（仅允许 https://）：")
            .setView(box)
            .setPositiveButton("导入并启动") { _, _ ->
                val url = input.text?.toString()?.trim().orEmpty()
                if (url.isEmpty()) {
                    Toast.makeText(this, "请输入订阅链接", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                startImportFromUrl(url)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun setProxyImportControlsEnabled(enabled: Boolean) {
        embeddedProxyImportUrlButton.isEnabled = enabled
        embeddedProxyImportButton.isEnabled = enabled
        embeddedProxyNodesButton.isEnabled = enabled
        embeddedProxyClearButton.isEnabled = enabled
        embeddedProxySwitch.isEnabled = enabled
        embeddedProxyAutoUpdateSwitch.isEnabled = enabled && getEmbeddedProxySubUrl().isNotEmpty()
    }

    private fun startImportFromUrl(url: String) {
        setProxyImportControlsEnabled(false)
        embeddedProxyStatus.text = "正在拉取订阅并解析节点…"
        val appCtx = applicationContext
        val activityRef = java.lang.ref.WeakReference(this)
        kotlin.concurrent.thread(name = "import-proxy-sub-url", isDaemon = true) {
            val res = ProxySubscriptionFetcher.importFromUrl(appCtx, url)
            val act = activityRef.get() ?: return@thread
            act.runOnUiThread {
                val live = activityRef.get() ?: return@runOnUiThread
                if (live.isFinishing || live.isDestroyed) return@runOnUiThread
                live.setProxyImportControlsEnabled(true)
                live.handleProxyImportResult(appCtx, res)
            }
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
            setProxyImportControlsEnabled(false)
            embeddedProxyStatus.text = "正在解析并启动内置核心…"
            val appCtx = applicationContext
            val activityRef = java.lang.ref.WeakReference(this)
            kotlin.concurrent.thread(name = "import-proxy-yaml", isDaemon = true) {
                val res = EmbeddedProxyConfig.importFromUri(appCtx, uri)
                val act = activityRef.get() ?: return@thread
                act.runOnUiThread {
                    val live = activityRef.get() ?: return@runOnUiThread
                    if (live.isFinishing || live.isDestroyed) return@runOnUiThread
                    live.setProxyImportControlsEnabled(true)
                    live.handleProxyImportResult(appCtx, res)
                }
            }
        }
    }

    private fun handleProxyImportResult(appCtx: android.content.Context, res: EmbeddedProxyConfig.ImportResult) {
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

    private fun refreshEmbeddedProxyUi() {
        val hasBin = EmbeddedProxyManager.hasCoreBinary(this)
        val hasCfg = EmbeddedProxyConfig.hasConfig(this)
        if (!hasCfg && !isEmbeddedProxyPreloadDone() && !preloadInFlight) {
            preloadInFlight = true
            val appCtx = applicationContext
            val liveRef = java.lang.ref.WeakReference(this)
            kotlin.concurrent.thread(name = "settings-proxy-preload", isDaemon = true) {
                var ok = false
                try {
                    ok = EmbeddedProxyConfig.ensurePreloadedIfAvailable(appCtx)
                } catch (t: Throwable) {
                    Log.w(TAG, "settings-proxy-preload failed", t)
                } finally {
                    val live = liveRef.get()
                    if (live != null && !live.isFinishing && !live.isDestroyed) {
                        live.runOnUiThread {
                            if (live.isFinishing || live.isDestroyed) return@runOnUiThread
                            live.preloadInFlight = false
                            if (ok && !live.userTouchedEmbeddedSwitch) {
                                live.suppressEmbeddedSwitchListener = true
                                live.embeddedProxySwitch.isChecked = live.isEmbeddedProxyEnabled()
                                live.suppressEmbeddedSwitchListener = false
                            }
                            live.refreshEmbeddedProxyUi()
                        }
                    }
                }
            }
        }
        val enabled = isEmbeddedProxyEnabled()
        val nodes = getEmbeddedProxyNodeCount()
        val src = getEmbeddedProxySourceName()
        val hasSubUrl = getEmbeddedProxySubUrl().isNotEmpty()
        val manualNode = getEmbeddedProxyManualNode()
        embeddedProxyImportUrlButton.text = if (hasSubUrl) "更新订阅链接" else getString(R.string.embedded_proxy_import_url)
        embeddedProxyNodesButton.visibility = if (hasBin && hasCfg && enabled) android.view.View.VISIBLE else android.view.View.GONE
        embeddedProxyClearButton.visibility = if (hasCfg) android.view.View.VISIBLE else android.view.View.GONE
        embeddedProxyAutoUpdateRow.visibility = if (hasCfg) android.view.View.VISIBLE else android.view.View.GONE
        suppressAutoUpdateSwitchListener = true
        embeddedProxyAutoUpdateSwitch.isChecked = isEmbeddedProxyAutoUpdateSubEnabled()
        embeddedProxyAutoUpdateSwitch.isEnabled = hasSubUrl
        suppressAutoUpdateSwitchListener = false
        embeddedProxyAutoUpdateSummary.text = if (!hasSubUrl) {
            "通过 HTTPS 订阅链接导入后可启用每 7 天自动静默更新"
        } else {
            val lastMs = getEmbeddedProxyLastSubUpdateMs()
            if (lastMs > 0L) {
                val days = ((System.currentTimeMillis() - lastMs) / (24L * 60L * 60L * 1000L)).coerceAtLeast(0L)
                val ago = if (days == 0L) "今天已更新" else "${days} 天前更新"
                "启动后静默拉取最新节点，失败保留原配置（$ago）"
            } else {
                getString(R.string.embedded_proxy_auto_update_summary)
            }
        }
        val modeTag = if (manualNode.isNotEmpty()) "手动：$manualNode" else "自动优选"
        embeddedProxyStatus.text = when {
            !hasBin -> "当前设备架构不支持内置核心（请使用外部 Clash Meta）"
            !hasCfg && preloadInFlight -> "正在检查内置代理配置…"
            !hasCfg -> "未导入配置 · 粘贴订阅链接或选 YAML 即可免开 Clash 秒连"
            !enabled -> "已停用 · 已存 $nodes 个节点（$src）"
            EmbeddedProxyManager.isRunning() -> "运行中 · $modeTag · $nodes 个节点（127.0.0.1:${EmbeddedProxyManager.activePort} · $src）"
            else -> "已就绪 · $modeTag · $nodes 个节点（$src · 返回主页自动启动）"
        }
    }

    private fun showNodeSelectorDialog() {
        val appCtx = applicationContext
        val activityRef = java.lang.ref.WeakReference(this)
        val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
        val testing = java.util.concurrent.atomic.AtomicBoolean(false)
        val switchSeq = java.util.concurrent.atomic.AtomicLong(0L)
        val d = resources.displayMetrics.density

        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (10 * d).toInt(), (20 * d).toInt(), (4 * d).toInt())
        }
        val statusView = TextView(this).apply {
            text = "正在连接内置代理核心并读取节点…"
            textSize = 13f
            setPadding(0, 0, 0, (10 * d).toInt())
        }
        val listView = android.widget.ListView(this).apply {
            dividerHeight = (1 * d).toInt().coerceAtLeast(1)
        }
        val listHeight = (resources.displayMetrics.heightPixels * 0.48f).toInt().coerceIn((220 * d).toInt(), (420 * d).toInt())
        root.addView(statusView)
        root.addView(listView, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            listHeight,
        ))

        val items = mutableListOf<String>() // Row 0 = EmbeddedProxyConfig.AUTO_GROUP, rows 1..N = concrete nodes
        val delays = java.util.concurrent.ConcurrentHashMap<String, Int>() // >0 ms, -1 timeout, -2 testing
        var currentSelection = EmbeddedProxyConfig.AUTO_GROUP
        var resolvedNode = ""

        val adapter = object : android.widget.ArrayAdapter<String>(this, 0, items) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val row = (convertView as? android.widget.LinearLayout) ?: android.widget.LinearLayout(context).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding((6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt())
                    val nameTv = TextView(context).apply {
                        id = android.R.id.text1
                        textSize = 14f
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                    val badgeTv = TextView(context).apply {
                        id = android.R.id.text2
                        textSize = 12f
                        setPadding((10 * d).toInt(), 0, 0, 0)
                    }
                    addView(nameTv, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(badgeTv, android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    ))
                }
                val item = getItem(position).orEmpty()
                val isAuto = (item == EmbeddedProxyConfig.AUTO_GROUP)
                val isSelected = (item == currentSelection)
                val nameTv = row.findViewById<TextView>(android.R.id.text1)
                val badgeTv = row.findViewById<TextView>(android.R.id.text2)

                val label = if (isAuto) "⚡ 自动优选（默认）" else item
                nameTv.text = if (isSelected) "✓ $label" else label
                nameTv.setTypeface(null, if (isSelected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)

                if (isAuto) {
                    badgeTv.text = if (isSelected && resolvedNode.isNotEmpty() && resolvedNode != EmbeddedProxyConfig.AUTO_GROUP) {
                        "当前生效"
                    } else {
                        "智能分档"
                    }
                    badgeTv.setTextColor(android.graphics.Color.parseColor("#6B7280"))
                } else {
                    val ms = delays[item]
                    when {
                        ms == null -> {
                            badgeTv.text = ""
                        }
                        ms == -2 -> {
                            badgeTv.text = "测速中…"
                            badgeTv.setTextColor(android.graphics.Color.parseColor("#6B7280"))
                        }
                        ms <= 0 -> {
                            badgeTv.text = "超时"
                            badgeTv.setTextColor(android.graphics.Color.parseColor("#DC2626"))
                        }
                        ms < 350 -> {
                            badgeTv.text = "$ms ms"
                            badgeTv.setTextColor(android.graphics.Color.parseColor("#16A34A"))
                        }
                        ms < 900 -> {
                            badgeTv.text = "$ms ms"
                            badgeTv.setTextColor(android.graphics.Color.parseColor("#D97706"))
                        }
                        else -> {
                            badgeTv.text = "$ms ms"
                            badgeTv.setTextColor(android.graphics.Color.parseColor("#DC2626"))
                        }
                    }
                }
                return row
            }
        }
        listView.adapter = adapter

        fun updateStatusBanner() {
            statusView.text = if (currentSelection == EmbeddedProxyConfig.AUTO_GROUP) {
                val cur = resolvedNode.takeIf { it.isNotEmpty() && it != EmbeddedProxyConfig.AUTO_GROUP }
                if (cur != null) "当前模式：自动优选 · 正在使用：$cur" else "当前模式：自动优选（按家宽 / 主力 / 港澳 / 备用分档）"
            } else {
                "当前模式：手动锁定 · $currentSelection"
            }
        }

        if (isFinishing || isDestroyed) return
        runCatching { activeNodeDialog?.dismiss() }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("代理节点与延迟测速")
            .setView(root)
            .setPositiveButton("全部测速", null)
            .setNegativeButton("关闭", null)
            .create()
        activeNodeDialog = dialog

        dialog.setOnDismissListener {
            dismissed.set(true)
            if (activeNodeDialog === dialog) activeNodeDialog = null
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in items.indices) return@setOnItemClickListener
            val chosen = items[position]
            val seq = switchSeq.incrementAndGet()
            statusView.text = "正在切换至 ${if (chosen == EmbeddedProxyConfig.AUTO_GROUP) "自动优选" else chosen}…"
            kotlin.concurrent.thread(name = "proxy-select-node", isDaemon = true) {
                val ok = EmbeddedProxyController.selectNode(appCtx, chosen)
                val updated = if (ok && seq == switchSeq.get()) EmbeddedProxyController.fetchGroupStatus() else null
                val act = activityRef.get() ?: return@thread
                act.runOnUiThread {
                    val live = activityRef.get() ?: return@runOnUiThread
                    if (dismissed.get() || seq != switchSeq.get() || live.isFinishing || live.isDestroyed) return@runOnUiThread
                    if (ok) {
                        currentSelection = updated?.currentSelection ?: chosen
                        resolvedNode = updated?.resolvedNode ?: chosen
                        updateStatusBanner()
                        adapter.notifyDataSetChanged()
                        live.refreshEmbeddedProxyUi()
                        val msg = if (chosen == EmbeddedProxyConfig.AUTO_GROUP) {
                            "已恢复自动优选模式"
                        } else {
                            "已手动锁定节点：$chosen"
                        }
                        Toast.makeText(live, msg, Toast.LENGTH_SHORT).show()
                    } else {
                        updateStatusBanner()
                        Toast.makeText(live, "节点切换失败，请确认内核已运行", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        dialog.show()
        val testButton = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        testButton?.isEnabled = false
        testButton?.setOnClickListener {
            val concreteNodes = items.filter { it != EmbeddedProxyConfig.AUTO_GROUP }
            if (concreteNodes.isEmpty() || !testing.compareAndSet(false, true)) return@setOnClickListener
            testButton.isEnabled = false
            testButton.text = "测速中…"
            for (n in concreteNodes) delays[n] = -2
            adapter.notifyDataSetChanged()

            EmbeddedProxyController.testAllNodesAsync(
                nodes = concreteNodes,
                isCancelled = { dismissed.get() || activityRef.get()?.let { it.isFinishing || it.isDestroyed } != false },
                onNodeResult = { node, ms ->
                    delays[node] = ms ?: -1
                    val act = activityRef.get() ?: return@testAllNodesAsync
                    act.runOnUiThread {
                        if (!dismissed.get() && !act.isFinishing && !act.isDestroyed) {
                            adapter.notifyDataSetChanged()
                        }
                    }
                },
                onComplete = {
                    testing.set(false)
                    val act = activityRef.get() ?: return@testAllNodesAsync
                    act.runOnUiThread {
                        if (!dismissed.get() && !act.isFinishing && !act.isDestroyed) {
                            testButton.isEnabled = true
                            testButton.text = "全部测速"
                            adapter.notifyDataSetChanged()
                        }
                    }
                },
            )
        }

        val loadNodes = {
            kotlin.concurrent.thread(name = "proxy-fetch-nodes", isDaemon = true) {
                var status: EmbeddedProxyController.GroupStatus? = null
                for (attempt in 0 until 8) {
                    if (dismissed.get()) return@thread
                    status = EmbeddedProxyController.fetchGroupStatus()
                    if (status != null) break
                    try {
                        Thread.sleep(120L)
                    } catch (_: InterruptedException) {
                        return@thread
                    }
                }
                val act = activityRef.get() ?: return@thread
                act.runOnUiThread {
                    val live = activityRef.get() ?: return@runOnUiThread
                    if (dismissed.get() || live.isFinishing || live.isDestroyed) return@runOnUiThread
                    live.refreshEmbeddedProxyUi()
                    if (status == null || status.nodes.isEmpty()) {
                        statusView.text = "未能读取到节点列表（请确认内置代理已启动）"
                        testButton?.isEnabled = false
                    } else {
                        currentSelection = status.currentSelection
                        resolvedNode = status.resolvedNode
                        items.clear()
                        items.add(EmbeddedProxyConfig.AUTO_GROUP)
                        items.addAll(status.nodes)
                        updateStatusBanner()
                        adapter.notifyDataSetChanged()
                        testButton?.isEnabled = true
                    }
                }
            }
        }

        if (EmbeddedProxyManager.isRunning()) {
            loadNodes()
        } else {
            EmbeddedProxyManager.ensureStarted(appCtx, applyToWebView = false) { started ->
                val act = activityRef.get() ?: return@ensureStarted
                act.runOnUiThread {
                    val live = activityRef.get() ?: return@runOnUiThread
                    if (dismissed.get() || live.isFinishing || live.isDestroyed) return@runOnUiThread
                    if (started) {
                        loadNodes()
                    } else {
                        statusView.text = "内置核心启动失败：${EmbeddedProxyManager.lastError ?: "请检查配置"}"
                        live.refreshEmbeddedProxyUi()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LocalNotifier.REQ_POST_NOTIFICATIONS) {
            LocalNotifier.syncQuickAskBanner(this, force = true)
        }
    }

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
        val activityRef = java.lang.ref.WeakReference(this)
        val currentVersion = appVersion
        val runCheck = {
            UpdateChecker.checkForUpdates(currentVersion) { updateAvailable, latestVersion, asset, errorMessage ->
                val act = activityRef.get() ?: return@checkForUpdates
                act.runOnUiThread {
                    val live = activityRef.get() ?: return@runOnUiThread
                    if (live.isFinishing || live.isDestroyed) return@runOnUiThread
                    live.showUpdateResult(updateAvailable, latestVersion, asset, errorMessage)
                }
            }
        }
        // Automatically wake the embedded Mihomo core first so GitHub API works even when Settings
        // was opened directly from the launcher shortcut with zero external Clash/VPN running!
        if (EmbeddedProxyManager.shouldUseEmbedded(this) && !EmbeddedProxyManager.isRunning()) {
            updateStatus.text = "正在启动内置代理以连接 GitHub…"
            EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = false) {
                val act = activityRef.get() ?: return@ensureStarted
                act.runOnUiThread {
                    val live = activityRef.get() ?: return@runOnUiThread
                    if (live.isFinishing || live.isDestroyed) return@runOnUiThread
                    live.refreshEmbeddedProxyUi()
                    live.updateStatus.setText(R.string.update_checking)
                    runCheck()
                }
            }
        } else {
            runCheck()
        }
    }

    private fun showUpdateResult(
        updateAvailable: Boolean,
        latestVersion: String,
        asset: UpdateChecker.ReleaseAssetInfo?,
        errorMessage: String?
    ) {
        checkUpdateButton.isEnabled = true
        when {
            errorMessage != null -> updateStatus.text = "检查失败：$errorMessage"
            !updateAvailable || asset == null ->
                updateStatus.text = getString(R.string.update_up_to_date) + " (v$appVersion)"
            else -> {
                updateStatus.text = getString(R.string.update_available, latestVersion)
                val builder = MaterialAlertDialogBuilder(this)
                    .setTitle("发现新版本 v$latestVersion")
                    .setMessage("GitHub 已有最新版 v$latestVersion，覆盖安装可保留登录态与代理配置。")
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("更新") { _, _ ->
                        if (asset.isDirectApk) {
                            startInAppApkDownload(asset, latestVersion)
                        } else {
                            openGitHubViaProxyOrBrowser(asset.pageUrl, "GitHub Releases")
                        }
                    }
                builder.show()
            }
        }
    }

    private fun startInAppApkDownload(asset: UpdateChecker.ReleaseAssetInfo, latestVersion: String) {
        checkUpdateButton.isEnabled = false
        cancelUpdateButton.visibility = android.view.View.VISIBLE
        EmbeddedProxyManager.cancelIdleStop()
        updateStatus.text = "正在通过内置代理下载 v$latestVersion（0%）…"
        val appCtx = applicationContext
        val activityRef = java.lang.ref.WeakReference(this)
        val beginDownload = {
            UpdateChecker.setDownloadListener(activityRef.get()?.updateDownloadListener)
            UpdateChecker.downloadApkViaProxy(
                context = appCtx,
                asset = asset,
                versionLabel = latestVersion,
            )
        }
        if (EmbeddedProxyManager.shouldUseEmbedded(this) && !EmbeddedProxyManager.isRunning()) {
            EmbeddedProxyManager.ensureStarted(appCtx, applyToWebView = false) {
                val act = activityRef.get()
                if (act != null) {
                    act.runOnUiThread {
                        val live = activityRef.get()
                        if (live != null && !live.isFinishing && !live.isDestroyed) {
                            beginDownload()
                        } else {
                            UpdateChecker.downloadApkViaProxy(appCtx, asset, latestVersion)
                        }
                    }
                } else {
                    UpdateChecker.downloadApkViaProxy(appCtx, asset, latestVersion)
                }
            }
        } else {
            beginDownload()
        }
    }

    private fun launchApkInstaller(apkFile: java.io.File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = apkFile
            Toast.makeText(this, "请先允许「安装未知应用」权限，授权后将自动继续安装", Toast.LENGTH_LONG).show()
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName"),
                    ),
                )
            } catch (_: Throwable) {
                pendingInstallApk = null
                Toast.makeText(this, "无法打开安装权限设置，请在系统设置中允许本应用安装未知应用", Toast.LENGTH_LONG).show()
            }
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // Prefer a system package installer so third-party apps claiming APK MIME cannot hijack the URI.
            @Suppress("DEPRECATION")
            val systemInstallerPkg = runCatching {
                packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    .firstOrNull { ri ->
                        val ai = ri.activityInfo?.applicationInfo
                        ai != null && (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    }?.activityInfo?.packageName
            }.getOrNull()
            if (!systemInstallerPkg.isNullOrBlank()) {
                intent.setPackage(systemInstallerPkg)
            }
            startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "launchApkInstaller failed", t)
            Toast.makeText(this, "无法调起安装器：${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Opens GitHub pages (repo / MCP guide / Releases) inside an isolated in-app WebView when the
     * embedded Mihomo core is active (since external browsers do NOT inherit our process-scoped
     * ProxyController override). Falls back to the system browser when external VPN is active.
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun openGitHubViaProxyOrBrowser(url: String, title: String) {
        fun isGitHubHost(host: String?): Boolean {
            val h = host?.trim()?.trimEnd('.')?.lowercase().orEmpty()
            return h == "github.com" || h.endsWith(".github.com") ||
                h == "githubusercontent.com" || h.endsWith(".githubusercontent.com") ||
                h == "githubassets.com" || h.endsWith(".githubassets.com")
        }

        val initialUri = runCatching { Uri.parse(url) }.getOrNull()
        val initialAllowed = initialUri != null &&
            "https".equals(initialUri.scheme, ignoreCase = true) &&
            isGitHubHost(initialUri.host)
        if (!initialAllowed) {
            openInBrowser(url)
            return
        }
        if (!EmbeddedProxyManager.shouldUseEmbedded(this)) {
            openInBrowser(url)
            return
        }
        if (isFinishing || isDestroyed) return
        runCatching { activeGithubDialog?.dismiss() }

        val d = resources.displayMetrics.density
        val dialog = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        activeGithubDialog = dialog

        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.parseColor("#0D1117"))
        }
        val topBar = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt())
            setBackgroundColor(android.graphics.Color.parseColor("#161B22"))
        }
        val backBtn = android.widget.Button(this).apply {
            text = "←"
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            background = null
            minWidth = (40 * d).toInt()
            minimumWidth = (40 * d).toInt()
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(android.graphics.Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = android.widget.LinearLayout.LayoutParams(
                0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply {
                marginStart = (4 * d).toInt()
                marginEnd = (6 * d).toInt()
            }
        }
        val extBtn = android.widget.Button(this).apply {
            text = "外部打开"
            textSize = 12f
            setTextColor(android.graphics.Color.parseColor("#58A6FF"))
            background = null
            minWidth = 0
            minimumWidth = 0
            setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
        }
        val closeBtn = android.widget.Button(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(android.graphics.Color.WHITE)
            background = null
            minWidth = (40 * d).toInt()
            minimumWidth = (40 * d).toInt()
        }
        topBar.addView(backBtn)
        topBar.addView(titleView)
        topBar.addView(extBtn)
        topBar.addView(closeBtn)

        val progressBar = android.widget.ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal,
        ).apply {
            max = 100
            progress = 10
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                (3 * d).toInt().coerceAtLeast(3),
            )
        }

        val webView = android.webkit.WebView(this).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                settings.safeBrowsingEnabled = true
            }
        }

        fun shouldAllowOrOpen(u: Uri?, isMainFrame: Boolean): Boolean {
            if (u == null) return true
            val scheme = u.scheme?.lowercase()
            if (scheme == "https" && isGitHubHost(u.host)) return false
            if (isMainFrame && (scheme == "http" || scheme == "https")) {
                openInBrowser(u.toString())
            }
            return true
        }

        webView.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onProgressChanged(view: android.webkit.WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress >= 100) android.view.View.GONE else android.view.View.VISIBLE
            }
        }
        webView.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: android.webkit.WebView?,
                request: android.webkit.WebResourceRequest?,
            ): Boolean {
                val req = request ?: return true
                return shouldAllowOrOpen(req.url, req.isForMainFrame)
            }

            @Deprecated("API 21-23 compatibility")
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, targetUrl: String?): Boolean {
                val parsed = targetUrl?.let { runCatching { Uri.parse(it) }.getOrNull() }
                return shouldAllowOrOpen(parsed, isMainFrame = true)
            }

            override fun onRenderProcessGone(
                view: android.webkit.WebView?,
                detail: android.webkit.RenderProcessGoneDetail?,
            ): Boolean {
                Log.w(TAG, "In-app GitHub WebView render process gone (didCrash=${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) detail?.didCrash() else "n/a"})")
                runCatching { dialog.dismiss() }
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this@SettingsActivity, "内置页面渲染异常，已自动关闭，可重试或外部打开", Toast.LENGTH_SHORT).show()
                }
                return true
            }
        }

        backBtn.setOnClickListener {
            if (webView.canGoBack()) webView.goBack() else dialog.dismiss()
        }
        extBtn.setOnClickListener {
            openInBrowser(webView.url?.takeIf { it.startsWith("https://") } ?: url)
        }
        closeBtn.setOnClickListener { dialog.dismiss() }

        root.addView(topBar)
        root.addView(progressBar)
        root.addView(webView)
        dialog.setContentView(root)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                if (webView.canGoBack()) {
                    webView.goBack()
                    true
                } else {
                    dialog.dismiss()
                    true
                }
            } else {
                false
            }
        }
        var destroyed = false
        dialog.setOnDismissListener {
            if (activeGithubDialog === dialog) activeGithubDialog = null
            if (!destroyed) {
                destroyed = true
                runCatching {
                    webView.stopLoading()
                    (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                    webView.destroy()
                }
            }
        }
        dialog.show()

        val actRef = java.lang.ref.WeakReference(this)
        val wvRef = java.lang.ref.WeakReference(webView)
        val dialogRef = java.lang.ref.WeakReference(dialog)
        EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = true) { _ ->
            val act = actRef.get() ?: return@ensureStarted
            act.runOnUiThread {
                val live = actRef.get() ?: return@runOnUiThread
                val wv = wvRef.get() ?: return@runOnUiThread
                val dlg = dialogRef.get() ?: return@runOnUiThread
                if (!destroyed && !live.isFinishing && !live.isDestroyed && dlg.isShowing) {
                    wv.loadUrl(url)
                }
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
        const val TAG = SiteConfig.LOG_TAG
        const val REQUEST_ASSISTANT_ROLE = 1
        const val REQUEST_IMPORT_PROXY_YAML = 2
        const val PAGE_ZOOM_RESET_PERCENT = DEFAULT_PAGE_ZOOM
        val PAGE_ZOOM_VALUES = intArrayOf(80, 85, 90, 95, 100, 105, 110)
    }
}
