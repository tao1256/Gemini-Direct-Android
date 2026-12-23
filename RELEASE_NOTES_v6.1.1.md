## Gemini Direct v6.1.1 — 精简设置与零悬浮窗权限

### 本次更新内容
- **移除旧版「自动联动 Clash Meta」与悬浮窗权限**：
  - 随着内置官方 `mihomo` 核心已完整覆盖订阅导入、节点测速切换与 7 天自动更新，本次从设置页移除了旧版「自动联动 Clash Meta」开关及「多任务划掉自动关 Clash」权限入口；
  - 彻底删除 `AndroidManifest.xml` 中的高敏感 **`SYSTEM_ALERT_WINDOW`（悬浮窗）权限**、`ClashTaskGuardService` 与 Clash Meta 包查询声明，权限清单更极简安全；
  - 保留底层轻量 `isVpnActive()` 系统 VPN 检测：如果你手动开启了外部 Clash / v2rayNG / Nekobox 等系统 VPN，内置核心仍会自动礼让不冲突。

---

### 安装与校验
- 直接在 App 内 **`设置 → 检查更新`** 一键升级，或手动下载下方 **`Gemini-v6.1.1.apk`** 覆盖安装（登录态与代理配置完整保留）。

| 文件名 | SHA-256 |
| :--- | :--- |
| `Gemini-v6.1.1.apk` | `298d207c8c100ad6b49ae0d224050302dabc66a6cda150a37b6d88a59f025546` |
