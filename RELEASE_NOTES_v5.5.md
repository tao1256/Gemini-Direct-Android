# Gemini Direct v5.5 — URL 订阅导入 · 小组件静默预热 · 自定义 MCP · 全新设置页

> **核心承诺**：无需谷歌框架（GMS） · **无需 Google 会员（免费账号登录即用，有会员可使用更好的模型）** · 官方 Gemini 无魔改不封号 · 无需手动开代理，配好直接点开秒用！

---

## ✨ v5.5 重磅更新

1. **🔗 设置页新增「订阅链接（URL）」直接导入**
   - 直接粘贴你的 `https://` 机场订阅链接即可一键拉取并启动内置核心，记住链接方便以后一键「更新订阅」；
   - 自动识别标准 **Clash / Mihomo YAML** 以及常见 **Base64 / 分享链接订阅**（完整支持 `vmess` / `vless` / `trojan` / `ss` / `hysteria2` / `hy2` 协议与 IPv6/特殊符号节点名）；
   - 严格安全防护：仅允许 `https://`、反 SSRF（含 IPv4-mapped IPv6 / NAT64 / 重定向逐跳校验）、防 YAML 注入与 2 MB 上限。

2. **⚡ 桌面小组件打字时后台静默预热 Gemini**
   - 点开桌面小组件开始输入/选图时（键盘弹出稳定 260ms 后），后台静默提前拉起内置核心、Chromium 引擎并预加载 `gemini.google.com/app` 主页；
   - 打完字点「发送」直接无缝接管已热好的页面，**几乎零等待秒发**；中途取消则 10 秒后自动销毁预热页并停核，零后台耗电。

3. **💻 自定义 MCP 名称 + 保姆级连接教程**
   - 在设置页 **「MCP 远程连接电脑」** 中支持自定义挂载名称（默认 `我的电脑`，例如填入 `助手`，点击输入框左上角或小组件电脑图标自动精准挂载 `@助手`，返回主页即时生效，且不误伤正文普通词）；
   - 新增 [《手机端 Gemini 连接电脑 MCP 保姆级指南》](https://github.com/tao1256/Gemini-Direct-Android/blob/main/docs/MCP_GUIDE.md)，设置页一键直达。

4. **🎨 Material 3 分组卡片设置页重构 + 极简桌面长按菜单**
   - 设置页全面重排为 6 大清晰分组卡片，把最常用的「网络与专属代理」「MCP 连接」提到首屏；
   - 长按桌面 Gemini 图标现在**只保留「发起新对话」和「Gemini 设置」**两项，清爽干练（自动清理旧版动态历史快捷方式）。

5. **🔄 设置页「检查更新」直连本 GitHub 仓库**
   - 内置更新器正式指向 `tao1256/Gemini-Direct-Android`，以后点「检查更新」即可直接下载最新版 APK 一键覆盖升级（自动保留登录态与代理配置）。

---

## 📦 下载与校验

- 直接下载下方附件 **`Gemini-v5.5.apk`** 安装即可（支持 Android 5.0+，覆盖安装保留所有配置）。

| 文件 | SHA-256 |
| :--- | :--- |
| `Gemini-v5.5.apk` | `655909cf72f0a2f9d693ac152902596a040560be16b10d908d8e6d7be0137c97` |
| 官方 `mihomo v1.19.35` 核心（`libmihomo.so`） | `e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79` |

> **English Summary:** v5.5 adds HTTPS subscription URL import (Clash YAML + Base64 `vmess`/`vless`/`trojan`/`ss`/`hy2`), silent background Gemini WebView pre-warming while typing in the Quick-Ask widget, custom `@MCP` connector names with a full setup guide (`docs/MCP_GUIDE.md`), a redesigned Material 3 grouped Settings UI, clean 2-item launcher shortcuts (Settings & New Chat only), and direct GitHub release update checks. No GMS or paid Google plan required — sign in with any free Google account and use official unmodified Gemini out of the box.
