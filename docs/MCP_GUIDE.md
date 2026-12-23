# 手机端 Gemini 连接电脑 MCP 保姆级指南 · MCP Connection Guide

> **English Summary:** This guide explains how to connect your computer's local MCP (Model Context Protocol) server to official web Gemini (`gemini.google.com`) and mount it with one tap from the laptop icon in **Gemini Direct Android** (using any custom name such as `我的电脑` or `助手`).

---

## 一、这是什么？能做什么？

给网页版 Gemini 接上自己电脑的 **MCP（Model Context Protocol）** 连接器后，你在手机上只需**点一下输入框左上角（或桌面小组件）的电脑图标 💻**，就会自动挂载 `@你的MCP名称`，让官方 Gemini 远程帮你：

- 检索和读取电脑指定工作目录中的文档、笔记与代码
- 在你确认授权后，把整理好的结果直接写回电脑目录
- 调用你自己在电脑上开发的本地工具（如日程、数据库查询、构建脚本等）

整个过程直接通过**官方 Gemini 网页端**执行，无魔改、不经第三方中转，每次执行敏感工具调用前都会弹出官方「允许 / 拒绝」授权卡片（切后台 30 秒内本 App 还会发本地通知提醒你回来点授权）。

---

## 二、四步完成配置

### 第 1 步：在电脑上运行本地 MCP Server

你可以任选一种支持 **Streamable HTTP / SSE** 协议的本地 MCP Server，例如：
- 官方文件系统示例或社区 HTTP MCP Server（只暴露你需要让 Gemini 访问的特定工作目录，**不要暴露整个系统盘**）；
- 确认它在本地端口启动成功，例如 `http://127.0.0.1:18765/mcp`。

### 第 2 步：给本地 MCP 提供公网 HTTPS 入口

由于官方 Gemini 云端需要访问公网 HTTPS 端点，可使用任意主流安全隧道将其映射到公网 HTTPS：

- **Cloudflare Tunnel（`cloudflared`，免费且稳定）**：
  ```bash
  cloudflared tunnel --url http://127.0.0.1:18765
  ```
  或绑定你自己的固定域名，免去每次重启更换 URL。
- **Tailscale Funnel** / **自有带 HTTPS 证书的反向代理（Nginx / Caddy）** 同样适用。

> 🔐 **安全建议**：强烈建议给远程 MCP 服务配置访问鉴权（如 Bearer Token / OAuth / 路径密钥），并仅开放白名单工作目录。

### 第 3 步：在网页版 Gemini 添加 MCP 连接器并命名

1. 在电脑浏览器或本 App 中登录官方 [gemini.google.com](https://gemini.google.com)；
2. 打开 Gemini 设置中的 **扩展 / 连接器 / MCP（Connectors）** 管理页；
3. 点击新增自定义 MCP 连接器，填入第 2 步生成的 **HTTPS MCP 地址**；
4. 给连接器起一个简短好记的名称，例如 **`我的电脑`** 或 **`助手`**，保存并测试连通。

### 第 4 步：在 Gemini Direct App 设置同名挂载

1. 长按手机桌面 Gemini 图标 → 点 **「Gemini 设置」**；
2. 找到 **「MCP 远程连接电脑」** 卡片：
   - 确保 **「一键挂载 MCP 电脑图标」** 开关处于开启状态；
   - 点击 **「修改名称」**，填入与第 3 步完全一致的名称（例如填 `助手`，无需手打 `@`，留空则默认 `我的电脑`）；
3. 返回主页即可生效（无需重启）：
   - 点击输入框左上角 **电脑图标 💻**，自动挂载 **`@助手`**（再点一次可一键取消挂载）；
   - 在**桌面极速提问小组件**里点电脑图标，也会自动提示 `将自动挂载 @助手` 并一键发给 Gemini！

---

## 三、常见问题排查（FAQ）

| 问题 | 排查与解决方法 |
| --- | --- |
| 点电脑图标输入了 `@名称`，但没自动选中官方标签 | 确认设置页填的 MCP 名称与网页版 Gemini 连接器列表里的名称**完全一致**（区分大小写、不含多余空格）；且该账号在 Gemini 设置里已启用该连接器。 |
| 手机在后台时不知道弹出工具授权了 | 在 App 设置 → **「快捷与效率」** 中开启 **「后台完成与授权提醒」**，切后台 30 秒内弹出授权或回复完成都会发本地通知提醒。 |
| 电脑本地服务正常，但 Gemini 提示连接失败 | 确认隧道进程（如 `cloudflared`）处于运行状态、HTTPS 证书有效、且本地 MCP Server 未被防火墙拦截。 |

---

## 四、安全红线提醒

1. **最小权限原则**：仅向 MCP 暴露专门的协作目录，**切勿暴露系统盘（`C:\`）、浏览器配置目录、SSH 私钥、Wallet 或任何密码文件**；
2. **必须人工把关写操作**：涉及删除、覆盖或执行命令的工具，务必保留 Gemini 的人工授权确认，切勿无脑放行；
3. **不公开隧道地址**：你的公网 MCP URL 相当于电脑大门钥匙，切勿发到公开群聊或开源仓库中。
