<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" alt="Gemini Direct Logo">

# Gemini Direct for Android

**免谷歌框架 · 免手开代理 · 小组件 0 延迟直聊 · 官方原版 Gemini 安卓直连客户端**

*No GMS · Zero VPN Slot · 55ms Built-in Mihomo · Zero-Latency Widget Pre-Upload · Official Unmodified `gemini.google.com`*

<p>
  <strong>简体中文</strong> | <a href="README_EN.md">English</a>
</p>

<p>
  <a href="https://github.com/tao1256/Gemini-Direct-Android/releases/latest">
    <img src="https://img.shields.io/github/v/release/tao1256/Gemini-Direct-Android?style=for-the-badge&logo=github&color=2563EB&label=Download" alt="Latest Release">
  </a>
  <a href="https://github.com/tao1256/Gemini-Direct-Android/stargazers">
    <img src="https://img.shields.io/github/stars/tao1256/Gemini-Direct-Android?style=for-the-badge&logo=github&color=F59E0B" alt="GitHub Stars">
  </a>
  <a href="https://github.com/tao1256/Gemini-Direct-Android/releases">
    <img src="https://img.shields.io/github/downloads/tao1256/Gemini-Direct-Android/total?style=for-the-badge&color=10B981" alt="Downloads">
  </a>
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-6366F1?style=for-the-badge" alt="MIT License">
  </a>
</p>

<p>
  <img src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 5.0+">
  <img src="https://img.shields.io/badge/GMS-Not%20Required-10B981" alt="No GMS">
  <img src="https://img.shields.io/badge/Zero%20VPN%20Slot-ProxyController-0EA5E9" alt="Zero VPN">
  <img src="https://img.shields.io/badge/Core-mihomo%20v1.19.35-111827" alt="Mihomo">
  <img src="https://img.shields.io/badge/Video-Media3%201080p-8B5CF6" alt="Media3 1080p">
  <img src="https://img.shields.io/github/actions/workflow/status/tao1256/Gemini-Direct-Android/build-apk.yml?label=CI&logo=github" alt="CI Status">
</p>

**[📥 下载最新版 APK (v6.1)](https://github.com/tao1256/Gemini-Direct-Android/releases/latest)** · **[⚡ 3 步上手](#-3-步快速上手)** · **[💻 手机连电脑 MCP](docs/MCP_GUIDE.md)** · **[🛡️ 安全与隐私](#-安全与隐私红线)** · **[📋 更新日志](CHANGELOG.md)** · **[❓ 常见问题](#-常见问题-faq)**

</div>

---

> [!TIP]
> **官方原版无魔改，不封号 · 无需谷歌框架（华为/鸿蒙/国产安卓直装） · 无需 Google 会员即可免费使用（有会员自动解锁更强旗舰模型） · 一次配好订阅，以后直接点击使用，无需手动开代理。**

## ✨ 核心特性一览

| 模块 | 核心亮点 |
| :--- | :--- |
| 🚀 **无感专属代理** | 内置官方 `mihomo` 核心 **55 ms 秒启**；基于进程级 `ProxyController`，**不占 Android VPN 槽位、状态栏无 VPN 图标、不影响手机其他 App**；支持 **HTTPS 订阅链接（Clash / Base64 / 通用节点）** 与本地 YAML 一次导入，划掉即零后台耗电。 |
| 🎛️ **节点切换 / 测速与 7 天自动更新 (v6.1)** | 设置页内置 **「节点与测速」** 弹窗：一键并发探测全部节点延迟，自由在 **「⚡ 自动优选」** 与 **「手动锁定节点」** 间切换并自动记忆；支持 **每 7 天后台静默更新订阅**（失败自动保留旧配置）。 |
| ⚡ **小组件 0 延迟对话** | **使用小组件可 0 延迟与 Gemini 对话**：点开桌面小组件打字或选图时，后台已静默拉起内核、预热页面并加载就绪，点发送瞬间接管直发；中途退出 10 秒自动销毁释放，零偷电。 |
| 🖼️ **后台预上传 + 即时撤回** | 小组件选图/拍照后，在你打字期间**后台静默高清压缩并预先上传进 Gemini 输入框**；点击缩略图预览/裁剪涂鸦或点 `×` 删除，**立刻中止上传并自动撤回旧图**，绝不误发未编辑原图。 |
| 📤 **系统多图 / 多文件分享 (v6.1)** | 原生支持安卓 `ACTION_SEND_MULTIPLE`：在相册或文件管理器一次多选最多 **10 个**图片/视频/文档分享至 **「发给 Gemini」**，自动走高清智能压缩并批量注入输入框。 |
| 🎬 **全媒体极速智能压缩** | **图片**：`>450 KB` 智能高清压缩（2560px / 长截图短边保护 / 32-bit 零色带，提速 ~10×）；<br>**视频**：`>12 MB` 基于 Jetpack Media3 硬件转码，**长短视频一律保持 1080p 锐利画质**（HEVC/H.264 + HDR 转 SDR），体积缩小 80%–90%+；<br>**Office**：`>3 MB` 的 `.pptx`/`.docx`/`.xlsx` 仅压缩内嵌大图（2560px / 88%），**100% 不动文字、公式、图表与排版**，1–3 秒瘦身 50%–85%。 |
| 💻 **一键唤醒 MCP 控电脑** | **可一键唤醒 MCP，网页端也可以操控电脑**：设置里填入你的 MCP 连接器名称（如 `我的电脑` / `助手`），点输入框或小组件 💻 图标一键挂载 `@名称`，附保姆级 [MCP 连接教程](docs/MCP_GUIDE.md)。 |
| 🔄 **应用内免代理更新与通知进度 (v6.1)** | 设置页点 **「检查更新 → 更新」**，全程自动走内置代理直连 GitHub 下载，**系统通知栏实时显示进度条并支持直接取消**，**强校验 SHA-256 + 应用签名证书一致**后自动调起系统安装器覆盖升级，完整保留登录态与配置。 |

---

## 🏗️ 工作原理架构

```mermaid
flowchart LR
    A["📱 桌面小组件 / App 入口"] --> B["⚡ 静默预热 & 后台预上传"]
    A --> C["🗜️ 本地智能压缩引擎\n图片 2560px · 视频 1080p · Office 内嵌图"]
    B --> D["🌐 Chromium WebView\n(进程级 ProxyController · 0 VPN 槽位)"]
    C --> B
    D -->|"仅白名单域名\n127.0.0.1 随机端口"| E["🛡️ 内置 mihomo 核心\n(55ms 秒启 · MATCH,REJECT)"]
    E -->|"家宽置顶 · 港澳保留热备"| F["✨ 官方 gemini.google.com\n(原版无魔改 · 支持 @MCP 控电脑)"]
```

---

## ⚔️ 对比传统方案

| 体验维度 | **Gemini Direct v6.1** | 普通网页套壳 | 常驻 Clash / 全局 VPN |
| :--- | :--- | :--- | :--- |
| **谷歌框架（GMS）** | **不需要**（华为/国产机直装） | 不需要 | 官方 App 强依赖 GMS |
| **Google 会员要求** | **不需要**（免费直登，会员更强） | 不需要 | 不需要 |
| **需要手动开关代理吗** | **不需要**（一次配好，点击即用） | 每次手开 | 每次手开或常驻费电 |
| **占用 Android VPN 槽位** | **不占用**（进程级隔离） | 不占用 | 独占唯一槽位 |
| **状态栏 VPN 图标 / 影响其他 App** | **0 图标 · 0 影响** | 无 | 有图标 · 影响全局网络 |
| **代理启动速度（实测）** | **55–58 ms** | — | 1.5–4 秒 |
| **桌面小组件 0 延迟提问** | **静默预加载 + 后台预上传 + 即时撤回 + 涂鸦裁剪** | 无 | 无 |
| **大图 / 视频 / Office 上传** | **全自动高清智能压缩（提速 5–10×，细节不糊）** | 原文件慢传/超时 | 原文件慢传/超时 |
| **应用内免代理升级** | **内置代理直下 + SHA-256 & 签名双校验** | 需手开代理去网页下 | 需开全局代理 |
| **后台待机耗电** | **2s 冻 JS + 90s 停核 + 划掉零残留** | 视实现 | 后台常驻耗电 |

---

## ⚡ 3 步快速上手

### 第 1 步 · 下载安装
前往 [Releases 最新版](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) 下载 `Gemini-v6.1.apk` 直接安装（支持 Android 5.0+，主流 ARM64 机型自动启用内置核心）。

### 第 2 步 · 一次性导入代理订阅（以后彻底免手开代理）
1. 长按桌面 Gemini 图标 → 点 **「Gemini 设置」**（长按菜单极简，仅保留 **发起新对话** 和 **Gemini 设置**）；
2. 在 **「网络与专属代理」** 卡片中任选一种方式：
   - **订阅链接导入**：粘贴你的 `https://` 订阅链接（兼容 Clash YAML 与通用 Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2`，自动记忆支持一键更新）；
   - **导入 YAML 文件**：直接选择本地 Clash YAML 配置；
3. 导入后自动编译为极简本地配置，无需任何手动调参。

<details>
<summary>🔍 点击展开：自动节点分档与地区屏蔽策略</summary>

- **智能地区路由（不再一刀切剔除港澳节点）**：仅自动屏蔽中国大陆 / 俄罗斯节点；**保留全部香港 / 澳门节点为次级热备（`HKMO-AI`）**——有台/日/新/美节点时优先走非港澳节点避开送中风控，使用解锁港澳专线或仅含港澳订阅时照样开箱即用；
- **四层智能分档**：
  1. **Tier 1 主力置顶**：非港澳「家宽 / 住宅 / 原生家宽」节点自动置顶，最低 Google 风控概率；
  2. **Tier 2 主力热备**：其余非港澳主力归入 `PRIMARY-AUTO`（`url-test`, `lazy: true` 零空闲探测）；
  3. **Tier 3 港澳热备**：香港 / 澳门节点归入 `HKMO-AI`（`lazy: true`），既不会因低延迟抢占导致未解锁节点送中，也能完美支持解锁港澳专线与纯港澳订阅；
  4. **Tier 4 零流量兜底**：含「备用 / 按量 / Backup / Metered」的节点归入 `BACKUP-AI`（`lazy: true`，主力全挂才启用）；
- **与外部 Clash 和平共处**：检测到系统已开外部 VPN / Clash 时自动让位，关闭外部 VPN 后无缝切回内置核心。

</details>

### 第 3 步 · 开聊、添加小组件 & 后续一键更新
- 返回主页登录你的普通 Google 免费账号即可开聊；
- 长按手机桌面 → **小组件** → 添加 **「Gemini 快捷提问栏」**，随时体验 **0 延迟对话**、多图/视频后台预上传、涂鸦裁剪与一键 `@MCP`；
- 后续版本更新：直接在设置页点 **「检查更新 → 更新」** 即可自动走内置代理下载覆盖安装（首次安装会自动引导授权「安装未知应用」）。

---

## 💻 手机远程操控电脑（MCP）

想在手机上点一下电脑图标 💻，就让官方 Gemini 网页端远程读写你电脑里的文件、跑脚本、审代码？

- 在 **「Gemini 设置 → MCP 远程连接电脑」** 中填入你在网页版 Gemini 里设置的连接器名称（默认 `我的电脑`，例如改为 `助手` 后点击电脑图标自动插入 `@助手`，返回主页即时生效）；
- 零基础完整配置教程：**[📖 手机端 Gemini 连接电脑 MCP 保姆级教程](docs/MCP_GUIDE.md)**。

---

## 🛡️ 安全与隐私红线

`v6.0` 已通过全量源码多轮深度安全审计，核心防线全部源码可查：

| 防线维度 | 实现细节 |
| :--- | :--- |
| **零内置节点 / 零凭据** | 公开源码与发行 APK **不含任何代理节点、账号或密码**，仅处理用户自行导入的配置。 |
| **私有隔离存储** | 代理配置仅存于 `noBackupFilesDir/embedded_proxy/`（`0600`、`allowBackup="false"`），不进云备份、不暴露给第三方应用。 |
| **防本地端口滥用** | 内置 `mihomo` 仅绑定 `127.0.0.1` 随机空闲端口（`allow-lan: false`），严格按 Google / Gemini / GitHub 域名白名单放行，其余全部 **`MATCH,REJECT`**。 |
| **反 SSRF 与 DNS 重绑定** | 订阅拉取仅限 `https://`，逐跳拦截私有/回环/CGNAT/IPv6 映射地址，并在 TLS 握手前二次复核真实对端 IP；严禁在日志打印订阅 Token。 |
| **更新包双校验** | 应用内更新强制校验 GitHub API **SHA-256 摘要 + 本应用签名证书 SHA-256 + 包名一致**，且优先绑定系统安装器，防篡改与劫持。 |
| **供应链可验证** | 仓库不托管 61 MB 二进制核心，构建时由脚本自动下载官方 `mihomo v1.19.35` 并强制校验 SHA-256。 |

---

## ❓ 常见问题 FAQ

<details>
<summary><b>1. 华为 / 鸿蒙 / 国产手机没有 Google Play 和 GMS 框架能用吗？</b></summary>

可以，**完全不需要 GMS / 谷歌三件套**，直接下载 APK 安装登录即可使用。

</details>

<details>
<summary><b>2. 会不会封 Google 账号？需要开通会员吗？</b></summary>

本应用直连官方原版 `gemini.google.com`，**无任何魔改协议或第三方 API 中转**，正常使用与浏览器访问一致；普通免费 Google 账号即可使用，开通 Google AI Pro / Ultra 会员则自动享有更强旗舰模型与更高额度。

</details>

<details>
<summary><b>3. 压缩图片、视频和 PPT 会不会把小字压糊？可以关掉吗？</b></summary>

不会。图片保留 2560px / 长截图短边保护 + 32-bit 色彩，视频长短一律保持全 1080p，Office 仅压缩 >250 KB 内嵌大图而不触碰文字与矢量公式；同时所有压缩均有 ≥20% 体积收益门槛，不达标直接发原文件，也可在设置里一键关闭图片压缩。

</details>

<details>
<summary><b>4. 后续版本覆盖安装会丢掉登录态或代理订阅吗？</b></summary>

不会。官方 Release 统一签名，直接在 App 内点 **「设置 → 检查更新」** 或下载新版 APK 覆盖安装，登录状态、历史会话、代理节点与 MCP 名称全部完整保留。

</details>

---

## 🛠️ 从源码构建 · Build from Source

<details>
<summary>点击展开构建命令（JDK 17+ / Android SDK 34）</summary>

```bash
git clone https://github.com/tao1256/Gemini-Direct-Android.git
cd Gemini-Direct-Android

# 1. 下载并 SHA-256 校验官方 MetaCubeX/mihomo v1.19.35 ARM64 核心
bash scripts/fetch-mihomo.sh
# Windows:
# powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1

# 2. 编译 Debug APK
./gradlew assembleDebug
```

完整发布签名构建说明见 [BUILD.md](BUILD.md)。

</details>

---

## 🙏 致谢与开源许可

- **[Webmini](https://github.com/MrHuaweiFan/webmini)** & **[WebGPT](https://github.com/MrHuaweiFan/WebGPT)**（MIT）—— WebView 容器与站点基础框架源自此。
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)**（GPL-3.0）—— 内置核心采用官方未修改发行版，构建时自动下载校验。
- **[AndroidX Media3](https://github.com/androidx/media)**（Apache-2.0）—— 硬件加速 1080p 视频压缩引擎。
- 本项目源码基于 **[MIT License](LICENSE)** 开源。

---

<div align="center">

### ⭐ 如果这个项目帮到了你，点一颗 Star 是对我最大的鼓励！

你的每一颗 ⭐ 都能让更多「无 GMS / 不想常驻 Clash」的安卓用户发现这个工具

<p>
  <a href="https://github.com/tao1256/Gemini-Direct-Android/stargazers">
    <img src="https://img.shields.io/github/stars/tao1256/Gemini-Direct-Android?style=social" alt="Star on GitHub">
  </a>
</p>

<a href="https://star-history.com/#tao1256/Gemini-Direct-Android&Date">
  <img src="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date" width="520" alt="Star History Chart">
</a>

<br><br>

<sub>免责声明：本项目为独立非官方第三方开源客户端，与 Google LLC 无任何关联，仅通过 WebView 加载官方公开网站 <code>gemini.google.com</code>。本项目不提供任何代理节点或网络服务，请仅使用您合法拥有的网络凭据并遵守当地法律法规。</sub>

</div>
