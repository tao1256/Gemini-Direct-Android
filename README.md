<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" alt="Gemini Direct Logo">

# Gemini Direct for Android

**无需手动打开代理 · 直连官方原版（无中转低风控） · 免谷歌框架 · 桌面小组件 0 延迟发送**

*No Manual VPN Toggling · Direct Official Web (No 3rd-Party Relay) · No GMS Required · Zero-Latency Home-Screen Widget*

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
    <img src="https://img.shields.io/github/license/tao1256/Gemini-Direct-Android?style=for-the-badge&color=6366F1" alt="MIT License">
  </a>
</p>

<p>
  <img src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 5.0+">
  <img src="https://img.shields.io/badge/No%20GMS-Huawei%20%2F%20HarmonyOS%20Ready-10B981" alt="No GMS">
  <img src="https://img.shields.io/badge/Zero%20VPN%20Slot-55ms%20mihomo-0EA5E9" alt="Zero VPN">
  <img src="https://img.shields.io/badge/Permissions-No%20Overlay%20Needed-64748B" alt="Minimal Permissions">
  <img src="https://img.shields.io/badge/Media-720p%20Video%20%26%20Office%20Compress-8B5CF6" alt="Media3">
  <img src="https://img.shields.io/github/actions/workflow/status/tao1256/Gemini-Direct-Android/build-apk.yml?label=CI&logo=github" alt="CI Status">
</p>

**[📥 下载最新版 APK (v6.2.3)](https://github.com/tao1256/Gemini-Direct-Android/releases/latest)** · **[✨ 核心亮点](#-核心功能)** · **[⚡ 3 步上手](#-3-步快速上手)** · **[💻 手机连电脑 MCP](docs/MCP_GUIDE.md)** · **[🛡️ 安全红线](#-安全与隐私红线)** · **[📋 更新日志](CHANGELOG.md)**

<br>

<img src="docs/media/hero-preview.gif" width="760" alt="Gemini Direct 核心功能演示">

</div>

---

> [!IMPORTANT]
> ### 为什么选择 Gemini Direct？
> 1. **无需手动打开代理**：只需在设置里粘贴一次订阅链接或导入 YAML，以后**直接点开就能用**——内置官方 `mihomo` 核心 **55 ms 秒启**，不占系统 VPN 槽位、无状态栏 VPN 图标、不影响其他任何 App，划掉即零耗电。
> 2. **直连官方原版（无中转低风控）**：直连官方 `gemini.google.com`，**零第三方 API 中转、零协议魔改**，大幅降低非官方客户端常见的风控风险；**无需谷歌框架（GMS）**（华为/鸿蒙/国产机直装），**普通免费 Google 账号即可使用**，有 Google AI Pro / Ultra 会员自动解锁全部旗舰模型。

---

## ✨ 核心功能

| 优先级 | 核心功能 | 真实体验 |
| :---: | :--- | :--- |
| ⚡ | **桌面小组件 0 延迟发送** | **使用小组件可 0 延迟与 Gemini 对话**：点开极光小组件开始打字或拍图/录视频时，后台已无感拉起代理内核、预热 Chromium 并提前把 Gemini 主页加载就绪；手指点「发送」瞬间接管直发，真正 **0 等待**；中途取消 10 秒自动销毁释放，零后台偷电。 |
| 🎛️ | **小组件「对话 / 任务」+ 模型与思考强度无感切换** | **零硬编码动态同步账号真实模型目录**（Free / Pro / Ultra 全适配，未解锁档位自动灰显加锁 `🔒`）；支持在悬浮小组件内一键切换 **对话 / 任务**、模型与思考强度，后台 **~100–200 ms 离屏静默预切换**（不闪菜单、取消不污染默认模式），点发送直接以目标模型发问。 |
| 🎥 | **拍图 / 拍视频后台预上传 + 全屏预览与即时撤回** | 展开 `+` 即享 **`相机 \| 视频 \| 相册 \| 文件`** 4 胶囊（长按「相机」或「再拍」同样直达拍视频）；**照片与视频均在打字期间后台双线程静默压缩并预上传**；点缩略图可裁剪涂鸦或**全屏播放预览视频**，点 `×` 删除立刻中止并自动撤回旧附件，横竖屏拍照/录像永不丢图。 |
| 🚀 | **一次配置 · 无需手开代理** | 支持 **HTTPS 订阅链接（Clash YAML / Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2`，其中 URI 转换器已功能冻结）** 与本地 YAML 导入（兼容 `v5.4–v5.8` 老版静默迁移）；进程级 `ProxyController` 隔离、不抢 VPN 槽位；手动开启外部 Clash / v2rayNG 等系统 VPN 时自动礼让不冲突。 |
| 🧭 | **极简节点切换测速 + 7 天自动更新** | 设置页内置 **「节点与测速」** 弹窗：一键并发测速、实时彩色延迟徽标、支持手动锁定任意节点或切回 `⚡ 自动优选`（家宽置顶 + 非港澳主力 + 港澳 `HKMO-AI` 热备 + 按量兜底）；支持 **每 7 天后台静默刷新订阅**，失败保留原配置。 |
| 🎬 | **图片 / 720p 视频 / Office 智能压缩** | **图片**：`>450 KB` 压至 2560px（长截图短边 1440px 防糊 + 32-bit 零色带，提速 ~10×）；<br>**视频**：`>4 MB` 用 Jetpack Media3 硬件极速转码为 **720p @ 15fps @ 1.2 Mbps HEVC/H.264**（HDR 转 SDR，13 MB 短视频压至 ~450 KB、瘦身 95%+ 且直通后台预上传）；<br>**Office**：`>3 MB` 的 `.pptx`/`.docx`/`.xlsx` 仅压缩内嵌大图，**文字、公式、图表与排版 0 损伤**，1–3 秒瘦身 50%–85%。 |
| 💻 | **一键唤醒 `@MCP` 远程操控电脑** | **可一键唤醒 MCP，网页端也可以操控电脑**：设置里填入你的 MCP 连接器名称（如 `我的电脑` / `助手`），点输入框或小组件 💻 图标一键挂载 `@名称`；支持按需开启**「自动确认 MCP 工具权限」**（默认关闭，仅严格匹配当前自定义 `@MCP` 权限卡片，内建 6 重防误点隔离），附零基础 [MCP 连接教程](docs/MCP_GUIDE.md)。 |
| 📤 | **系统相册多选直接分享** | 支持 Android `ACTION_SEND_MULTIPLE`：在相册或文件管理器一次选中 **最多 10 个** 照片、视频、PDF 或 Office 文档，系统分享 → **发送到 Gemini** 自动批量压缩并注入。 |
| 🔄 | **应用内免代理更新（通知栏进度条）** | 设置页点 **「检查更新 → 更新」**，全程走内置代理直下 GitHub Release，**通知栏实时显示进度条与「取消下载」按钮**，下载完成前绝不杀代理进程，**强校验 SHA-256 + 签名证书一致**后一键覆盖升级（完整保留登录态与订阅）。 |
| 🔋 | **极简权限 & 零后台耗电** | **零谷歌框架、零 VPN 槽位、零悬浮窗权限**（`v6.1.1` 已彻底移除 `SYSTEM_ALERT_WINDOW`）；切后台 2s 冻结 JS、90s 自动停核、划掉进程彻底零残留。 |

---

## 🏗️ 零 VPN 槽位架构一览

```mermaid
flowchart LR
    A["📱 桌面小组件 / 系统多图分享 / App"] --> B["⚡ 静默预热 · 无感切模型 · 后台预上传\n(图片/视频双线程 · 点修改/删除即刻撤回)"]
    A --> C["🗜️ 本地高清智能压缩\n照片 2560px · 视频 720p · Office 内嵌图"]
    B --> D["🌐 Chromium WebView\n(进程级 ProxyController · 0 VPN 槽位)"]
    C --> B
    D -->|"仅白名单域名\n127.0.0.1 随机端口"| E["🛡️ 内置 mihomo 核心\n(55ms 秒启 · Bearer 鉴权 · MATCH,REJECT)"]
    E -->|"GEMINI-SELECT\n自动四层优选 / 手动锁定"| F["✨ 官方 gemini.google.com\n(直连官方原版 · @MCP 控电脑)"]
```

---

## ⚔️ 对比传统方案

| 体验维度 | **Gemini Direct v6.2.2** | 普通网页套壳 | 常驻 Clash / 全局 VPN |
| :--- | :--- | :--- | :--- |
| **需要手动开关代理吗** | **不需要**（一次配好，点击即用） | 每次手开 | 每次手开或常驻费电 |
| **账号风控风险** | **较低**（直连官方原版，无中转/无魔改） | 视实现 | 官方原版 |
| **谷歌框架（GMS）** | **不需要**（华为/鸿蒙/国产机直装） | 不需要 | 官方 App 强依赖 GMS |
| **Google 会员要求** | **不需要**（免费直登，有会员自动更强） | 不需要 | 不需要 |
| **占用 Android VPN 槽位 / 影响其他 App** | **0 占用 · 0 VPN 图标 · 0 影响** | 0 占用 | 独占唯一槽位 · 影响全局 |
| **桌面小组件 0 延迟发送** | **静默预热 + 双模式/模型无感切换 + 图/视频预上传 + 预览编辑** | 无 | 无 |
| **节点测速切换 & 7 天自动更新** | **内置一键测速换节点 + 静默刷新订阅** | 无 | 需切到另一款 App 操作 |
| **大图 / 视频 / Office 上传** | **全自动高清压缩（提速 5–10×，小字不糊）** | 原文件慢传/超时 | 原文件慢传/超时 |
| **应用内免代理更新** | **内置代理直下 + 通知栏进度 + 签名双校验** | 需手开代理去网页下 | 需开全局代理 |
| **权限与后台待机耗电** | **零悬浮窗 · 2s 冻 JS + 90s 停核** | 视实现 | 后台常驻耗电 |

---

## ⚡ 3 步快速上手

### 第 1 步 · 下载安装
前往 [Releases 最新版](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) 下载 `Gemini-v6.2.2.apk` 直接安装（支持 Android 5.0+，主流 ARM64 机型自动启用内置核心）。

### 第 2 步 · 一次性导入代理订阅（以后彻底告别手开代理）
1. 长按桌面 Gemini 图标 → 点 **「Gemini 设置」**（长按快捷菜单极简，仅保留 **发起新对话** 和 **Gemini 设置**）；
2. 在 **「网络与专属代理」** 卡片中任选一种方式：
   - **订阅链接导入**：粘贴 `https://` 订阅链接（自动兼容 Clash YAML 与通用 Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2`，默认开启 **每 7 天自动静默更新**）；
   - **导入 YAML 文件**：选择本地 Clash YAML 配置；
   > **订阅支持边界**：优先使用机场提供的 **标准 Clash / Mihomo YAML 订阅链接** 或本地 YAML 文件；内置 Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2` URI 列表转换器已**功能冻结**（仅修崩溃与安全漏洞，不再新增协议或非标参数）。其他协议（如 `tuic`、`anytls`、`wireguard`、`socks5` 等）请先用 subconverter 转为 Clash/Mihomo YAML 后再导入。
3. 需要指定出口时，随时点 **「节点与测速」** 一键测速并切换；平时保持 `⚡ 自动优选（默认）` 即可。

<details>
<summary>🔍 点击展开：四层智能节点分档与港澳热备策略</summary>

- **仅屏蔽中国大陆 / 俄罗斯，不强删港澳节点**：完整保留全部香港 / 澳门节点归入 `HKMO-AI` 次级热备——有台/日/新/美等节点时自动优先，避免未解锁港澳节点靠低延迟抢占触发地区封锁；拥有解锁港澳专线或纯港澳订阅的用户照样开箱即用；
- **四层自动优选**：
  1. **Tier 1 主力置顶**：非港澳「家宽 / 住宅 / 原生家宽」节点置顶（最低 Google 验证码风控）；
  2. **Tier 2 主力热备**：其余非港澳主力归入 `PRIMARY-AUTO`（`url-test`, `lazy: true` 零空闲探测）；
  3. **Tier 3 港澳热备**：香港 / 澳门节点归入 `HKMO-AI`（`lazy: true`）；
  4. **Tier 4 零流量兜底**：含「备用 / 按量 / Backup / Metered」节点归入 `BACKUP-AI`（`lazy: true`，主力全挂才启用）；
- **外部 VPN 和平共处**：检测到系统已开 Clash / v2rayNG 等外部 VPN 时自动礼让，关闭后无缝切回内置核心。

</details>

### 第 3 步 · 添加桌面小组件 & 随时一键升级
- 返回主页登录你的普通 Google 免费账号即可开聊；
- 长按手机桌面 → **小组件** → 添加 **「Gemini 快捷提问栏」**，体验 **0 延迟发送**、后台预上传与一键 `@MCP`；
- 后续有新版时，直接在设置页点 **「检查更新 → 更新」** 即可免代理下载并覆盖升级（完整保留登录态、订阅与节点偏好）。

---

## 💻 手机远程操控电脑（MCP）

想在手机上点一下电脑图标 💻，就让官方 Gemini 网页端远程读写你电脑里的文件、跑脚本、审代码？

- 在 **「Gemini 设置 → MCP 远程连接电脑」** 中填入你在网页版 Gemini 里设置的连接器名称（默认 `我的电脑`，例如改为 `助手` 后点击 💻 自动插入 `@助手`）；
- **自动确认 MCP 工具权限（默认关闭，按需开启）**：如果你已在电脑端做好白名单目录隔离，不想每次工具调用都手点授权，可在设置页打开此开关——开启后仅对与当前自定义 `@MCP` 同名的权限卡片自动点击「始终允许」（无则兜底「允许一次」），绝不匹配其他第三方应用或普通对话框；关闭开关立即彻底停用；
- 保姆级零基础教程：**[📖 手机端 Gemini 连接电脑 MCP 完整教程](docs/MCP_GUIDE.md)**。

---

## 🛡️ 安全与隐私红线

所有防线均在开源代码中完全可审计，详见 [SECURITY.md](SECURITY.md)：

| 防线维度 | 实现细节 |
| :--- | :--- |
| **零内置节点 / 零凭据** | 公开源码与发行 APK **不含任何代理节点、账号或密码**，仅处理用户自行导入的配置。 |
| **私有隔离存储** | 代理配置仅存于 `noBackupFilesDir/embedded_proxy/`（`0600`、`allowBackup="false"`），不进云备份、不暴露给第三方。 |
| **回环控制面鉴权隔离** | 内置 `mihomo` 仅绑定 `127.0.0.1` 随机端口（`allow-lan: false`），控制接口强制每次启动随机 64 位 Bearer `secret`（仅内存驻留、永不记日志）；`network_security_config` 仅放行 `127.0.0.1`/`localhost` 回环明文；代理路由严格域名白名单 + **`MATCH,REJECT`**。 |
| **反 SSRF 与 DNS 重绑定** | 订阅拉取仅限 `https://`，预解析全量 IP 并拦截私有/回环/CGNAT/RFC IPv4 & IPv6 保留网段，在直连校验 IP 的同时完整保留 TLS SNI 主机名校验与 20 s/30 s 全局超时，绝不打印订阅 Token。 |
| **MCP 自动授权 6 重隔离** | 「自动确认 MCP 工具权限」默认关闭；开启后仅匹配当前自定义 `@MCP` 卡片标题区（彻底隔离下方工具参数预览区），强制存在可见且未禁用的拒绝按钮、严格容器扩界早停、拦截已知第三方应用与短名/通用词，关闭开关立即停用。 |
| **外部共享沙盒隔离** | `ACTION_SEND` / `ACTION_SEND_MULTIPLE` 强制仅允许 `content://`，拒绝 `file://` 与本应用/同 UID Provider（含多用户前缀归一化），限最多 10 文件、单文件 250 MB。 |
| **更新包双重完整性校验** | 应用内更新强校验 GitHub API **SHA-256 摘要 + 本应用签名证书 SHA-256 + 包名一致**，并优先绑定系统安装器。 |
| **供应链可验证** | 仓库不托管 61 MB 二进制核心，构建时由脚本下载官方 `mihomo v1.19.35` 并强制校验 SHA-256。 |

---

## ❓ 常见问题 FAQ

<details>
<summary><b>1. 华为 / 鸿蒙 / 国产手机没有 Google Play 和 GMS 框架能用吗？</b></summary>

可以，**完全不需要 GMS / 谷歌三件套**，直接下载 APK 安装登录即可使用。

</details>

<details>
<summary><b>2. 会不会封 Google 账号？需要开通会员吗？</b></summary>

直连官方 `gemini.google.com`，**零第三方 API 中转与协议魔改**，大幅降低非官方客户端常见的风控风险；普通免费 Google 账号即可使用，有 Google AI Pro / Ultra 会员则自动解锁更强旗舰模型与更高额度。

</details>

<details>
<summary><b>3. 压缩图片、视频和 PPT 会不会把小字压糊？可以关掉吗？</b></summary>

不会。图片保留 2560px / 长截图短边保护 + 32-bit 色彩；视频针对 Gemini 抽帧特性硬件转码为 720p @ 15fps @ 1.2 Mbps HEVC（画面锐利、体积极小且秒传）；Office 仅压缩 >250 KB 内嵌大图而不触碰文字与矢量公式；均有 ≥20% 体积收益门槛（不达标直发原文件），也可在设置中一键关闭直传原文件。

</details>

<details>
<summary><b>4. 平时自己开着 Clash / v2rayNG 等系统 VPN 会冲突吗？</b></summary>

不会。检测到系统 VPN 已开启时内置核心会自动礼让，不抢槽位也不重复代理；关掉系统 VPN 后自动无缝切回内置核心。

</details>

<details>
<summary><b>5. 覆盖安装新版会丢掉登录态或代理订阅吗？</b></summary>

不会。官方 Release 统一签名，应用内一键更新或手动下载覆盖安装均可完整保留登录态、历史记录、代理订阅与 MCP 名称。

</details>

<details>
<summary><b>6. 桌面小组件切换账号后模型没更新，或刚断网恢复提示「模型正在加载中」怎么办？</b></summary>

点开小组件模型菜单会自动强制同步当前账号的真实模型目录（支持多账号 `/u/<N>/app` 路由）；若遇临时断网导致 12 秒内未返回，菜单会自动展示「重新同步」按钮，网络恢复后点一下即可立即刷新。

</details>

<details>
<summary><b>7. 开启「自动确认 MCP 工具权限」安全吗？会不会误点 Gmail / Drive 或删除对话弹窗？</b></summary>

该开关**默认关闭**，开启前建议先确保你的电脑端 MCP Server 已做好白名单目录隔离。开启后内建 6 重防误点机制：只认同时带有「始终允许/允许一次」+ 可见拒绝按钮 + 授权问句 + 与你自定义 `@MCP` 同名标题区的权限卡片，彻底隔离下方参数预览区，拦截 Gmail / Drive / GitHub / Notion 等第三方应用以及删除对话等普通确认框；关闭开关后立即彻底停用。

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

完整发布签名构建说明见 [BUILD.md](BUILD.md)，贡献规范见 [CONTRIBUTING.md](CONTRIBUTING.md)。

</details>

---

## 🙏 致谢与开源许可

- **[Webmini](https://github.com/MrHuaweiFan/webmini)** & **[WebGPT](https://github.com/MrHuaweiFan/WebGPT)**（MIT）—— WebView 容器与站点基础框架源自此。
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)**（GPL-3.0）—— 内置核心采用官方未修改发行版，构建时自动下载校验。
- **[AndroidX Media3](https://github.com/androidx/media)**（Apache-2.0）—— 硬件加速 720p 视频压缩引擎。
- 本项目源码以 **[MIT License](LICENSE)** 开源（完整衍生与第三方声明见 [NOTICE.md](NOTICE.md)）。

---

<div align="center">

### ⭐ 觉得好用？点一颗 Star 支持一下！

你的每一颗 ⭐ 都能帮助更多「不想手动开代理 / 没有谷歌框架」的安卓用户找到这个工具

<p>
  <a href="https://github.com/tao1256/Gemini-Direct-Android/stargazers">
    <img src="https://img.shields.io/github/stars/tao1256/Gemini-Direct-Android?style=social" alt="Star on GitHub">
  </a>
</p>

<a href="https://star-history.com/#tao1256/Gemini-Direct-Android&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date" width="520" />
  </picture>
</a>

<br><br>

<sub>免责声明：本项目为独立非官方第三方开源客户端，与 Google LLC 无任何关联，仅通过 WebView 加载官方公开网站 <code>gemini.google.com</code>。本项目不提供任何代理节点或网络服务，请仅使用您合法拥有的网络凭据并遵守当地法律法规。</sub>

</div>
