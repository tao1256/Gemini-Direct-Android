<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="120" alt="Gemini Direct Logo">

# Gemini Direct for Android

**无需谷歌框架 · 无需 Google 会员（免费可用，有会员可用更好模型） · 官方原版无魔改不封号 · 无需手动开代理，一次配好直接点开秒用 · 使用小组件可 0 延迟与 Gemini 对话 · 可一键唤醒 MCP，网页端也可以操控电脑**

*No GMS Required · Free Google Account Ready (Pro/Ultra unlocks stronger models) · Official Unmodified Gemini (Ban-Safe) · Configure Once, Tap & Go · Zero-Latency Gemini Chat via Home Widget · One-Tap MCP Wake-Up to Control Your PC from Web Gemini*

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
  <img src="https://img.shields.io/github/actions/workflow/status/tao1256/Gemini-Direct-Android/build-apk.yml?label=CI&logo=github" alt="CI Status">
</p>

[📥 下载最新 APK](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) · [⚡ 3 步快速上手](#-3-步快速上手) · [💻 手机连电脑 MCP 教程](docs/MCP_GUIDE.md) · [🛡️ 隐私与安全设计](#-安全与隐私红线)

</div>

---

## 🌟 为什么大家都在换它？

用手机玩 Gemini，最烦的无非四件事：**没有谷歌框架装不上、每次提问前还得手动开代理软件、常驻 VPN 抢槽位又费电、传张手机照片转圈半分钟。**

**Gemini Direct** 把这些痛点一次全部干掉：

- ✅ **无需谷歌框架（GMS）**：华为 / 鸿蒙及所有国产安卓手机直接装、直接用，零依赖。
- ✅ **无需 Google 会员也能用（有会员可使用更好的模型）**：普通免费 Google 账号直接登录即可畅用官方 Gemini 网页版；如果你开通了 Google AI Pro / Ultra 会员，同样原生解锁全部更强旗舰模型与更高额度。
- ✅ **官方 Gemini 原版无魔改、不封号**：直连 `gemini.google.com` 官方原版页面，不经任何第三方 API 中转站，不改账号协议，安全稳健防风控。
- ✅ **无需手动开启代理，配置好后可直接点击使用**：在设置里粘贴一次**订阅链接（URL）**或导入 **YAML**，以后彻底告别来回切 Clash——内置官方 `mihomo` 核心 **55 ms 秒启**，不占系统 VPN 槽位、状态栏无 VPN 图标、不影响手机其他 App，划掉即零耗电。
- ✅ **使用小组件可 0 延迟与 Gemini 对话**：主屏点开极光小组件开始打字或选图时，后台已无感静默拉起内置核心、预热 Chromium 并将 `gemini.google.com` 主页提前加载就绪，手指点「发送」瞬间接管直发，真正做到 **0 延迟对话**；中途取消 10 秒自动销毁释放，零后台偷电。
- ✅ **应用内代理直连检查 & 一键下载更新**：检查更新与下载 GitHub Release 安装包全程自动走内置代理并强校验 SHA-256，免开 Clash 也能一键下载覆盖升级。
- ✅ **高清防糊大图秒传**：自动优化 `> 450 KB` 的大照片与长截图（普通照片 2560px / 长截图短边保护 1440px 防压扁文字 / 32-bit 零色带 / JPEG 88），6–10 MB 原图缩至 300–600 KB 提速 **10 倍**，文档与视频原样发送，设置内可一键开关。
- ✅ **可一键唤醒 MCP，网页端也可以操控电脑**：设置里填入你的 MCP 连接器名称（如 `我的电脑`、`助手`），点输入框左上角或小组件电脑图标 💻 即可一键唤醒对应 `@名称`，直接在官方网页端远程读写电脑文件、运行本地工具，附保姆级 [MCP 连接教程](docs/MCP_GUIDE.md)。

---

## ⚔️ 对比传统方案

| 体验维度 | **Gemini Direct v5.8** | 普通网页套壳 | 常驻 Clash / 全局 VPN |
| :--- | :--- | :--- | :--- |
| **谷歌框架（GMS）** | **不需要**（华为/国产机直装） | 不需要 | 官方 App 强依赖 GMS |
| **Google 会员要求** | **不需要**（免费账号直登） | 不需要 | 不需要 |
| **需要手动开关代理吗** | **不需要**（一次配好，点击即用） | 每次手开 | 每次手开或常驻费电 |
| **占用 Android VPN 槽位** | **不占用**（进程级 `ProxyController`） | 不占用 | 独占唯一槽位 |
| **状态栏 VPN 图标 / 影响其他 App** | **0 图标 · 0 影响** | 无 | 有图标 · 影响全局网络 |
| **代理启动速度（S20+ 实测）** | **55–58 ms** | — | 1.5–4 秒 |
| **订阅导入方式** | **HTTPS 订阅链接（Clash/Base64）+ 本地 YAML** | 无 | 需在另一款软件维护 |
| **桌面小组件极速提问** | **使用小组件可 0 延迟与 Gemini 对话 + 10 附件涂鸦裁剪** | 无 | 无 |
| **应用内免代理更新** | **内置代理直连 GitHub 检查与下载 + SHA-256 校验一键安装** | 需手开代理去网页下 | 需开全局代理 |
| **手机原图上传速度** | **高清智能压缩（提速 ~10×，文字不糊）** | 原图慢传 | 原图慢传 |
| **后台待机耗电** | **2s 冻 JS + 90s 停核 + 划掉零残留** | 视实现 | 后台常驻耗电 |

---

## ⚡ 3 步快速上手

### 1. 下载安装
前往 [Releases 最新版](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) 下载 `Gemini-v5.8.apk`，直接安装（支持 Android 5.0+，主流 ARM64 机型自动启用内置核心）。

### 2. 一次性配置订阅（以后再也不用手动开代理）
1. 长按桌面 Gemini 图标 → 点 **「Gemini 设置」**（长按菜单仅保留 **发起新对话** 和 **Gemini 设置**，极简清爽）；
2. 在顶部的 **「网络与专属代理」** 卡片中，二选一即可：
   - 点 **「订阅链接导入」**：直接粘贴你的机场 `https://` 订阅链接（自动兼容标准 Clash YAML 与通用 Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2` 订阅，并记住链接支持一键更新）；
   - 或点 **「导入 YAML 文件」**：从手机本地选择你的 Clash YAML 配置；
3. 导入后自动解析并生成极简本地配置：**自动屏蔽香港 / 澳门 / 中国大陆 / 俄罗斯等 Gemini 不支持地区**，自动将**家宽住宅节点置顶首选**、其余主力设为 `lazy` 热备、按量备用节点零流量兜底。

> 💡 如果你某天主动开了手机里的 Clash / VPN，App 会自动检测并让位给系统 VPN，互不打架；关掉系统 VPN 后自动切回内置核心。

### 3. 直接点开使用 & 添加桌面小组件
- 返回主页登录你的 Google 免费账号即可开聊；
- 长按手机桌面 → **小组件** → 添加 **「Gemini 快捷提问栏」**，随时一键弹窗打字、连拍/多图涂鸦编辑、语音输入或挂载 `@MCP`；
- 后续有新版时，直接在设置页底部点 **「检查更新 → 代理直下安装」**，全程通过内置代理拉取 GitHub 安装包并校验 SHA-256 后自动调起系统安装器覆盖升级（免开外部代理、完整保留登录态与节点配置）！

---

## 💻 手机远程连接电脑（MCP）

想在手机上点一下电脑图标 💻，就让官方 Gemini 帮你查电脑文件、写文档、跑本地工具？

- 在 **「Gemini 设置 → MCP 远程连接电脑」** 中填入你在网页版 Gemini 里起的连接器名字（默认 `我的电脑`，比如改为 `助手` 后点击电脑图标自动挂载 `@助手`，返回主页即时生效）；
- 完整零基础接入步骤见：**[📖 手机端 Gemini 连接电脑 MCP 保姆级教程](docs/MCP_GUIDE.md)**。

---

## 🛡️ 安全与隐私红线

| 维度 | 实现细节 |
| :--- | :--- |
| **零内置节点 / 零硬编码凭据** | 公开源码与发行 APK **不含任何代理服务器、账号或密码**，仅解析用户自己导入的配置。 |
| **私有隔离存储** | 导入后的配置保存在 `noBackupFilesDir/embedded_proxy/`（`0600` 权限、`allowBackup="false"`，不进云备份、不进 FileProvider）。 |
| **防本地端口滥用** | 内置 `mihomo` 仅监听 `127.0.0.1` 随机空闲端口（`allow-lan: false`），路由严格限定 Google / Gemini / GitHub 域名白名单 + **`MATCH,REJECT`**，本地其他 App 无法蹭网或滥用。 |
| **反 SSRF 订阅拉取** | URL 订阅仅允许 `https://`，每跳重定向均校验目标 IP（拦截回环、私有内网、CGNAT、IPv4-mapped IPv6、NAT64、6to4），响应体严格限 2 MB，且绝不向日志打印订阅 Token。 |
| **供应链可验证** | 仓库不提交 61 MB 二进制核心，构建时由 `scripts/fetch-mihomo.sh` / `.ps1` 从官方 Release 下载并**强制校验 SHA-256**（`e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79`）。 |

---

## 🛠️ 从源码构建 · Build from Source

环境要求：JDK 17+、Android SDK 34（Build-Tools 34.0.0）。

```bash
git clone https://github.com/tao1256/Gemini-Direct-Android.git
cd Gemini-Direct-Android

# 1. 下载并 SHA-256 校验官方 MetaCubeX/mihomo v1.19.35 ARM64 核心
bash scripts/fetch-mihomo.sh        # Windows 请运行: powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1

# 2. 编译 Debug APK
./gradlew assembleDebug
```

详细签名构建方式见 [BUILD.md](BUILD.md)。

---

## 🙏 致谢与许可 · Credits & License

- **[Webmini](https://github.com/MrHuaweiFan/webmini)** & **[WebGPT](https://github.com/MrHuaweiFan/WebGPT)**（MIT License）—— 本项目的 WebView 壳与站点基础框架源自此。
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)**（GPL-3.0）—— 内置代理核心采用其官方未修改发行版，构建时下载校验，仓库不托管二进制。
- 本项目源码以 **[MIT License](LICENSE)** 开源。

---

<div align="center">

### ⭐ 觉得好用？顺手点个 Star 支持一下！

你的每一颗 ⭐ 都能帮助更多「没有谷歌框架 / 不想常驻 Clash」的安卓用户找到这个宝藏工具！

<a href="https://github.com/tao1256/Gemini-Direct-Android/stargazers">
  <img src="https://img.shields.io/github/stars/tao1256/Gemini-Direct-Android?style=social" alt="Star on GitHub">
</a>

<sub>免责声明：本项目为独立非官方第三方客户端，与 Google LLC 无任何关联，仅以 WebView 加载官方公开网站 <code>gemini.google.com</code>。本项目不提供任何代理服务，请仅使用合法拥有的网络凭据并遵守当地法律法规。</sub>

</div>
