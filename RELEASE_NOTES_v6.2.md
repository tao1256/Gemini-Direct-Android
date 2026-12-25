## Gemini Direct v6.2 — 桌面小组件双模式与模型/思考强度无感切换 · 视频直拍与全屏预览 · 720p 后台秒传

`v6.2` 是一次围绕 **桌面小组件全能多模态闭环** 打造的里程碑版本：从切换「对话 / 任务」、挑模型与思考强度、随手拍视频全屏预览，到后台 720p 极速压缩与预上传，全部在桌面悬浮输入栏里一气呵成。

---

### ✨ 本次核心更新

#### 1. 🎛️ 桌面小组件支持「对话 / 任务」双模式 + 动态模型与思考强度无感切换
- **100% 账号实时同步（零硬编码）**：自动读取并同步你当前 Google 账号的真实模型与思考强度目录，完美适配 Free / Pro / Ultra 不同会员等级；支持「对话」与「任务」各自独立的模型清单（无任务模式权限的账号自动隐藏切换栏）。
- **未解锁模型自动加锁防误触**：账号未解锁的档位（如 `Carbon`）自动灰显并标注 `🔒`，点击提示而非误触发官方升级弹窗。
- **离屏无感预切换（~100–200 ms）**：在小组件里切换模式、模型或思考强度时，后台已在预热 WebView 中完成静默无动画切换（完全不闪菜单、不影响前台手动操作）；点发送即以目标配置 **0 延迟直达**，中途取消小组件也不会污染下次打开的默认模式。

#### 2. 🎬 视频直拍 + 全屏预览播放器 + 720p 后台双线程秒传
- **4 胶囊多模态附件栏**：点开小组件 `+` 升级为 **`相机 | 视频 | 相册 | 文件`**（小屏/大字体自动支持流畅横滑不截断），同时支持 **长按「相机」或「再拍」震动直达拍视频**，双路兼容各厂商系统相机回传。
- **内置沉浸式全屏视频预览播放器**：拍摄或相册选入的视频自动抽取首帧圆角封面与 `▶` 徽章，点击缩略图即可在小组件内直接**全屏播放、轻点暂停/重播、拖拽进度条或一键删除**；自动适配切后台暂停恢复与瞬时音频焦点（关闭预览后自动恢复后台音乐）。
- **720p 硬件极速压缩 + 视频首次接入后台预上传**：针对 Gemini 视频理解抽帧特性，硬件转码升级为 **`>4 MB` 触发 → 720p @ 15fps @ 1.2 Mbps HEVC / 1.8 Mbps H.264**（实测 11–13 MB 短视频压缩至 ~400–500 KB，瘦身 95%+ 且画面文字清晰）；预上传升级为双线程（照片与视频互不阻塞），拍完视频还在打字时后台就已静默压缩并预传进输入框，点发送真正秒传！

#### 3. 🛠️ 体验细节打磨与老版本无痛升级
- **横竖屏拍照 / 录视频不再丢图**：补齐 `QuickAskOverlayActivity` 的 `configChanges` 配置与完整 `onSaveInstanceState` 状态持久化恢复，横屏「再拍」或后台回收重建后新旧附件 100% 完整保留。
- **修复侧边栏「删除对话？」弹窗闪烁与输入框穿模**：补全 Base UI 弹窗与抽屉遮罩识别，弹窗/侧边栏挂载当帧释放输入框层级与极光动画，关闭后自清复位（同步适配平板/折叠屏常驻侧栏）。
- **兼容 `v5.4–v5.8` 老版本无损迁移内置代理配置**：旧版覆盖升级至 `v6.2` 时自动校验并静默迁移旧目录配置至 `noBackupFilesDir`，直接恢复全部代理节点与「节点与测速」面板，无需重新导入 YAML。

#### 4. 🛡️ 多轮独立零信任代码审查与稳定性加固
- 历经两轮独立零信任交叉审计并全部收口：
  - **MCP 权限弹窗安全红线加固**：模型探测、切换与菜单关闭入口严格避让任何模态/MCP 授权对话框；
  - **消除预热与跨模式竞态**：修复跨模式切换或刚切完思考强度立刻发送时误触发整页重载的问题，互斥离屏双模式探测与附件预上传防止跨 Tab 误注入；
  - **内存与权限边界收口**：串行化 Base64 编码 + 24 MB 队列内存上限 + 编码后立即清理全部暂存副本；部分/全量预上传统一通过 `Intent.clipData` 保活回退 URI 读权限；`MainActivity` 全部 5 处域名校验升级为 `Uri.parse` 严格同源校验。

---

### 🌍 What's New in v6.2 (English Summary)
- **Widget Dual-Mode (`Chat / Task`) & Live Model / Thinking-Level Switcher**: Zero-hardcoding live DOM catalog sync across Free / Pro / Ultra accounts, greyed-out `🔒` lock badges for unavailable tiers, and ~100–200 ms invisible offscreen pre-switching without flashing menus or leaking persisted mode on cancel.
- **Direct Video Capture, Full-Screen Preview & 720p Background Pre-Upload**: New 4-pill attachment bar (`Camera | Video | Gallery | File`, plus long-press `Camera`/`Retake` shortcut), built-in full-screen dark video preview player (`VideoView` + seek bar + lifecycle pause/resume + transient audio focus + Delete), and upgraded **720p @ 15fps @ 1.2 Mbps HEVC/H.264** hardware compression (`>4 MB` threshold) wired into dual-thread background pre-upload.
- **Polish & Legacy Migration**: Preserves all photos/videos across landscape camera rotation and process recreation (`configChanges` + `onSaveInstanceState`); fixes delete-dialog flicker & composer overlap in sidenav; silently migrates `v5.4–v5.8` embedded proxy configs into `noBackupFilesDir`.
- **Two-Round Zero-Trust Hardening**: Hardened MCP dialog isolation, eliminated prewarm/probe/cross-mode race conditions and false full-page reloads, bounded pre-upload memory with instant temp-file cleanup, and upgraded all origin checks to strict `Uri.parse`.

---

### 📥 安装与校验 · Install & Verify
- **老用户推荐**：直接在 App 内打开 **`Gemini 设置 → 检查更新`** 一键免代理升级（完整保留登录态、历史记录、代理订阅与节点偏好；`v5.4–v5.8` 老版覆盖升级也会自动迁回原有代理配置）。
- **手动下载**：下载下方 **`Gemini-v6.2.apk`** 直接覆盖安装。

| 文件名 | 大小 | SHA-256 |
| :--- | :---: | :--- |
| `Gemini-v6.2.apk` | `25.22 MB` | `1e6cb241bca82c1b2aea0f82b266854b04bf52924ebf0f848caced9404d36e4e` |
