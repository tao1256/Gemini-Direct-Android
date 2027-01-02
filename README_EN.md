<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" alt="Gemini Direct Logo">

# Gemini Direct for Android

**No Manual Proxy Toggling · Direct Official Web (No 3rd-Party Relay) · No GMS Required · Zero-Latency Home-Screen Widget**

<p>
  <a href="README.md">简体中文</a> | <strong>English</strong>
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

**[📥 Download Latest APK (v6.2.3)](https://github.com/tao1256/Gemini-Direct-Android/releases/latest)** · **[✨ Key Features](#-key-features)** · **[⚡ 3-Step Quick Start](#-3-step-quick-start)** · **[💻 Mobile-to-PC MCP](docs/MCP_GUIDE.md)** · **[🛡️ Security](#-security--privacy)** · **[📋 Changelog](CHANGELOG.md)**

<br>

<img src="docs/media/hero-preview.gif" width="760" alt="Gemini Direct Feature Preview">

</div>

---

> [!IMPORTANT]
> ### Why Gemini Direct?
> 1. **Zero Manual Proxy Toggling**: Import your proxy subscription once and tap to chat forever — the embedded official `mihomo` core starts in **~55 ms**, uses **zero Android VPN slots**, leaves **no status-bar VPN icon**, never affects other apps, and stops cleanly on exit.
> 2. **Direct Official Web (No 3rd-Party Relay)**: Connects directly to official `gemini.google.com` with **zero third-party API relays or protocol modifications**, greatly reducing the risk-control flags common to unofficial clients; **zero GMS required** (works on Huawei / HarmonyOS / de-Googled Android); free Google accounts work out of the box and Pro / Ultra plans unlock flagship models automatically.

---

## ✨ Key Features

| | Feature | What You Get |
| :---: | :--- | :--- |
| ⚡ | **Zero-Latency Home-Screen Widget** | Tap the widget to type, shoot photos/videos, or attach files while the app silently warms up the proxy core and Gemini page in the background — hitting Send delivers almost instantaneously, and dismissing reclaims everything after 10 s with zero standby drain. |
| 🎛️ | **Widget `Chat / Task` & Live Model / Thinking Switcher** | Zero-hardcoding live DOM catalog sync across Free / Pro / Ultra accounts (greyed-out `🔒` lock badges for unavailable tiers); switch between **Chat / Task**, models, and thinking levels silently offscreen (~100–200 ms, zero menu flash) before sending. |
| 🎥 | **Photo & Video Capture, Preview & Background Pre-Upload** | 4-pill attachment bar (`Camera \| Video \| Gallery \| File`, plus long-press `Camera`/`Retake` for video); both photos and videos compress & pre-upload in dual background threads while you type; tap thumbnails to crop/annotate images or **play videos full-screen**, with instant undo on `×` and zero rotation loss. |
| 🚀 | **Configure Once, Zero VPN Slot** | Supports **HTTPS subscriptions (Clash YAML / Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2`; the URI converter is feature-frozen)** and local YAML (auto-migrating `v5.4–v5.8` legacy configs); process-scoped `ProxyController` routing automatically yields whenever you manually enable an external system VPN. |
| 🧭 | **Node Switcher, Latency Test & 7-Day Auto-Refresh** | Built-in **Nodes & Latency Test** dialog in Settings: concurrent latency badges, one-tap switch between **Auto Tiered Routing** (Residential → Non-HK/MO → `HKMO-AI` hot backup → Metered) and **Manual Pinning**, plus optional **7-day silent subscription refresh**. |
| 🎬 | **Smart HD Media Compression** | **Images**: `>450 KB` → crisp 2560px (1440px tall-screenshot guard, 32-bit color, ~10× faster);<br>**Videos**: `>4 MB` → Jetpack Media3 hardware **720p @ 15fps @ 1.2 Mbps** HEVC/H.264 (+ HDR→SDR, 90%–95%+ smaller + background pre-upload);<br>**Office**: `>3 MB` `.pptx`/`.docx`/`.xlsx` → compresses embedded media only (**100% lossless text, formulas, charts & layout**). |
| 💻 | **One-Tap `@MCP` PC Control** | Set your Gemini web MCP connector name in Settings and tap 💻 in the composer or widget to attach `@ConnectorName` in one tap; includes an optional **Auto-Confirm MCP Tool Permissions** toggle (off by default, strictly scoped to your configured connector name with 6-layer anti-misclick isolation) and a [Setup Guide](docs/MCP_GUIDE.md). |
| 📤 | **Multi-File System Share** | Full `ACTION_SEND_MULTIPLE` support: share up to **10** images, videos, PDFs, or Office files directly from Gallery / Files into Gemini with automatic batch compression. |
| 🔄 | **In-App Proxy Updates with Notification Progress** | Update directly from Settings over the embedded proxy with a **live notification progress bar + Cancel action**, proxy kept alive until finished, and strict **SHA-256 + signing certificate verification**. |
| 🔋 | **Minimal Permissions & Zero Standby Drain** | **No GMS, no VPN slot, no overlay permission** (`SYSTEM_ALERT_WINDOW` removed in `v6.1.1`); 2 s JS freeze + 90 s idle core shutdown. |

---

## 🏗️ Architecture

```mermaid
flowchart LR
    A["📱 Home Widget / System Share / App"] --> B["⚡ Silent Pre-Warm · Model Pre-Switch · Pre-Upload\n(Dual-Thread Photo/Video · Instant Fail-Closed Cancel)"]
    A --> C["🗜️ Local Smart Compression\nImage 2560px · Video 720p · Office Media"]
    B --> D["🌐 Chromium WebView\n(Process-level ProxyController · 0 VPN Slot)"]
    C --> B
    D -->|"Allowlisted Domains Only\n127.0.0.1 Ephemeral Port"| E["🛡️ Embedded mihomo Core\n(55ms Start · Bearer Auth · MATCH,REJECT)"]
    E -->|"GEMINI-SELECT\nAuto Tiered / Manual Pin"| F["✨ Official gemini.google.com\n(Direct Official Web · @MCP)"]
```

---

## ⚡ 3-Step Quick Start

1. **Install APK**: Download `Gemini-v6.2.2.apk` from [Latest Releases](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) (Android 5.0+, ARM64 devices auto-enable the embedded core).
2. **Import Subscription Once**: Long-press the app icon → **Gemini Settings** → **Network & Embedded Proxy** → paste your `https://` subscription URL or pick a local Clash YAML. Use **Nodes & Latency Test** anytime to benchmark or pin a node.
   > **Subscription support boundary**: Prefer the provider's standard **Clash / Mihomo YAML** subscription URL or a local YAML file. The built-in Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2` URI-list converter is **feature-frozen** (crash/security fixes only; no new protocols or non-standard parameters). For other protocols (e.g. `tuic`, `anytls`, `wireguard`, `socks5`), convert to Clash/Mihomo YAML with subconverter first.
3. **Chat & Add Widget**: Sign in with your Google account, add the **Gemini Quick-Ask Bar** widget to your home screen, and stay up to date via **Settings → Check for Updates**.

---

## 🛡️ Security & Privacy

See [SECURITY.md](SECURITY.md) for our vulnerability disclosure policy and full threat model:

- **Zero Built-in Nodes / Credentials**: Public source and APKs ship zero proxy servers or secrets.
- **No-Backup Private Storage**: Imported configs live exclusively in `noBackupFilesDir/embedded_proxy/` (`0600`, `allowBackup="false"`).
- **Authenticated Loopback Control Plane**: `mihomo` binds strictly to `127.0.0.1` ephemeral ports (`allow-lan: false`), protects its REST API with a per-launch 64-char `SecureRandom` Bearer secret, and enforces a strict domain allowlist + `MATCH,REJECT`.
- **Anti-SSRF & DNS Rebinding**: HTTPS-only subscription fetching with pre-connect full IP validation (private/loopback/CGNAT/RFC IPv4 & IPv6 reserved ranges blocked) while preserving TLS SNI and bounded 20 s/30 s connect/read deadlines.
- **Scoped MCP Auto-Confirm (Off by Default)**: Header-only owner matching (parameter previews isolated), visible deny-button & container boundary guards, and third-party/generic/short-name blocking; turns off immediately when toggled off.
- **Hardened External Share & Dual APK Verification**: External shares accept `content://` only (rejecting `file://` and own-UID providers, capped at 10 files / 250 MB); updates require matching GitHub SHA-256 + APK signing certificate + package name.

---

## 🛠️ Build from Source

<details>
<summary>Expand build commands (JDK 17+ / Android SDK 34)</summary>

```bash
git clone https://github.com/tao1256/Gemini-Direct-Android.git
cd Gemini-Direct-Android

bash scripts/fetch-mihomo.sh
# Windows: powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1

./gradlew assembleDebug
```

See [BUILD.md](BUILD.md) and [CONTRIBUTING.md](CONTRIBUTING.md).

</details>

---

## 🙏 Credits & License

- **[Webmini](https://github.com/MrHuaweiFan/webmini)** & **[WebGPT](https://github.com/MrHuaweiFan/WebGPT)** (MIT) — WebView container foundation.
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)** (GPL-3.0) — Unmodified official core downloaded & verified at build time.
- **[AndroidX Media3](https://github.com/androidx/media)** (Apache-2.0) — Hardware 720p video compression.
- Licensed under **[MIT License](LICENSE)** (see [NOTICE.md](NOTICE.md) for derivative & third-party notices).

---

<div align="center">

### ⭐ Found this useful? Give it a Star!

<a href="https://star-history.com/#tao1256/Gemini-Direct-Android&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=tao1256/Gemini-Direct-Android&type=Date" width="520" />
  </picture>
</a>

<br><br>
<sub>Disclaimer: Independent unofficial open-source client not affiliated with Google LLC. Loads official public <code>gemini.google.com</code> inside WebView. No proxy services are provided; use only legally obtained network credentials.</sub>

</div>
