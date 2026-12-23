<div align="center">

# Gemini v5.4 — 免 Clash · 55 ms 秒启 · 零系统 VPN

**English below ↓**

</div>

---

## 中文发布说明

### ✨ 本次版本亮点

- **无需谷歌框架（GMS）· 官方原版无魔改、不封号**
  不依赖 Google Play 服务（华为 / 鸿蒙及各类国产安卓机直接安装即用）；直接加载 `gemini.google.com` 官方原版网页，不经过任何第三方中转接口或魔改协议，安全稳定不封号。
- **无需手动开启代理，配置好后可直接点击使用（55 ms 秒启 · 零系统 VPN）**
  首次导入自己的 Clash YAML 后永久免操心，以后直接点桌面图标或小组件即可一键直达！内置官方 **MetaCubeX/mihomo v1.19.35** ARM64 核心 + WebView `ProxyController`，**不占 Android 唯一 VPN 槽位、状态栏无 VPN 图标、不影响手机其他 App**。
  实测：**内核冷启动 55–58 ms**，**原生冷启动 340–392 ms**。
- **三层智能防风控路由**
  导入你自己的 Clash YAML 即可自动屏蔽香港 / 澳门 / 中国大陆 / 俄罗斯等 Gemini 不支持地区；自动将「家宽」住宅节点置为 **1 顺位主力**，其余主力节点设为 `lazy` 热备，按量备用节点设为 **0 流量兜底**。
- **桌面极速提问小组件**
  主屏一键弹出极光输入框，支持**连拍 / 多选附件（最多 10 个）**、缩略图放大与**涂鸦裁剪编辑**、**语音输入**与**一键直发**；唤起浮窗的同时在后台**静默预热内核**。
- **高清防糊大图秒传（默认开启，可关）**
  自动压缩 `> 450 KB` 的大照片 / 长截图：普通照片长边 `2560 px`、长截图短边 `1440 px`（防文字压扁）、全程 32-bit `ARGB_8888` 零色带、EXIF 自动纠偏、`JPEG 88`；**6–10 MB 照片直降至 300–600 KB，提速约 10 倍**；PDF / Office / 视频 / GIF / 动态 WebP 原样不动。
- **OLED 真黑极光体验 & 零后台耗电**
  真黑主题防闪白、页面缩放、后台 2 秒冻结 JS 定时器 + 90 秒自动停核；最近任务划掉进程即内核随 cgroup 零残留销毁、无守护服务残留。
- **严格安全红线与零隐私内置**
  APK **零硬编码代理节点 / 密码**；导入配置私有保存在 `noBackupFilesDir`（`0600` 权限、`allowBackup="false"`）；内置核心仅绑定 `127.0.0.1` 随机端口，启用 Google / Gemini 域名白名单 + `MATCH,REJECT`，杜绝本地其他 App 滥用。

### 📦 安装步骤

1. 下载本 Release 附件中的 `Gemini-v5.4.apk`（或 `app-debug.apk`）并安装到 Android 5.0+ 设备；
2. 首次启动允许相机 / 麦克风权限（仅在 `gemini.google.com` 请求时才会弹出）；
3. 如遇国内网络受限，继续下面「导入 YAML」步骤即可。

### 🔐 导入 YAML 说明

1. 打开设置页：**长按桌面图标 → 「Gemini 设置」**，或 **系统设置 → 应用 → Gemini → 齿轮图标**；
2. 找到 **「内置专属代理核心（免 Clash）」** → 打开开关 → 点 **「导入 Clash 配置（YAML）」**；
3. 选中你自己的 Clash / Mihomo 配置（≤ 2 MB）。导入后自动完成：**剔除 HK/MO/CN/RU 节点 → 家宽节点置顶 → 其余主力 `lazy` 热备 → 按量节点 0 流量兜底**；
4. 配置仅保存在 App 私有 `noBackupFilesDir/embedded_proxy/`（`0600`），不进备份、不进 FileProvider、**不会上传到任何服务器**。

> 请仅使用你合法拥有的订阅凭据；本项目**不提供、不捆绑、不内置任何代理节点**。

### ✅ 文件校验

| 文件 | SHA-256 |
| --- | --- |
| `mihomo-android-arm64-v8-v1.19.35.gz`（解压后 `libmihomo.so`，构建时由 `scripts/fetch-mihomo.sh` / `.ps1` 强制校验） | `e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79` |
| `Gemini-v5.4.apk`（正式签名安装包） | `0cc9e4377e391a0cb3255ccc11565c38124fcc1b6f6c2f82e3aa9af5117484e1` |

> 校验方式：Linux / macOS `sha256sum <file>`，Windows PowerShell `Get-FileHash <file> -Algorithm SHA256`。
> 仓库内**没有**提交任何二进制核心或 APK；核心由构建脚本下载并强制校验 SHA-256。

### ⚠️ 免责声明

本项目是**独立、非官方的第三方客户端**，与 Google 无任何关联、未获 Google 背书或赞助。App 以 WebView 加载公开网站 `gemini.google.com`，"Gemini" 是 Google LLC 的商标。
本项目不提供、不内置任何代理服务；请遵守你所在地区的法律法规及网络服务条款，自行承担使用风险。作者不对因使用本软件造成的任何封号、数据损失或法律纠纷负责。
内置 `MetaCubeX/mihomo` 核心遵循 **GPL-3.0** 许可；WebView 壳来源于 **Webmini (MIT)**。

---

## English Release Notes

### ✨ What's new in v5.4

- **No GMS required · Official unmodified Gemini (ban-safe)**
  Works on Huawei / HarmonyOS and GMS-free Android devices out of the box; connects directly to official `gemini.google.com` with zero third-party API relay or client tampering, keeping your account safe.
- **No manual proxy toggling — configure once, tap and go (55 ms start · zero VPN)**
  Import your Clash YAML once and forget about turning proxy apps on/off forever. The official **MetaCubeX/mihomo v1.19.35** ARM64 core is embedded in-process and routed through WebView `ProxyController`: it does **not** occupy Android's single VPN slot, shows **no status-bar VPN icon**, and has **zero impact on other apps**. Measured: **core cold start 55–58 ms**, **native cold start 340–392 ms**.
- **Three-tier anti-risk-control router**
  Import your own Clash YAML and the app auto-removes Gemini-unsupported regions (HK / MO / CN / RU), pins "家宽" residential nodes as **tier-1 primary**, keeps other primaries as `lazy` warm standbys and parks metered backup nodes at **zero-traffic fallback**.
- **Quick-ask home-screen widget**
  One tap pops the aurora quick-ask overlay with **up to 10 attachments** (camera / multi-select), tap-to-zoom thumbnails with **doodle & crop editor**, **voice input** and **one-tap send** — while silently pre-warming the embedded core.
- **High-clarity smart image upload (on by default, toggleable)**
  Photos and long screenshots above `450 KB` are auto-compressed: standard photos `2560 px` long edge, long screenshots `1440 px` short edge, full 32-bit `ARGB_8888` (no banding), EXIF-aware, `JPEG 88` — **6–10 MB photos shrink to 300–600 KB, ~10× faster upload**. PDFs, Office files, videos, GIFs and animated WebP are untouched.
- **True-black OLED & zero background drain**
  True-black theme, page zoom, JS timers frozen 2 s after backgrounding, core auto-stop after 90 s; swiping the task away destroys the core with the process cgroup — zero leftovers.
- **Hard security red lines**
  **Zero hardcoded proxy nodes or passwords** in the APK; imported config lives in `noBackupFilesDir` (`0600`, `allowBackup="false"`); the embedded core binds `127.0.0.1` on a random port with a Google/Gemini-only allowlist and `MATCH,REJECT`, so no other local app can abuse it.

### 📦 Install

1. Download `Gemini-v5.4.apk` (or `app-debug.apk`) from this release and install on Android 5.0+.
2. Allow camera / microphone only when `gemini.google.com` asks for them.
3. If your network is restricted, follow the YAML import step below.

### 🔐 Import YAML

1. Open Settings (long-press the launcher icon → "Gemini 设置", or system Settings → Apps → Gemini → gear icon).
2. Open **"内置专属代理核心（免 Clash）"** → toggle on → tap **"导入 Clash 配置（YAML）"**.
3. Pick your own Clash / Mihomo profile (≤ 2 MB). It is auto-compiled: HK/MO/CN/RU nodes removed, residential nodes pinned first, remaining primaries lazy warm standbys, metered nodes zero-traffic fallback.
4. The profile is stored only in app-private `noBackupFilesDir/embedded_proxy/` (`0600`) and is never uploaded.

> Use only proxy credentials you legally own. This project provides and bundles no proxy nodes.

### ✅ Checksums

| File | SHA-256 |
| --- | --- |
| `mihomo-android-arm64-v8-v1.19.35.gz` (decompressed `libmihomo.so`, verified by `scripts/fetch-mihomo.sh` / `.ps1`) | `e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79` |
| `Gemini-v5.4.apk` (signed release APK) | `0cc9e4377e391a0cb3255ccc11565c38124fcc1b6f6c2f82e3aa9af5117484e1` |

> Verify with `sha256sum <file>` (Linux/macOS) or `Get-FileHash <file> -Algorithm SHA256` (Windows). No binaries or APKs are committed to the repository; the core is fetched and SHA-256 verified by the build script.

### ⚠️ Disclaimer

This is an independent, unofficial third-party client — not affiliated with, endorsed by, or sponsored by Google. It loads the public website `gemini.google.com` inside a WebView; "Gemini" is a trademark of Google LLC. This project provides no proxy service; you are responsible for complying with the laws and terms applicable in your region. The embedded MetaCubeX/mihomo core is licensed under GPL-3.0; the WebView shell derives from Webmini (MIT).
