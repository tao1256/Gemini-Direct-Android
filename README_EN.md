<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" alt="Gemini Direct Logo">

# Gemini Direct for Android

**No GMS · Zero VPN Slot · 55ms Built-in Mihomo · Zero-Latency Widget Pre-Upload · Official Unmodified `gemini.google.com`**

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
    <img src="https://img.shields.io/badge/License-MIT-6366F1?style=for-the-badge" alt="MIT License">
  </a>
</p>

<p>
  <img src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 5.0+">
  <img src="https://img.shields.io/badge/GMS-Not%20Required-10B981" alt="No GMS">
  <img src="https://img.shields.io/badge/Zero%20VPN%20Slot-ProxyController-0EA5E9" alt="Zero VPN">
  <img src="https://img.shields.io/badge/Core-mihomo%20v1.19.35-111827" alt="Mihomo">
  <img src="https://img.shields.io/badge/Video-Media3%201080p-8B5CF6" alt="Media3 1080p">
  <img src="https://img.shields.io/github/actions/workflow/status/tao1256/Gemini-Direct-Android/build-apk.yml?label=CI&logo=github" alt="CI Status">
</p>

**[📥 Download Latest APK (v6.1)](https://github.com/tao1256/Gemini-Direct-Android/releases/latest)** · **[⚡ 3-Step Quick Start](#-3-step-quick-start)** · **[💻 Mobile-to-PC MCP Guide](docs/MCP_GUIDE.md)** · **[🛡️ Security & Privacy](#-security--privacy)** · **[📋 Changelog](CHANGELOG.md)**

</div>

---

> [!TIP]
> **Official unmodified `gemini.google.com` (zero account ban risk) · Works without Google Mobile Services (Huawei / HarmonyOS / de-Googled Android ready) · Free Google accounts work out of the box (Pro / Ultra subscriptions unlock flagship models automatically) · Import your proxy subscription once and chat directly without toggling a system VPN.**

## ✨ Key Features

| Module | Highlights |
| :--- | :--- |
| 🚀 **Zero-VPN Embedded Proxy** | Ships with the official `mihomo` core (**~55 ms cold start**) bound exclusively to WebView via AndroidX `ProxyController` — **zero Android VPN slot used, no status-bar VPN icon, zero impact on other apps**. Supports **HTTPS subscriptions (Clash YAML / Base64 / node URIs)** and local YAML import, with zero background drain after swipe-kill. |
| 🎛️ **Node Switcher, Latency Test & Auto-Refresh (v6.1)** | Built-in **Nodes & Latency Test** dialog in Settings: test all nodes concurrently with real-time latency badges, switch between **Auto Tiered Routing** and **Manual Node Pinning** in one tap, and enable **7-day silent subscription auto-refresh** (keeps existing config untouched on failure). |
| ⚡ **Zero-Latency Widget Chat** | Tap the home-screen widget to type or attach photos while the app silently warms up the proxy core and Gemini page in the background — sending delivers almost instantaneously, and dismissing auto-reclaims resources after 10 s. |
| 🖼️ **Background Pre-Upload + Instant Undo** | Photos picked/captured in the widget are compressed and pre-uploaded to Gemini while you type; tapping a thumbnail to crop/annotate or hitting `×` immediately aborts the upload and removes the stale image so an unedited photo is never sent by mistake. |
| 📤 **System Multi-Image / Multi-File Share (v6.1)** | Supports Android `ACTION_SEND_MULTIPLE`: select up to 10 photos, videos, PDFs, or Office docs from Gallery / Files and share directly to **Send to Gemini** with automatic smart compression and batch injection. |
| 🎬 **Smart HD Media Compression** | **Images**: `>450 KB` compressed to sharp 2560px (long-screenshot protection, 32-bit color);<br>**Videos**: `>12 MB` hardware-transcoded via Jetpack Media3 to crisp **1080p** HEVC/H.264 (with HDR→SDR & 80%–90%+ size reduction);<br>**Office**: `>3 MB` `.pptx`/`.docx`/`.xlsx` compresses embedded images only — **100% lossless for text, formulas, charts, and layout**. |
| 💻 **One-Tap `@MCP` PC Control** | Configure your custom Gemini web MCP connector name in Settings and tap the 💻 icon in the composer or widget to attach `@ConnectorName` in one tap. Full guide: [MCP Setup Guide](docs/MCP_GUIDE.md). |
| 🔄 **In-App Proxy Updates with Notification Progress (v6.1)** | Check and download GitHub releases directly through the embedded proxy with a **live notification progress bar + Cancel action**, strict **SHA-256 + signing certificate verification**, and seamless in-place upgrade. |

---

## 🏗️ Architecture

```mermaid
flowchart LR
    A["📱 Home Widget / System Share / App"] --> B["⚡ Silent Pre-Warm & Pre-Upload"]
    A --> C["🗜️ Local Smart Compression\nImage 2560px · Video 1080p · Office Media"]
    B --> D["🌐 Chromium WebView\n(Process-level ProxyController · 0 VPN Slot)"]
    C --> B
    D -->|"Allowlisted Domains Only\n127.0.0.1 Ephemeral Port"| E["🛡️ Embedded mihomo Core\n(55ms Start · Bearer Auth · MATCH,REJECT)"]
    E -->|"GEMINI-SELECT\nAuto Tiered / Manual Pin"| F["✨ Official gemini.google.com\n(Unmodified · @MCP Ready)"]
```

---

## ⚡ 3-Step Quick Start

### Step 1 · Install APK
Download `Gemini-v6.1.apk` from [Latest Releases](https://github.com/tao1256/Gemini-Direct-Android/releases/latest) and install directly (Android 5.0+, ARM64 devices automatically enable the embedded core).

### Step 2 · Import Your Proxy Subscription Once
1. Long-press the **Gemini** app icon → tap **Gemini Settings**;
2. In **Network & Embedded Proxy**, choose either:
   - **Import from Subscription URL**: paste your `https://` subscription link (supports Clash YAML and Base64 / `vmess` / `vless` / `trojan` / `ss` / `hy2` URIs), with optional **7-day silent auto-refresh**;
   - **Import YAML File**: pick a local Clash YAML file;
3. Tap **Nodes & Latency Test** anytime to inspect latencies or pin a specific node; otherwise automatic 4-tier routing (Residential → Non-HK/MO Primary → `HKMO-AI` Hot Backup → Metered Backup) handles failover automatically.

### Step 3 · Chat, Add Widget & Stay Updated
- Return to the main screen and sign in with your Google account;
- Add the **Gemini Quick-Ask Bar** widget to your home screen for zero-latency chat, multi-file pre-upload, crop/doodle, and one-tap `@MCP`;
- Update effortlessly via **Settings → Check for Updates** with live notification progress and automatic signature verification.

---

## 🛡️ Security & Privacy

| Defense | Implementation |
| :--- | :--- |
| **Zero Built-in Nodes or Credentials** | Public source code and release APKs contain **no proxy nodes, accounts, or secrets** — only user-imported configs are processed locally. |
| **Private No-Backup Storage** | Proxy configs live solely in `noBackupFilesDir/embedded_proxy/` (`0600`, `allowBackup="false"`, excluded from FileProvider). |
| **Loopback-Only Isolation & Bearer Auth** | Embedded `mihomo` binds only to `127.0.0.1` ephemeral ports (`allow-lan: false`), enforces a strict Google/Gemini/GitHub domain allowlist (`MATCH,REJECT`), and protects its local REST controller with a per-launch `SecureRandom` 64-char hex Bearer secret (`network_security_config` permits cleartext strictly for `127.0.0.1` / `localhost`). |
| **Anti-SSRF & DNS Rebinding** | Subscription fetching enforces HTTPS only, blocks loopback/RFC1918/CGNAT/IPv6-mapped ranges on every redirect hop, and re-validates peer IPs before TLS handshake. |
| **External Share URI Allowlist** | Both `ACTION_SEND` and `ACTION_SEND_MULTIPLE` enforce `content://`-only URIs, reject own-UID / own-FileProvider URIs, and cap external shares at 10 files (250 MB/file). |
| **Dual APK Integrity Verification** | In-app updates verify GitHub API **SHA-256 + matching APK signing certificate + package name** and prefer the system installer. |

---

## 🛠️ Build from Source

<details>
<summary>Expand build commands (JDK 17+ / Android SDK 34)</summary>

```bash
git clone https://github.com/tao1256/Gemini-Direct-Android.git
cd Gemini-Direct-Android

# 1. Fetch & SHA-256 verify official MetaCubeX/mihomo v1.19.35 ARM64 core
bash scripts/fetch-mihomo.sh
# Windows:
# powershell -ExecutionPolicy Bypass -File scripts/fetch-mihomo.ps1

# 2. Build Debug APK
./gradlew assembleDebug
```

See [BUILD.md](BUILD.md) for signed release builds.

</details>

---

## 🙏 Credits & License

- **[Webmini](https://github.com/MrHuaweiFan/webmini)** & **[WebGPT](https://github.com/MrHuaweiFan/WebGPT)** (MIT) — WebView container foundation.
- **[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)** (GPL-3.0) — Unmodified official core downloaded and verified at build time.
- **[AndroidX Media3](https://github.com/androidx/media)** (Apache-2.0) — Hardware-accelerated 1080p video compression.
- Licensed under the **[MIT License](LICENSE)**.

---

<div align="center">
<sub>Disclaimer: Independent unofficial open-source client not affiliated with Google LLC. Loads the official public <code>gemini.google.com</code> web app inside WebView. No proxy nodes or network services are provided; use only legally obtained network credentials in compliance with local laws.</sub>
</div>
