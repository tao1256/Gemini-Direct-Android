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

### MetaCubeX/mihomo — GNU General Public License v3.0 (GPL-3.0)

- **Component**: [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo), the embedded proxy core.
- **License**: GNU General Public License v3.0 (**GPL-3.0**).
- **Unmodified official binary bundled in the current release**: **`v1.19.35`** (`arm64-v8a`, `libmihomo.so`). It is the unmodified official release binary, downloaded and SHA-256 verified at build time by `scripts/fetch-mihomo.sh` / `scripts/fetch-mihomo.ps1`; the binary itself is intentionally not stored in this repository.
- **Full license text**:
  - in this repository: [THIRD_PARTY_LICENSES/GPL-3.0.txt](THIRD_PARTY_LICENSES/GPL-3.0.txt);
  - inside every distributed APK: `assets/licenses/GPL-3.0.txt`.
- **Corresponding source code (GPL-3.0, Section 6)**:
  - exact upstream tag: <https://github.com/MetaCubeX/mihomo/tree/v1.19.35>
  - official source archive: <https://github.com/MetaCubeX/mihomo/archive/refs/tags/v1.19.35.tar.gz>
  - If either upstream archive is unavailable, users may obtain the complete corresponding source code for this exact version by opening an issue in this repository, and it will be provided.
- **Aggregation boundary**: this application launches the unmodified `libmihomo.so` as an independent child process (`ProcessBuilder`) and communicates with it only through local loopback (`127.0.0.1`) HTTP/proxy ports. The GPL-3.0 binary is therefore distributed as an **Aggregate** (as defined by GPL-3.0) together with this application's MIT-licensed source code, and does not link to, or form a derivative work of, that MIT source code.

### Other Components
- **[AndroidX](https://developer.android.com/jetpack/androidx)**, **[AndroidX Media3](https://github.com/androidx/media)**, **[Material Components for Android](https://github.com/material-components/material-components-android)** — Licensed under **Apache-2.0**.
