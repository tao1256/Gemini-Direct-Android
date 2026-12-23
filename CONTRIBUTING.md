# 贡献指南 · Contributing Guide

感谢你关注并希望为 **Gemini Direct for Android** 做出贡献！无论是反馈 Bug、提出建议、完善文档还是提交代码 PR，都非常欢迎。

## 1. 提交 Issue 之前
- 请先确认已升级到 [最新 Release](https://github.com/tao1256/Gemini-Direct-Android/releases/latest)；
- 使用对应的 **Bug 反馈** 或 **功能建议** 模板，尽量写清设备型号、Android 版本、WebView 版本与复现步骤；
- **切勿**在截图或日志中暴露你的代理订阅链接、节点 IP、Google 账号邮箱或 Cookie。

## 2. 本地开发环境搭建
环境要求：JDK 17+、Android SDK 34（Build-Tools 34.0.0）。

```bash
git clone https://github.com/tao1256/Gemini-Direct-Android.git
cd Gemini-Direct-Android

# 下载并 SHA-256 校验官方 MetaCubeX/mihomo ARM64 核心
bash scripts/fetch-mihomo.sh
# Windows:
# powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1

# 编译 Debug APK
./gradlew assembleDebug
```

## 3. 提交 Pull Request 规范
- 保持单次 PR 职责单一、改动最小化，避免混入无关格式化修改；
- **安全与隐私红线（必须通过）**：
  - 严禁提交 `.apk`、`.so`、`.yaml`/`.yml`（`.github/` 下的工作流与模板除外）、`.keystore`/`.jks` 或任何测试节点/密钥；
  - 涉及 WebView / JS 桥接 / Intent / 外部 URI / 本地代理控制面的改动，必须维持既有最小权限与白名单隔离；
  - 新增权限需在 PR 说明充分理由（本项目坚持零 GMS、零 VPN 槽位、零悬浮窗权限）；
- 提交前请至少完成本地 `./gradlew assembleDebug` 编译通过并在真机或模拟器验证核心路径。
