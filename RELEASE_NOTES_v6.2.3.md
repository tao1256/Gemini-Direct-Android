## Gemini Direct v6.2.3 — 百兆课件深度压缩（含内嵌视频 H.264）· 大文件零内存离屏流式预上传 · 适配 Base UI 菜单与 Chromium 133 手势激活

`v6.2.3` 围绕百兆级教学课件（PPTX）与大文件场景进行了从底层压缩、单飞缓存、离屏预上传到前台原生手势触发的全链路升级。全套方案与代码历经 **双轮独立方案对抗审查 + 双轮独立零信任代码复审（0 Must-Fix / 0 Should-Fix Approve）+ 73 项 JVM 单元测试 + ARM64 真机（Android 13 / WebView 133）171 MB PPTX 端到端实测**；覆盖安装完整保留 Google 登录态、代理订阅与 `@MCP` 配置。

---

### ✨ 本次核心更新

#### 1. 📦 百兆课件深度压缩（含内嵌 MP4 强 H.264 转码，零破版）
- **PPTX 内嵌视频 + 大图双引擎瘦身**：`OfficeCompressor` 支持流式提取并压缩 `ppt/word/xl/media/*.mp4` 内嵌大视频（复用 `VideoCompressor(preferAvc = true)` **强制输出 H.264/AVC**，避免 Windows PowerPoint / 旧版 WPS 视频黑屏，以 `STORED` + 预计算 CRC32 原路径回写不改 XML 关系），同时优化大体积无损 PNG 截图（体积反涨自动回退原图）。真机实测 **`171.4 MB` 含 98 MB 视频的教学 PPTX 仅 15 秒压至 `86.8 MB`**，直接跨过 Google 100 MB 单文件上传红线。
- **稳健防护不误杀**：单图超 25 MB 原样透传不连坐整包；单视频独立预算止损（超时仅原样写回该条视频）；动态防 ZIP 炸弹上限（含 `ppt/media/` 非支持条目封堵）+ 磁盘可用空间前置守卫 + 脱敏结构化日志。

#### 2. 🚀 大文件零内存离屏流式预上传 & 零二次拷贝
- **单飞压缩与引用计数缓存 `StagedMediaCache`**：预上传源上限统一对齐 **250 MB**，彻底消除预热器与主界面对同一大文件的二次拷贝和二次压缩；纯 API 21 原子锁租约管理（12 分钟空闲 TTL + 唯一删盘权），绝不提前误删活跃上传文件。
- **离屏轨道 A 流式预上传 + 轨道 B 无缝领养**：压缩后 `16–100 MB` 的大文件不再放弃预上传——离屏预热 `WebView` 通过专用 `PrewarmChromeClient` 与原生合成 `MotionEvent`，在你打字期间直接零内存占用地将压缩后大文件开始流式传给 Gemini；点击发送后主界面零白屏直接领养正在进行的上传进度条；若遇机型限制则自动无感降级至前台原生手势直传，零二次压缩。
- **压缩中切模式不白等**：附件尚在 `STAGING` 压缩阶段（未触碰网页 DOM）时切换「对话 / 任务」模式不再误取消任务，自动原地切换目标模式继续预上传。

#### 3. 🛡️ 适配 Gemini 新版 Base UI 菜单、Chromium 133 手势激活与全入口 100 MB 守卫
- **根治大文件 `+ → 文件` 菜单上传失效**：剥离 `<mat-icon>` 图标连字、修正中文正则 `\b` 失效与 `aria-label` 含 `"code"` 误杀、兼容非 `.cdk-overlay-pane` 的新版 Base UI 弹出菜单；前台兜底路径升级为受同源及待传附件门禁保护的原生 `MotionEvent` 点击（含菜单动画稳定等待、异步 `ACTION_UP` 与自动补点重试），彻底绕过 Chromium 133 对无手势 JS `.click()` 的静默拦截。
- **混合多附件与草稿保护加固**：修复已预上传小图 + 新增未上传大文件混合队列提前点发送丢附件问题；修复 `FileChooser` 消费领养 URI 后同步清理 `ShareHandler` 残留队列；`mountMcpConnector` 回调串行化，失败时仅定向剥离尾部 `@名称` 保全原有草稿。
- **三端统一 100 MB 守卫**：小组件（L1 瞬时预检 / L2 压后红标 / L3a 压缩中点发送原地等待 / L3b 超限弹窗不锁发送按钮）、主界面 `+` 直选与外部系统分享全面接入 100 MB 上限闭环；安全模式严格零后台压缩与零自动点击；自动化单测扩充至 **8 套 73 项全部通过**。

---

### 🌍 What's New in v6.2.3 (English Summary)
- **Deep Office Compression (Embedded H.264 MP4 + Large PNGs)**: `OfficeCompressor` now streams and re-encodes embedded `.mp4` videos inside `.pptx`/`.docx`/`.xlsx` using `VideoCompressor(preferAvc = true)` (forcing H.264/AVC for Windows PowerPoint/WPS compatibility, written back as `STORED` with precomputed CRC32 without touching XML relationships), optimizes oversized PNGs with anti-growth fallback, and adds per-video budget isolation, >25 MB single-image passthrough, dynamic ZIP-bomb limits, free-disk guards, and redacted logs. Verified on real hardware shrinking a **171.4 MB** lecture `.pptx` down to **86.8 MB** in ~15 s.
- **Zero-RAM Offscreen Streaming Pre-Upload & Deduplicated Cache (`StagedMediaCache`)**: Raised compressible pre-upload source cap to **250 MB** with API 21–safe single-flight caching and reference-counted leases (12 min idle TTL), eliminating duplicate copies/re-compression across prewarmer and `MainActivity`. Files sized `16–100 MB` stream-preupload offscreen via `PrewarmChromeClient` + synthetic `MotionEvent` (Track A) with seamless adoption on Send and deterministic Track B fallback; switching Chat/Task during `STAGING` preserves in-flight compression seamlessly.
- **Base UI Menu + Chromium 133 User Activation Fix & Unified 100 MB Guard**: Fixed `+ → Files` fallback matching for Gemini's Base UI popovers (stripping `<mat-icon>` ligatures, removing broken CJK `\b`, fixing `"code"` false-exclusion) and upgraded foreground fallback to guarded native `MotionEvent` taps so Chromium 133's `TransientUserActivation` check always opens `FileChooser`. Hardened mixed-queue auto-send gating, MCP mount serialization, and unified 100 MB limits across Quick-Ask, FileChooser, and external shares; expanded JVM unit tests to **73 passing tests**.

---

### 📥 安装与校验 · Install & Verify
- **老用户推荐**：直接在 App 内打开 **`Gemini 设置 → 检查更新`** 一键免代理升级（完整保留登录态、历史记录、代理订阅与节点偏好）。
- **手动下载**：下载下方 **`Gemini-v6.2.3.apk`** 直接覆盖安装。
- **第三方 GPL-3.0 对应源码**：本发行包内含未修改官方 `MetaCubeX/mihomo v1.19.35`（`arm64-v8a`），完整许可证见 APK 内 `assets/licenses/GPL-3.0.txt`，精确对应源码归档见 [MetaCubeX/mihomo v1.19.35](https://github.com/MetaCubeX/mihomo/tree/v1.19.35)（`.tar.gz`：[v1.19.35.tar.gz](https://github.com/MetaCubeX/mihomo/archive/refs/tags/v1.19.35.tar.gz)）。

| 文件名 | 大小 | SHA-256 |
| :--- | :---: | :--- |
| `Gemini-v6.2.3.apk` | `25.31 MB` | `85b71fb30996b1b809f8936d51d009fa1fa67d223cf4e8fa2232ebf2486148d4` |
