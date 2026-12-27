# 安全政策 · Security Policy

## 支持的版本 · Supported Versions

我们只为最新的正式发行版提供安全更新与漏洞修复：

| 版本 | 是否提供安全支持 |
| :--- | :---: |
| `v6.2.x`（最新） | ✅ 支持 |
| `v6.1.x` | ⚠️ 建议通过应用内更新升至最新 |
| `< v6.1` | ❌ 不再维护 |

## 安全架构红线
本项目在设计上遵循以下安全边界：
- **零内置节点与零凭据**：仓库源码与官方 Release APK 不包含任何代理节点、账号、密码或隐藏中转服务；
- **私有存储隔离**：用户导入的代理配置仅存于 `noBackupFilesDir/embedded_proxy/`（`0600`、`allowBackup="false"`）；
- **回环控制面鉴权隔离**：内置 `mihomo` 控制端口仅绑定 `127.0.0.1` 随机端口并强制每次启动随机 64 位 Bearer `secret`；代理路由以域名白名单 + `MATCH,REJECT` 兜底；
- **反 SSRF 与 DNS 重绑定**：订阅拉取仅限 `https://`，预解析全量 IP 并拦截私有/回环/CGNAT/RFC IPv4 & IPv6 保留网段，在直连校验 IP 的同时完整保留 TLS SNI 主机名校验与 20 s/30 s 全局超时；
- **可选 MCP 自动授权 6 重防误点隔离**：默认关闭；开启后仅匹配当前自定义 `@MCP` 同名卡片标题区（隔绝参数预览区），拦截第三方应用、通用词及普通弹窗，关闭开关即刻彻底停用；
- **更新包双校验**：应用内自更新强校验 GitHub Release SHA-256 摘要、包名以及与当前应用一致的签名证书 SHA-256；
- **外部共享沙盒防线**：`ShareRelayActivity` 与 `ShareHandler` 强制外部输入仅限 `content://`，拒绝 `file://` 与同 UID Provider，并限制单文件拷贝体积。

## 如何报告安全漏洞 · Reporting a Vulnerability
如果你发现了潜在的安全隐患（例如跨源绕过、Intent/URI 越权、本地代理控制面暴露、SSRF 等）：
1. **请勿在公开 Issue 中直接披露可被利用的细节**；
2. 请优先通过 GitHub 仓库的 **Security → Advisories → Report a vulnerability**（私密安全通告）提交报告，说明影响版本、触发路径与复现步骤；
3. 我们会在确认后尽快评估并在下一个版本中发布修复，同时在更新日志中致谢报告者（除非你希望保持匿名）。
