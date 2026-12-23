<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="132" alt="Gemini logo">

# Gemini · 免 Clash 极速安卓客户端

**无需谷歌框架（GMS）· 官方 Gemini 原版无魔改不封号 · 无需手动开代理，一次配置好后直接点击秒用！**

内置官方 Mihomo 核心，55 ms 秒启——不占系统 VPN 槽位、状态栏无 VPN 图标、零后台耗电的 Gemini 安卓桌面客户端。

**English:** *No GMS / Google Play Services required · Official unmodified Gemini web client (zero third-party relay, ban-safe) · No need to toggle proxy apps manually — import your Clash YAML once, then tap and go (~55 ms cold core start, zero system VPN slot, zero background drain).*

[![License: MIT](https://img.shields.io/badge/License-MIT-3DA639?logo=opensourceinitiative&logoColor=white)](LICENSE)
[![No GMS Required](https://img.shields.io/badge/GMS-Not%20Required-10B981?logo=android&logoColor=white)](#为什么选它--why-this-one)
[![Latest release](https://img.shields.io/github/v/release/tao1256/Gemini-Direct-Android?logo=github&label=release)](https://github.com/tao1256/Gemini-Direct-Android/releases/latest)
[![Android](https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white)](#从源码构建--build-from-source)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Material Design 3](https://img.shields.io/badge/Material%20Design-3-6750A4?logo=materialdesign&logoColor=white)](https://m3.material.io/)
[![Mihomo](https://img.shields.io/badge/MetaCubeX-mihomo%20v1.19.35-0F172A?logo=github&logoColor=white)](https://github.com/MetaCubeX/mihomo)
[![Build APK](https://img.shields.io/github/actions/workflow/status/tao1256/Gemini-Direct-Android/build-apk.yml?label=build&logo=github)](https://github.com/tao1256/Gemini-Direct-Android/actions/workflows/build-apk.yml)

</div>

> **一句话卖点 / One-liner**
> - ✅ **无需谷歌框架（GMS）**：华为 / 鸿蒙及各类无 GMS 国产安卓手机直接安装即用；
> - ✅ **官方 Gemini 无魔改、不封号**：原汁原味直连 `gemini.google.com` 官方网页端，不经任何第三方中转/API，安全稳定防封号；
> - ✅ **无需手动开启代理，配置好后可直接点击使用**：首次导入自己的 Clash YAML 后永久免操心，把官方 `MetaCubeX/mihomo` 核心塞进 App 内部并用 WebView `ProxyController` 做进程级代理，**55 ms 冷启动、0 VPN 图标、0 系统影响、0 后台耗电**，以后直接点桌面图标或小组件秒开即问！
>
> *No GMS required (works on Huawei / HarmonyOS and GMS-free devices) · Official unmodified `gemini.google.com` with zero third-party relay (safe against account bans) · No manual proxy toggling — configure your Clash YAML once, then tap the app icon or home widget for instant 55 ms startup, zero VPN icon, and zero background drain.*

---

## 目录 · Table of Contents

- [为什么选它 · Why this one](#为什么选它--why-this-one)
- [核心亮点 · Highlights](#核心亮点--highlights)
  - [1. 免开 Clash · 零系统 VPN（55 ms 秒启）](#1-免开-clash--零系统-vpn55-ms-秒启)
  - [2. 三层智能防风控路由](#2-三层智能防风控路由)
  - [3. 桌面极速提问小组件](#3-桌面极速提问小组件)
  - [4. 高清防糊大图秒传](#4-高清防糊大图秒传默认开启可关)
  - [5. OLED 真黑极光体验 & 零后台耗电](#5-oled-真黑极光体验--零后台耗电)
  - [6. 严格安全红线与零隐私内置](#6-严格安全红线与零隐私内置)
- [3 步快速上手 · Quick Start](#3-步快速上手--quick-start)
- [安全与隐私设计 · Security & Privacy](#安全与隐私设计--security--privacy)
- [从源码构建 · Build from Source](#从源码构建--build-from-source)
- [上游致谢 · Credits](#上游致谢--credits)
- [Star 呼吁 · Star the Repo](#star-呼吁--star-the-repo)

---

## 为什么选它 · Why this one

| 能力 / Capability | **本项目 v5.4** | 普通 WebView 套壳 | 系统 VPN / 常驻 Clash |
| --- | --- | --- | --- |
| 代理方式 | 内置官方 `MetaCubeX/mihomo` 核心 + WebView `ProxyController` | 无代理，依赖系统网络 | 全局 `VpnService` |
| VPN 状态栏图标 | **无** | 无 | 有 |
| 占用 Android 唯一 VPN 槽位 | **不占用** | 不占用 | 占用 |
| 影响手机其他 App | **零影响**（仅本 App 的 WebView 走代理） | 无 | 全局流量与 DNS 受影响 |
| 内核冷启动 | **55–58 ms**（实测） | — | 需手动开启 Clash |
| 原生冷启动 | **340–392 ms**（实测） | 视实现而定 | — |
| 节点筛选 | 导入 YAML 自动屏蔽 HK / MO / CN / RU，家宽优先 | 手动 | 手动 |
| 桌面一键提问 | 主屏小组件 + 极光浮层 + 10 附件 + 涂鸦裁剪 + 语音 | — | — |
| 大图上传 | > 450 KB 自动高保真压缩，提速约 10× | 原图直传 | — |
| 后台耗电 | 2 秒冻结 JS 定时器 + 90 秒自动停核 | 常驻 | 常驻 |

---

## 核心亮点 · Highlights

### 1. 免开 Clash · 零系统 VPN（55 ms 秒启）

- 内置**官方** [`MetaCubeX/mihomo`](https://github.com/MetaCubeX/mihomo) `v1.19.35` 的 ARM64 核心，构建时下载并强制校验 SHA-256，**不在仓库里提交二进制**。
- 通过 AndroidX WebKit 的 `ProxyController` + `ProxyConfig` 只把**本 App 的 WebView** 指向 `127.0.0.1:<随机端口>`，**不创建 `VpnService`、不建 `tun0`**。
- 因此：**不占 Android 唯一的 VPN 槽位、状态栏没有 VPN 图标、不影响手机上任何其他 App**，你原来的 Clash 想怎么用就怎么用。
- 实测：**内核冷启动仅 55–58 ms**，**原生冷启动 340–392 ms**（进程与首帧冷启动计时）。

> English: the official MetaCubeX/mihomo core is embedded in-process and bound to a random loopback port; only this app's WebView is proxied through `ProxyController`. No `VpnService`, no VPN slot, no status-bar icon, no effect on other apps. Measured: core cold start 55–58 ms, native app cold start 340–392 ms.

### 2. 三层智能防风控路由

只要导入**你自己的 Clash YAML**，App 就会自动解析并生成一份最小化本地运行配置：

- **自动屏蔽 Gemini 不支持地区**：识别并剔除香港 / 澳门 / 中国大陆 / 俄罗斯节点（中英文名称与国旗 emoji 均覆盖），避免导入后直接撞地区封锁。
- **三层节点分档**：
  1. **第一顺位主力**：名称命中「家宽 / 住宅 / 原生家宽」的节点自动置顶，最低 Google 风控概率；
  2. **其余主力**：归入 `PRIMARY-AUTO`（`url-test`）并设为 `lazy: true`（**0 空闲探测**）热备；
  3. **按量备用**：命中「备用 / 按量 / Backup / Metered」的节点归入 `BACKUP-AI`，`lazy: true`，**0 流量兜底**，只有主力全挂才会启用。
- 只保留代理节点与域名规则，剥离 TUN、fake-ip、sniffer、Country.mmdb 与无关规则，解析快、内存小。

> English: import your own Clash YAML and the app auto-filters HK/MO/CN/RU nodes, pins residential ("家宽") nodes as tier-1 primary, keeps other primaries in a `lazy: true` url-test group, and parks metered backup nodes in a `lazy: true` fallback group that burns zero bytes unless all primaries fail.

### 3. 桌面极速提问小组件

- 主屏小组件一键唤出**极光输入框**，不用先开 App。
- 支持**连拍 / 多选附件（最多 10 个）**，带圆角缩略图条与文件卡片。
- 缩略图可**点开放大**，内置**涂鸦与裁剪编辑**。
- 支持**语音输入**（键盘 IME 语音键 / 系统语音）与**一键直发**。
- 浮窗唤起的同时会在后台**静默预热内核**，点发送时几乎无等待。

> English: home-screen widget pops a glowing quick-ask overlay, up to 10 attachments (camera / multi-select), tap-to-zoom thumbnails with doodle & crop editor, voice input and one-tap send — while silently pre-warming the embedded core in the background.

### 4. 高清防糊大图秒传（默认开启，可关）

- 自动压缩 **> 450 KB** 的大照片 / 长截图，**设置里可一键关闭**。
- 普通照片长边压到 **2560 px**；长截图按**短边 1440 px** 且总像素上限控幅，**避免文字被压扁**。
- 全程 **32-bit `ARGB_8888`** 处理，**零色带**；**EXIF 自动纠偏**（旋转 / 镜像一次矩阵合成）。
- 输出 **JPEG 88**；6–10 MB 的照片可直降至 **300–600 KB**，上传提速约 **10 倍**。
- **PDF / Office / 视频 / GIF / 动态 WebP 原样不动**，绝不误压。

> English: photos and long screenshots above 450 KB are auto-compressed (standard photos 2560 px long edge, long screenshots 1440 px short edge), full 32-bit ARGB_8888 (no banding), EXIF-aware and saved at JPEG 88 — 6–10 MB photos drop to 300–600 KB, ~10× faster upload. PDFs, Office docs, videos, GIFs and animated WebP are untouched. On by default, toggleable.

### 5. OLED 真黑极光体验 & 零后台耗电

- **真黑 OLED 主题**：`#000000` 深色 + 防闪白加载过渡，状态栏 / 导航栏随主题与横竖屏自适应；支持**页面缩放**。
- 切到后台 **2 秒冻结 WebView JS 定时器**（空闲后台路径），彻底消除后台唤醒；**90 秒自动停核**。
- 在最近任务里**划掉 App 进程，内核随进程 cgroup 立即销毁，零残留、零后台耗电**。
- 快速设置磁贴与通知栏快捷横幅（可选）均**锁屏隐藏、零后台常驻**。

> English: true-black OLED theme with no white flash, page zoom, JS timer freezing 2 s after backgrounding, core auto-stop after 90 s idle, and complete teardown when the task is swiped away (the core dies with the process cgroup). Quick-settings tile and optional quick-ask bar do zero background work.

### 6. 严格安全红线与零隐私内置

- **APK 零硬编码代理节点 / 密码**：仓库与安装包内**没有任何代理服务器、账号或密码**，代理信息只来自你自己导入的 YAML。
- 导入的配置私有保存在 `noBackupFilesDir`（**`0600` 权限**，`allowBackup="false"`，不进备份、不进 FileProvider）。
- 内置核心只绑定 **`127.0.0.1` 随机端口**（`allow-lan: false`），启用 **Google / Gemini 域名白名单 + `MATCH,REJECT`**：本地其他 App 即使扫到端口也无法滥用。
- 仓库不提交 `.apk` / `.keystore` / `.jks` / `local.properties` / 任何个人 YAML；`libmihomo.so` 由 CI 现场拉取并 SHA-256 校验。
- 摄像头 / 麦克风权限只在 `gemini.google.com` 真正请求时才申请；`allowBackup="false"`，仅 HTTPS。

> English: zero hardcoded proxy nodes or passwords in source or APK; imported YAML lives in `noBackupFilesDir` at mode 0600 with `allowBackup="false"`; the embedded core binds `127.0.0.1` on a random port with a Google/Gemini-only allowlist and `MATCH,REJECT` so no other local app can abuse it; no binaries or keystores are committed.

---

## 3 步快速上手 · Quick Start

### ① 安装 APK

前往 [Releases](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) 下载 `Gemini-v5.4.apk`（或 Actions 里构建的 `app-debug.apk`），安装到 Android 5.0+ 设备。

> Download the latest APK from Releases and install it on Android 5.0+.

### ② 导入你自己的 Clash YAML

1. 打开设置页（两种方式任选）：**长按桌面图标 → 快捷方式「Gemini 设置」**；或 **系统设置 → 应用 → Gemini → 点击旁边的齿轮**；
2. 在设置页找到 **「内置专属代理核心（免 Clash）」**，打开开关 → 点 **「导入 Clash 配置（YAML）」**；
3. 从文件选择器选中你的 Clash / Mihomo 订阅 YAML（≤ 2 MB）。

导入后状态栏会显示识别到的节点数量，节点自动完成「去风险地区 + 家宽优先 + 按量兜底」编排。

> Open Settings (long-press the launcher icon → "Gemini 设置", or system Settings → Apps → Gemini → gear icon) → embedded proxy core → toggle on → Import Clash config (YAML) → pick your own profile.

### ③ 把小组件放上桌面

长按主屏 → **小组件** → 找到 **「Gemini 快捷提问栏」** → 拖到桌面。点一下即可弹出极光输入框，打完字直接发送。

> Long-press home → Widgets → "Gemini Quick Ask" → tap to pop the quick-ask overlay.

---

## 安全与隐私设计 · Security & Privacy

| 设计点 / Design | 做法 / Implementation |
| --- | --- |
| 代理凭据零内置 | 源码与 APK 内无任何节点 / 服务器 / 密码；只解析用户导入的 YAML |
| 配置存储 | `noBackupFilesDir/embedded_proxy/`，`0600`，`allowBackup="false"`，不进系统备份、不进 FileProvider |
| 本地监听面 | `mixed-port` 绑定 `127.0.0.1`，`allow-lan: false`，**每次启动随机端口** |
| 路由白名单 | Google / Gemini / OAuth / reCAPTCHA / GitHub 域名走代理，其余一律 `MATCH,REJECT` |
| 系统 VPN | 完全不使用 `VpnService`，不抢 VPN 槽位、不显示 VPN 图标 |
| 权限最小化 | 相机 / 麦克风仅在 `gemini.google.com` 请求时授予；仅 HTTPS；`allowBackup="false"` |
| 仓库卫生 | `.gitignore` 排除 `*.apk` `*.aab` `*.keystore` `*.jks` `local.properties` `build/` `.gradle/` `.kotlin/` `*.yaml` `*.yml`（仅放行 `.github/workflows/*.yml`）与 `libmihomo.so` |
| 供应链校验 | 构建时由 `scripts/fetch-mihomo.sh` / `.ps1` 下载官方核心，**强制 SHA-256 校验**，不通过即删除并退出 |
| CI | Gradle wrapper 校验 + JDK 17 + Android SDK 34；签名 keystore 仅从 GitHub Secrets 解码，从不入库 |

**Mihomo 核心 SHA-256（解压后 / decompressed）：**

```text
e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79
```

---

## 从源码构建 · Build from Source

**环境要求：** JDK 17+、Android SDK platform 34 + build-tools 34.0.0、Gradle 8.5（wrapper 自带）、AGP 8.2.2、Kotlin 2.0.21。

```bash
git clone https://github.com/tao1256/Gemini-Direct-Android.git
cd Gemini-Direct-Android

# 1) 拉取并校验官方 mihomo ARM64 核心（Linux / macOS / CI）
bash scripts/fetch-mihomo.sh

# 2) 构建 Debug APK
chmod +x ./gradlew
./gradlew assembleDebug
```

Windows（PowerShell）：

```powershell
powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1
.\gradlew.bat assembleDebug
```

- 两个脚本都会在已存在且哈希匹配时**自动跳过下载**，加 `--force` / `-Force` 可强制重新拉取。
- 解压后的二进制输出到 `app/src/main/jniLibs/arm64-v8a/libmihomo.so`，**已被 `.gitignore` 忽略**，请勿提交。
- 发布签名走环境变量或 `~/.gradle/gradle.properties`（`WEBMINI_KEYSTORE` 等），详见 [BUILD.md](BUILD.md)。

> The embedded core is never committed. `scripts/fetch-mihomo.sh` / `.ps1` download the official `mihomo-android-arm64-v8-v1.19.35.gz`, decompress it, and refuse to install it unless the SHA-256 matches `e46bfa99…f86a79`.

---

## 上游致谢 · Credits

- **[Webmini](https://github.com/MrHuaweiFan/webmini)** — MIT License，Copyright (c) 2024 Webmini。本项目的 WebView 壳、WebView 切换器与 Gemini 站点适配均源于此，衍生修改声明见 [LICENSE](LICENSE)。
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)** — GPL-3.0。内置代理核心来自其官方 Release，构建时按原样下载并校验 SHA-256，仓库不重新分发二进制。
- **[WebGPT](https://github.com/MrHuaweiFan/WebGPT)** — Webmini 的上游 WebView 框架。
- AndroidX / Material Components for Android — Apache-2.0。

> This project is a derivative work of Webmini (MIT). The embedded proxy core is the official MetaCubeX/mihomo release (GPL-3.0), fetched and SHA-256 verified at build time and never committed.

---

## Star 呼吁 · Star the Repo

如果这个项目帮你**甩掉了常驻的 Clash 和系统 VPN 图标**、让 Gemini 在手机上**一秒开问**，请点一个 ⭐ **Star** ——
你的 Star 会让更多被「唯一 VPN 槽位」折磨的安卓用户看到它，也能让这个仓库持续更新。

> If this project freed you from an always-on Clash and the status-bar VPN icon, please **Star** ⭐ — it helps more Android users find it and keeps the repo alive.

[![Star this repo](https://img.shields.io/github/stars/tao1256/Gemini-Direct-Android?style=social)](https://github.com/tao1256/Gemini-Direct-Android/stargazers)

---

## 免责声明 · Disclaimer

本项目为**独立、非官方的第三方客户端**，与 Google 无任何关联、未获 Google 背书或赞助。
App 仅以 WebView 加载公开网站 `gemini.google.com`，与通用浏览器行为一致。"Gemini" 是 Google LLC 的商标。
代理核心仅在本机回环地址监听，请遵守你所在地区的法律法规与网络服务条款，**请仅使用你合法拥有的代理凭据**。

> This is an independent, unofficial client, not affiliated with, endorsed by, or sponsored by Google. "Gemini" is a trademark of Google LLC. You are responsible for complying with the laws and terms applicable in your region and for using only proxy credentials you legally own.
