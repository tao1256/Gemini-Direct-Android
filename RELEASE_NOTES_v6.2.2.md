## Gemini Direct v6.2.2 — 新增应急「安全模式」· 动态本机 UA · Android 16 兼容加固 · 工程模块化与 GPL-3.0 完整合规

`v6.2.2` 是面向长期可持续维护与高稳定性的架构加固版本。**原有全部功能零删减、日常体验保持一致**；覆盖安装完整保留 Google 登录态、代理订阅与 `@MCP` 配置，已在 **Android 16（API 36）模拟器 + ARM64 真机** 双环境完成端到端实测。

---

### ✨ 本次核心更新

#### 1. 🛡️ 新增「安全模式」应急开关（默认关闭，不杀进程热生效）
- **抗上游改版一键自救**：在 **`Gemini 设置 → 内核与系统`** 新增 **「安全模式（停用页面增强脚本）」**。若未来 Google 网页突然改版导致页面增强异常，无需等待发版，打开开关返回主界面即可**不杀进程热刷新**，立即退回纯净官方原版 Gemini 网页（完整保留内置代理与登录态）；关闭开关即刻热恢复全部增强功能。
- **全链路平滑降级**：安全模式下桌面小组件、后台预热、多图分享与省电冻结均自动切换为无阻塞原版直通路径，不卡加载、不丢附件。

#### 2. ⚡ 动态本机 UA · Android 15/16+ 兼容与并发稳定性加固
- **运行时动态清洗 UA**：不再硬编码固定 `Chrome/135`，改为自动读取设备当前系统 WebView 真实版本并精准剥离 `; wv` / `Version/x.y` 标记，降低版本滞后带来的兼容与风控隐患。
- **WebView 切换器防崩溃降级**：在 Android 15/16+ 等新系统上若隐藏 API 反射切核不受支持，不再抛出异常，自动无感回退至系统默认 WebView 并在管理器内显示一次性清晰提示。
- **分享状态机原子化重构**：将系统单图/多图分享与悬浮窗暂存状态收敛为不可变原子快照（兼容 Android 5.0+），彻底消除快速连续分享、过期重触发与切后台时的旧文件串台及临时缓存残留。

#### 3. 🔒 更新校验收紧 · GPL-3.0 完整合规与长期工程基建
- **应用内自更新强制双校验**：强制校验 GitHub Release `SHA-256` 摘要（缺失或格式非法立即中止自动安装，不再静默跳过），并与包名及同源签名证书校验共同构成双保险；请求头动态上报当前真实版本号。
- **GPL-3.0 完整分发合规**：仓库新增 `THIRD_PARTY_LICENSES/GPL-3.0.txt`，并在每个发行 APK 内置 `assets/licenses/GPL-3.0.txt`；更新 `NOTICE.md` 明确标注内置未修改 `MetaCubeX/mihomo v1.19.35` 的精确源码归档、索取方式与独立子进程回环通信的 Aggregate 聚合边界。
- **脚本模块化、自愈熔断与 57 项自动化质量门禁**：将 5,000+ 行注入脚本无损拆分为 6 个纯 ES5 源码模块，集中管理 DOM 选择器与多语言文案注册表（严格保留弹窗保护与 MCP 6 重隔离），新增单模块连续异常冷却自愈熔断器；补齐 **5 套 57 项 JVM 单元测试**、零依赖构建/ES5 校验门禁（Gradle + GitHub Actions）、Dependabot 及每周 `mihomo` 上游新版只读巡检。
- **订阅维护边界说明**：现有 5 类分享链接（`vmess`/`vless`/`trojan`/`ss`/`hy2`）解析功能完整保留、老订阅照常使用；后续不再扩展非标协议私有参数，推荐优先使用标准 Clash/Mihomo YAML。

---

### 🌍 What's New in v6.2.2 (English Summary)
- **Emergency "Safe Mode" Toggle (Off by Default, Hot-Swappable)**: Added a toggle under *Settings → Core & System* that unloads page enhancement scripts without restarting the process, falling back cleanly to the unmodified official Gemini web page (while keeping the embedded proxy and login session intact) whenever upstream web UI changes occur.
- **Dynamic Runtime User-Agent & Android 15/16+ Hardening**: Replaced the hardcoded `Chrome/135` UA with runtime sanitization of the device's actual WebView UA; converted `Hooker` reflection failures to graceful boolean fallbacks to the system default WebView with a one-time notice; refactored `ShareHandler` into an immutable atomic state store (API 21+ safe CAS) to eliminate concurrent share races and cache leaks.
- **Stricter Update Verification, GPL-3.0 Compliance & Automated Quality Gates**: Made GitHub Release SHA-256 verification mandatory alongside package/signature checks; bundled the verbatim GNU GPL-3.0 license text inside the repository and APK (`assets/licenses/GPL-3.0.txt`) with clear Aggregate notice and corresponding source links for unmodified `MetaCubeX/mihomo v1.19.35`; split the 5,000+ line page script into 6 ES5 modules with centralized DOM selectors, self-healing circuit breakers, 57 JVM unit tests, CI build/ES5 verification gates, and Dependabot/upstream core checks. Existing 5-protocol URI parsers remain intact while future feature scope is frozen in favor of standard Clash/Mihomo YAML.

---

### 📥 安装与校验 · Install & Verify
- **老用户推荐**：直接在 App 内打开 **`Gemini 设置 → 检查更新`** 一键免代理升级（完整保留登录态、历史记录、代理订阅与节点偏好）。
- **手动下载**：下载下方 **`Gemini-v6.2.2.apk`** 直接覆盖安装。
- **第三方 GPL-3.0 对应源码**：本发行包内含未修改官方 `MetaCubeX/mihomo v1.19.35`（`arm64-v8a`），完整许可证见 APK 内 `assets/licenses/GPL-3.0.txt`，精确对应源码归档见 [MetaCubeX/mihomo v1.19.35](https://github.com/MetaCubeX/mihomo/tree/v1.19.35)（`.tar.gz`：[v1.19.35.tar.gz](https://github.com/MetaCubeX/mihomo/archive/refs/tags/v1.19.35.tar.gz)）。

| 文件名 | 大小 | SHA-256 |
| :--- | :---: | :--- |
| `Gemini-v6.2.2.apk` | `25.28 MB` | `00773bc3a9119b28a6ae79fbe11c9e3632a9ef63bc52a3188a8549e0ab58caa0` |
