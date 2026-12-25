# Changelog

All notable changes to **Gemini Direct for Android** are documented in this file.

## [v6.2] - 2026-12-25
### Added
- **桌面小组件「对话 / 任务」双模式 + 动态模型与思考强度无感切换**：零硬编码实时同步当前账号（Free / Pro / Ultra）在对话与任务模式下的独立模型目录与思考强度菜单，未解锁档位（如 `Carbon`）自动灰显加锁 `🔒` 防误触；支持 ~100–200 ms 离屏无动画静默预切换，点发送直接以目标配置 0 延迟直达，取消小组件不污染持久化模式。
- **小组件视频直拍 + 全屏预览播放器 + 720p 后台秒传**：附件栏升级为 4 胶囊（`相机 | 视频 | 相册 | 文件`，支持小屏横滑与长按「相机」/「再拍」震动直达拍视频）；新增沉浸式全屏视频预览播放器 `QuickVideoPreviewDialog`（带播放/暂停、进度条拖拽、切后台自动暂停恢复、`AUDIOFOCUS_GAIN_TRANSIENT` 音频焦点与一键删除）；硬件视频压缩升级为 `>4 MB` 触发 → **720p @ 15fps @ 1.2 Mbps HEVC / 1.8 Mbps H.264**，并接入双线程后台边打字边预上传。
- **老版本内置代理配置静默迁移**：从 `v5.4–v5.8` 覆盖升级时自动校验并无损迁移旧目录代理配置至 `noBackupFilesDir`，直接恢复全部节点与「节点与测速」面板。
### Fixed & Hardened
- 补齐 `QuickAskOverlayActivity` 的 `configChanges` 与完整 `onSaveInstanceState` 恢复，彻底修复横竖屏拍照/录视频或系统回收重建后所有图片消失的问题。
- 修复侧边栏「删除对话？」弹窗闪烁与右下角输入框穿模；补全 Base UI 弹窗与抽屉识别及关闭自清复位，适配平板/折叠屏常驻侧栏。
- 完成两轮独立零信任代码审查与全量收口：封死 MCP 权限弹窗隔离防线，消除离屏探测/预切换/跨模式预上传竞态与误重载，增加 24 MB 预上传内存上限与临时副本即时清理，补齐部分/全量预上传回退 URI 读权限保活，升级 `MainActivity` 5 处域名校验为 `Uri.parse` 严格同源校验。

## [v6.1.4] - 2026-12-25
### Fixed & Hardened
- 设置页内置代理浏览器加固：`SettingsActivity.onDestroy()` 主动释放内置浏览器与节点测速弹窗杜绝 `WindowLeaked`；补齐 API 21–23 域名白名单重载与初始 `url` / `html_url` 白名单及 `null` 校验；拦截非主帧 `iframe` 静默外跳；覆写 `onRenderProcessGone()` 防止渲染崩溃拖垮宿主 App；消除闭包强引用 `dialog`。
- 修复后台下载更新包期间从主页双击退出、销毁 `MainActivity` 或离线弹窗退应用时提前杀掉内置 `mihomo` 导致下载断流的问题。
- 收口底层边界：`EmbeddedProxyManager` 启动失败同代际安全清理 `active.yaml`；`WebViewPrewarmer` 预上传流式拷贝加取消检查与分类型上限并清理脏条目；`ShareHandler` 多文件分享反向清旧单文件状态与守护线程化。

## [v6.1.3] - 2026-12-24
### Fixed
- 修复未开外部 VPN 时点设置页「打开 GitHub 仓库」与「MCP 连接教程」打不开的问题：启用内置代理时自动在应用内隔离浏览器弹窗中走内置代理秒开。

## [v6.1.2] - 2026-12-24
### Fixed
- 根治偶发同一条提问被重复发送两次（生成两条相似新对话）的三重根因：小组件 `submitToGemini()` 增加防重入硬锁、拦截 Android 多任务 `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` 历史重放并持久化 `EXTRA_SUBMIT_ID` 跨进程去重、补齐 3 秒同内容防抖与 JS `sendClicked` 单次点击锁。

## [v6.1.1] - 2026-12-24
### Changed & Security
- 移除旧版「自动联动 Clash Meta」设置开关、`ClashTaskGuardService` 与高敏感 **`SYSTEM_ALERT_WINDOW`（悬浮窗）权限**，权限清单更极简安全；保留底层轻量 `isVpnActive()` 系统 VPN 检测，手动开启外部 VPN 时内置核心自动礼让不冲突。
- 补齐 GitHub 开源社区标准文件（`CODE_OF_CONDUCT.md`、`CONTRIBUTING.md`、`SECURITY.md`、PR 模板、规范化 `MIT LICENSE` + `NOTICE.md`）并升级高星主页文档。

## [v6.1] - 2026-12-23
### Added
- **代理节点切换与实时延迟测速弹窗**：设置页内置代理卡片新增 **「节点与测速」** 入口，支持并发延迟探测、一键在「⚡ 自动优选（默认）」与任意单节点「手动锁定」间切换，并自动记忆选择；仅在 `127.0.0.1` 随机控制端口通信，且每次启动生成随机 64 位 Bearer secret 鉴权。
- **存量代理配置无感兼容**：已导入的 v6.0.x 模板在启动内核时自动于内存中升级注入 `external-controller` 与 `GEMINI-SELECT` 分组，无需重新导入订阅即可使用节点切换与测速。
- **每 7 天自动静默更新订阅开关**：支持对已保存的 `https://` 订阅链接按 7 天周期在低优先级后台静默拉取最新节点（含 6 小时失败退避防刷屏，失败时完全保留旧配置）。
- **更新包下载通知栏实时进度条与取消操作**：在系统通知栏实时展示下载百分比进度条，支持下拉通知栏直接点击 **「取消下载」**，退到后台下载完成后点击通知即可直达设置页自动安装。
- **系统多图 / 多文件分享（`ACTION_SEND_MULTIPLE`）**：支持在系统相册或文件管理器中一次多选最多 10 个图片/视频/文档分享至 **「发给 Gemini」**，自动走高清智能压缩并批量注入输入框，完整保留外部 URI 安全白名单校验。
- **英文主页与 GitHub 协作规范**：新增 `README_EN.md` 中英双语切换、`.github/ISSUE_TEMPLATE/` 问题/功能反馈模板与本 `CHANGELOG.md`。

## [v6.0.1] - 2026-12-23
### Fixed & Improved
- 修复下载更新包中途退出设置页被 15 秒空闲定时器停核导致断流的问题；新增设置页「取消下载」按钮与重进进度恢复。
- 香港 / 澳门节点不再强制剔除，改为 `HKMO-AI` 次级热备分档（优先级位于非港澳主力之后、按量备用之前），兼容解锁港澳专线与纯港澳订阅。

## [v6.0] - 2026-12-23
### Added & Hardened
- 小组件图片后台预上传 + 点击缩略图/删除即时中止并自动撤回旧图。
- 全 1080p 硬件视频智能压缩（Jetpack Media3 Transformer，支持 HEVC/H.264 与 HDR 转 SDR）。
- Office 大文档（`.pptx`/`.docx`/`.xlsx`）内嵌大图智能压缩，100% 保留排版与公式。
- 根治长按「发起新对话」偶发代理启动竞态；全量源码深度安全审计与加固（APK 签名证书强校验、外部共享 URI 白名单、防 DNS 重绑定 SSRF、Mihomo 配置防注入清洗）。

## [v5.8] - 2026-12-23
### Added
- 内置代理新增 **HTTPS 订阅链接一键导入**（支持 Clash YAML 与通用 Base64 / `vmess`/`vless`/`trojan`/`ss`/`hy2`）。
- 首页长按菜单精简为「发起新对话」与「Gemini 设置」两项。

## [v5.7] - 2026-12-23
### Added
- 新增 **应用内免代理一键更新**（自动走内置代理连接 GitHub API 并校验 SHA-256 后调起系统安装器）。
- 新增 **自定义 MCP 连接器名称** 与手机远程操控电脑保姆级教程（`docs/MCP_GUIDE.md`）。

## [v5.5] - 2026-12-23
### Added
- 小组件多模态体验升级：支持相册多选、相机拍照、快捷裁剪涂鸦与图片智能高清压缩（2560px / 长截图短边保护）。

## [v5.4] - 2026-12-23
### Added
- 首个内置 `mihomo` 核心（零 VPN 槽位、`ProxyController` 进程级代理、55ms 秒启）与桌面小组件 0 延迟静默预热公开版本。
