## Gemini Direct v6.2.1 — 根治小组件模型目录卡死 · 新增可选 MCP 权限自动确认 · 多引擎零信任全量稳定性加固

`v6.2.1` 是针对 `v6.2` 真实使用反馈并历经 **多引擎交叉深度审计 + 双路独立子体零信任复核 + 真机端到端实测** 打造的高稳定性收口版本。

---

### ✨ 本次核心更新

#### 1. 🚀 彻底根治桌面小组件「模型正在加载中」卡死
- **修复主进程存活时的静默探测与重连链路**：解决主界面存活、断网恢复或半透明小组件浮窗覆盖断网主界面时 `!isForeground` 阻断重新同步的问题；支持多账号 `/u/<N>/app` 路径识别。
- **12 秒超时兜底与一键重试**：小组件展开模型菜单自动强制触发刷新，12 秒未返回明确展示「重新同步」重试入口；切入空目录模式（如「任务」）后离屏切模完成自动衔接探测，并优先于附件预上传防吞触发。
- **保留历史与锁定态**：离屏探测安全保护已解锁的「任务」模式开关与未解锁模型 `🔒` 徽标，不再因短暂空采样被误抹除。

#### 2. 🤖 新增可选开关「自动确认 MCP 工具权限」（默认关闭）
- **省去重复手动点允许**：在 **`Gemini 设置 → MCP 远程连接电脑`** 新增独立开关（**默认关闭**），开启后实时同步至页面，遇到你自己配置的 `@MCP`（如 `@我的电脑`）工具授权卡片时自动点击 **「始终允许」**（无则兜底 **「允许一次」**），关闭开关后立即彻底停用。
- **6 重防误点安全隔离**：
  - **结构化标题区匹配**：仅校验授权问句及上方连接器标题块，彻底隔离下方工具参数/路径预览区，防止第三方 MCP 参数里出现同名文字绕过；
  - **严格拦截第三方应用与危险名称**：拒绝 Gmail / Google Drive / Keep / GitHub / Notion / Slack 等第三方应用权限卡，拒绝同名、单字或通用词配置；
  - **严格边界与防误触**：同卡片必须存在可见且未禁用的拒绝按钮、严格容器扩界早停守卫、过滤 `<mat-icon>` 图标连字、450 ms 扫描节流 + 600 ms 点击冷却，以及后台看护 1.8 s 宽限窗避免误发通知或提前冻结流式回复。

#### 3. 🛡️ 多引擎深度审计与全链路稳定性 / 安全加固
- **生命周期与后台零耗电闭环**：`MainActivity` 引入 `bgLifecycleEpoch` 与 `bgWatchUntilMs` 单调时钟保护，确保后台流式回复看护不被探针提前打断、代理先就绪再唤醒、重建 WebView 不操作旧实例、后台探测不误杀前台小组件内置代理；页面恢复成功后自动关闭陈旧不可取消离线弹窗；严守 `hasBlockingDialog()` 红线确保侧边栏「删除对话？」弹窗零闪退。
- **预热器内存与渲染崩溃防线**：`WebViewPrewarmer` 将 `onRenderProcessGone` 改为安全延迟销毁，统一预上传与切模互斥，收紧 16 MiB 单文件 / 24 MB 队列 Base64 预占预算与失败提交即时回滚清理。
- **网络、导航与设置页安全加固**：`ProxySubscriptionFetcher` 实现预解析全量 IP 拦截（补齐 RFC IPv4/IPv6 保留网段）+ 完整保留 TLS SNI + 20 s/30 s 全局连接/读取超时上限；`NavigationPolicy` / `PopupManager` 收紧非 HTTPS 信任撤销与无 host 外链弹窗释放；`SettingsActivity` 代理预加载离 UI 线程 + `WeakReference` 防泄漏，关闭电脑图标时实时联动状态文案。

---

### 🌍 What's New in v6.2.1 (English Summary)
- **Fixed Widget "Loading Models..." Hang**: Resolved skipped background catalog probes when `MainActivity` is alive, transparent Quick-Ask overlay `!isForeground` reload blocks, multi-account `/u/<N>/app` routing, and offscreen mode-switch probe ordering; added a 12 s timeout with explicit retry UI and protected persisted `Task` mode & `🔒` locked models.
- **Optional "Auto-Confirm MCP Tool Permissions" Toggle (Off by Default)**: Added an optional toggle in Settings that auto-clicks **Always allow** (falling back to **Allow once**) strictly for permission cards matching your configured `@MCP` connector name, hardened with 6-layer anti-misclick isolation (structured header-only owner matching excluding parameter previews, third-party/generic/short-name blocking, visible deny-button & strict container boundary stops, 450 ms scan throttling + 600 ms click cooldown, and a 1.8 s background-watcher grace window).
- **Multi-Engine Zero-Trust Stability & Security Hardening**: Fixed background lifecycle races (`bgLifecycleEpoch` / `bgWatchUntilMs`), stale offline dialog dismissal, deferred `onRenderProcessGone` WebView destruction, pre-upload memory accounting & rollback cleanup, DNS-rebinding pre-validation with preserved TLS SNI + bounded connect/read deadlines + expanded RFC reserved IPv4/IPv6 blocks, non-HTTPS popup trust revocation, and off-UI-thread Settings preloading.

---

### 📥 安装与校验 · Install & Verify
- **老用户推荐**：直接在 App 内打开 **`Gemini 设置 → 检查更新`** 一键免代理升级（完整保留登录态、历史记录、代理订阅与节点偏好）。
- **手动下载**：下载下方 **`Gemini-v6.2.1.apk`** 直接覆盖安装。

| 文件名 | 大小 | SHA-256 |
| :--- | :---: | :--- |
| `Gemini-v6.2.1.apk` | `25.24 MB` | `5d6932d53f1253dabb0977b0f9ddb7457dce7b0b805fc361b5169346c96d8e1e` |
