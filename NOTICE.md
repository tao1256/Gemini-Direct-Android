# Derivative Work & Third-Party Notices

This repository (**Gemini Direct for Android**, Copyright (c) 2026 tao1256) is a modified derivative of **[Webmini](https://github.com/MrHuaweiFan/webmini)** (Copyright (c) 2024 Webmini), distributed under the [MIT License](LICENSE).

## Major Modifications (v5.x–v6.x, 2026)
- Embedded MetaCubeX/mihomo core integration with process-scoped AndroidX `ProxyController` routing (zero VPN slot);
- Authenticated loopback node switcher, concurrent latency tester, and 7-day background subscription auto-refresh;
- Zero-latency home-screen widget prewarming with fail-closed background pre-upload & instant cancel on edit/delete;
- Smart HD compression for images (2560px), videos (Jetpack Media3 720p HEVC/H.264), and OOXML Office embedded images;
- One-tap `@MCP` PC connector, multi-file system share (`ACTION_SEND_MULTIPLE`), and in-app SHA-256 + signing-certificate verified self-updater with notification progress;
- Full security hardening, zero-overlay-permission cleanup, and OLED / zero-standby-drain optimizations.

## Third-Party Components
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)** — Licensed under **GPL-3.0**. The official unmodified ARM64 binary is NOT stored in this repository; it is downloaded and SHA-256 verified at build time by `scripts/fetch-mihomo.sh` / `scripts/fetch-mihomo.ps1`.
- **[AndroidX](https://developer.android.com/jetpack/androidx)**, **[AndroidX Media3](https://github.com/androidx/media)**, **[Material Components for Android](https://github.com/material-components/material-components-android)** — Licensed under **Apache-2.0**.
