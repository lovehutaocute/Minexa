<div align="center">

<img src="docs/assets/app-icon.png" alt="Minexa App Icon" width="112" />

# Minexa

**Run full Minecraft servers in your Android pocket — Java & official Bedrock (BDS), no root required.**

<sub>Formerly MineServe Mobile · Current release <b>v1.6.1 (versionCode 72)</b> · AI Runtime <b>v1.4.9</b></sub>

<p>
  <a href="https://github.com/lovehutaocute/Minexa/releases"><img src="https://img.shields.io/badge/release-v1.6.1-5cc94c?style=flat-square&logo=github" alt="Release v1.6.1" /></a>
  <img src="https://img.shields.io/badge/Android-8.0--16%20(API%2036)-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0-16" />
  <img src="https://img.shields.io/badge/ABI-arm64--v8a%20%7C%2016KB-2f6feb?style=flat-square" alt="ABI arm64-v8a" />
  <img src="https://img.shields.io/badge/AI%20Runtime-v1.4.9-6f42c1?style=flat-square" alt="AI Runtime v1.4.9" />
  <img src="https://img.shields.io/badge/MCP-95%20Tools-0e8a16?style=flat-square" alt="95 MCP Tools" />
  <img src="https://img.shields.io/badge/Locales-5%20(incl.%20DE)-1d76db?style=flat-square" alt="5 Locales" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square" alt="GPL-3.0" /></a>
</p>

<p>
  <a href="./README.zh-CN.md">简体中文</a> ·
  <a href="https://minexa.xn--fjqu03a.top/en/">Website</a> ·
  <a href="https://manual.xn--fjqu03a.top">Chinese Manual</a> ·
  <a href="https://minexa-blog.pages.dev">Encyclopedia</a> ·
  <a href="./ARCHITECTURE.md">Architecture</a> ·
  <a href="./CHANGELOG.md">Changelog</a> ·
  <a href="https://github.com/lovehutaocute/Minexa/releases">Download APK</a>
</p>

</div>

---

Minexa is a native Android app (`targetSdk 36` / Android 16, `arm64-v8a`, 16 KB page-aligned) that runs Minecraft **Java and Bedrock** servers directly on your phone without root:

- **Java Edition**: launches host-native runtimes (pure-Kotlin APT JDKs), PRoot Linux containers (`libproot.so`), or Pojav / FCL native JREs via `liblaunch.so` (**Java 8–25**).
- **Bedrock Edition**: supports PowerNukkitX, PocketMine-MP (`libphploader.so`), Allay, and **Mojang's official Bedrock Dedicated Server (BDS)** via PRoot Ubuntu + `box64` translation.
- **Modern Ops**: OTA-upgradable **AI Agent runtime (v1.4.9)**, a **95-tool MCP server**, a Canvas-rendered PTY terminal, tunneling (including **Playit.gg**), and low-power standby auto-wake.

---

## 🎬 Video Showcase

<table>
  <tr>
    <th width="50%">🚀 Feature Walkthrough (Self-made Preview)</th>
    <th width="50%">📺 Full Demo Video on Bilibili (01:34)</th>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/assets/minexa-demo.mp4">
        <img src="docs/assets/minexa-demo.gif" alt="Minexa v1.6.1 feature showcase animation" width="100%" />
      </a>
      <br />
      <sub><a href="docs/assets/minexa-demo.mp4">▶ Play HD MP4 (1280×720 · 30fps · 1.15 MB)</a></sub>
    </td>
    <td align="center">
      <a href="https://www.bilibili.com/video/BV1ZK15zeEMF">
        <img src="docs/assets/bilibili-cover.jpg" alt="Minexa Bilibili demo video cover" width="100%" />
      </a>
      <br />
      <sub><a href="https://www.bilibili.com/video/BV1ZK15zeEMF">▶ Watch on Bilibili (BV1ZK15zeEMF, Chinese)</a> · <a href="https://b23.tv/2AJGc2n">b23.tv</a></sub>
    </td>
  </tr>
</table>

---

## 📸 Screenshots (v1.6.1)

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-dashboard.jpg" alt="Dashboard and startup progress" width="100%" /><br />
      <sub><b>Dashboard</b><br />TPS / CPU / RAM / Startup</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-ai-agent.jpg" alt="AI Agent" width="100%" /><br />
      <sub><b>AI Agent</b><br />Autonomous Ops / Quick Cards</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-download.jpg" alt="Core download" width="100%" /><br />
      <sub><b>Core Download</b><br />18 Core Options / Verify</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-server.jpg" alt="Server manager" width="100%" /><br />
      <sub><b>Server Manager</b><br />Packs / Players / Worlds / Config</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-terminal.jpg" alt="Terminal and console" width="100%" /><br />
      <sub><b>Canvas PTY Terminal</b><br />Multi-tabs / Keybar / Logs</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-files.jpg" alt="File manager" width="100%" /><br />
      <sub><b>File Manager</b><br />Shared Storage / Annotated</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-settings.jpg" alt="Settings" width="100%" /><br />
      <sub><b>Settings &amp; Mirrors</b><br />Gitee-first / Speed Probe</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-more.jpg" alt="More tools" width="100%" /><br />
      <sub><b>More Tools</b><br />11 Hubs / Widgets / Themes</sub>
    </td>
  </tr>
</table>

---

## ✨ Key Features

| Area | Highlights |
|---|---|
| **No Root · 16 KB Aligned** | No bundled Termux bootstrap tarball or prebuilt `.so` bloat. Pure-Kotlin APT (`TermuxAptClient` / `DebArchiveExtractor`) fetches and extracts `.deb` packages, launched via NDK binaries in `nativeLibraryDir` (`liblaunch.so`, `libmksh.so`, `libproot.so`, `libphploader.so`) for Android 16 W^X compliance. |
| **Java 8–25 + PHP + BDS** | Three Java sources (native APT / Pojav JRE / PRoot Ubuntu) coexist without ever silently overriding your pick. PocketMine-MP runs through the userspace ELF loader `libphploader.so`. Official BDS translates via PRoot + `box64` (assets externalized since 1.6.0 with SHA-256 & ELF checks). |
| **AI Agent Assistant** | Dynamically loaded `ai-agent-runtime` (**v1.4.9 / versionCode 17**, zero main-APK bloat) with multi-model presets, fused web search, context compaction, `ToolLoopGuard` loop breaker, in-app orb/pill/card overlays, ambient glow, and background system overlay. |
| **Canvas PTY Terminal** | Real VT100/ANSI PTY (`libminexapty.so`) with opaque `PtyTerminalView` canvas (`TerminalLineLayout` glyph width fix for CJK/Emoji), long-press partial text selection & copy, raw PTY / line mode toggle, 23 quick commands, and multi-session tabs. |
| **95-Tool MCP + FTP** | Embedded Streamable HTTP MCP server (`127.0.0.1:8931`, Bearer auth, `Origin` rejected) with parallel Modrinth/Hangar plugin search, 4-source install, and `wait=true` start/stop/restart; built-in FTP server (default port `2121`). |
| **Tunnels & Standby Wake** | Self-hosted frp, **Playit.gg** (TCP/UDP fixed domain with secret sanitization), SakuraFrp, and ME Frp, plus independent STUN and EasyTier mesh lanes. **Low-power standby auto-wake** releases wake locks while stopped and wakes on Java SLP / Bedrock RakNet ping. |
| **Mirrors & Fast Updater** | Unified `MirrorUrlResolver` adding the **Gitee** domestic mirror; in-app updates rank mirrors by health, run concurrent 64 KB Range speed probes, and download via `MultiThreadDownloader`. |
| **Backups, Crash & Chunks** | World/full backups and pure-Kotlin Anvil `.mca` chunk pruner. Redesigned crash reports with `CrashShareFormatter`, one-tap reanalysis, dual-layer heap-tag fix (`mallopt(-204)`), and private `jvm-tmp` isolation. |
| **Themes, Widgets & i18n** | Material 3 / Jetpack Compose with bundled `furina-cloud.mctheme`; 4 redesigned home-screen widgets in 1.6.1; **5 locales** (ZH-CN, ZH-TW, EN, **German**, Persian). |

---

## 🚀 Quick Start

### 1. Get the APK

- **Download (recommended)**: grab `arm64-v8a` APK from [Releases](https://github.com/lovehutaocute/Minexa/releases).
- **Build from source**:

```powershell
git clone https://github.com/lovehutaocute/Minexa.git
cd Minexa
.\gradlew.bat :app:assembleDebug
# Output: app/build/outputs/apk/debug/
```

### 2. Five-step setup

1. **Grant storage access** ("All files access" on Android 11+).
2. **Initialize a runtime**: install a JDK under "Dependencies & environment" for Java cores, or tap "Initialize environment" in the **BDS** tab for Bedrock.
3. **Download or import**: pick a core & version on Download, or import a folder, archive, JAR, or Modrinth `.mrpack`.
4. **Accept the EULA** (Java editions only) in the generated `eula.txt`.
5. **Start & connect**: launch from the dashboard; LAN players use the displayed phone IP & port (TCP `25565` / UDP `19132`). Use a tunnel or port forwarding for public access.

### 3. Requirements & Storage

- **Device**: Android 8.0 (API 26) to Android 16 (API 36), `arm64-v8a`, 16 KB page-size aligned; 4 GB+ RAM recommended, ~380 MB extra disk for BDS.
- **Network**: required for runtime setup, core downloads, AI runtime OTA, and modpack imports. LAN play works offline afterward.
- **Shared server directory** (survives reinstalls, visible to system file managers):

```text
/storage/emulated/0/Minexa/Minecraftserver/<server-name>/
```

> Upgrading from `1.3.2` or earlier prompts a one-time verified migration from app-private storage; files are copied and verified before the old tree is removed, and a single unreadable file no longer aborts migration.

---

## 🧩 Supported Cores (18 Options)

The Download tab lists **18 core options**: the 17 downloadable cores below plus an "Unknown" placeholder for unidentified imports/restores.

<details>
<summary><b>Click to expand the full core matrix</b></summary>

<br />

| Core | Kind | Plugins | Mods | Notes |
|---|---|---|---|---|
| Paper | Java | ✅ | ❌ | High-performance plugin server (PaperMC v3 API) |
| Purpur | Java | ✅ | ❌ | Paper fork with extra toggles |
| Leaves | Java | ✅ | ❌ | Paper fork tuned for modern survival |
| Leaf | Java | ✅ | ❌ | Paper fork, Bukkit-compatible |
| Spigot | Java | ✅ | ❌ | Classic plugin server |
| CraftBukkit | Java | ✅ | ❌ | Upstream of Spigot |
| Fabric | Java | ❌ | ✅ | Lightweight mod loader |
| Forge | Java | ❌ | ✅ | Classic mod loader (installer flow) |
| NeoForge | Java | ❌ | ✅ | Forge successor (installer flow) |
| Quilt | Java | ❌ | ✅ | Fabric fork (installer flow) |
| Vanilla | Java | ❌ | ❌ | Official vanilla |
| Velocity | Java | ❌ | ❌ | Java proxy (velocity loader ecosystem) |
| BungeeCord | Java | ❌ | ❌ | Java proxy (bungeecord loader ecosystem) |
| PowerNukkitX | Bedrock | ✅ | ❌ | Nukkit core on JVM, UDP |
| PocketMine-MP | Bedrock | ❌ | ❌ | PHP server with auto-downloaded PHP runtime |
| Allay | Bedrock | ❌ | ❌ | Next-gen Bedrock server, needs Java 21+ |
| BDS | Bedrock | ❌ | ❌ | Mojang's official `bedrock_server` via PRoot + box64 |

</details>

---

## 📖 Features in Detail

<details>
<summary><b>🧩 Cores & Multi-Source Downloads</b></summary>

- Version lists come live from each project's official API (including Fabric, Forge, NeoForge, and Quilt), and custom version strings are accepted. Switching cores immediately clears stale results and drops late responses.
- Forge, NeoForge, and Quilt run their installers automatically; numeric-segment sorting places `26.2` before `1.21.11`.
- Unified `MirrorUrlResolver` supports **Gitee**, GitHub Releases, jsDelivr, and multiple proxies with automatic failover, console logging, per-source timeouts, and overall budgets. In-app updates add concurrent 64 KB Range speed probing and multi-threaded downloads.
- Duplicate core names are rejected before download starts.

</details>

<details>
<summary><b>🪨 Official Bedrock (BDS)</b></summary>

- **Historical catalog**: 123 bundled builds (`1.7.0.13` → `1.21.100.6`) merged with Mojang's official links API and a remote SHA-256 manifest, with search, stable/Preview filtering, and downgrade confirmation.
- **Three-level integrity**: manifest SHA-256 → locally pinned digest → zip structure + per-entry CRC check.
- **Safe upgrades**: install plans derive from the real zip layout; only user data is backed up, merging is write-only, previous binary is kept as `bedrock_server.old-<version>`, and failed post-install checks roll back automatically.
- **Dependency self-healing**: parses ELF `DT_NEEDED`, symlinks SONAME aliases, reports missing libs before launch, and resolves x86_64 compatibility closures for older builds.
- **Honest disclosure**: Mojang ships Linux x86_64 builds only, so translation runs slower at roughly half native speed. Since 1.6.0, `box64.xz` and `x86libs.tar.xz` are downloaded on demand with verification.

</details>

<details>
<summary><b>⚙️ Runtime Environments & Three Java Sources</b></summary>

- The dashboard runtime picker switches between Java and PHP; your choice is authoritative and never silently swapped from PRoot to Termux.
- "Dependencies & environment" separates Java, dependencies, Termux, PHP, and BDS into dedicated sections with install/uninstall and live status.

| Group | What it is | Installable versions |
|---|---|---|
| **Native / Termux JDK** | Pure-Kotlin APT (`TermuxAptClient`) into `native-runtime/`, launched via `liblaunch.so` | Java 11 / 17 / 21 / 25 |
| **Pojav / FCL JRE** | Android-native JRE (`.ecpkg`), IPv6 supported, launched via `liblaunch.so` | Java 17 / 21 / 25 |
| **PRoot container** | Standard glibc container (`libproot.so`); rootfs in-app, JDK via apt | Java 8 / 11 / 17 / 21 (per distro) |

- Ubuntu 20.04 (`focal`): Java 8 / 11 / 17; Ubuntu 22.04 (`jammy`): Java 11 / 17 / 21. **Java 8 is focal-only**, and **Java 25 is unavailable in containers** (no arm64 upstream package).
- The standalone **Termux terminal environment** (`TermuxBootstrapInstaller`, in `filesDir/termux/`) is decoupled from the server runtime and installs only when opening a Termux shell tab.
- **PHP runtime**: ~10 MB Android aarch64 build shared across PocketMine servers, loaded by `libphploader.so` (W^X compliant).
- **BDS is independent**: setup tracks Container → box64 → Verify progress and includes a DNS / TCP / TLS / CA health check.

</details>

<details>
<summary><b>🔌 Plugins, Mods, Files & Config</b></summary>

- Scan, toggle, delete, SAF upload, URL install, and Modrinth/Hangar search matched to Minecraft version and loader.
- Full file manager: create, inline rename, copy/paste, batch delete, sort, hidden toggle, details, and path copy, with clear empty states.
- Hardened `MTDataFilesProvider` lets compatible file managers browse app data without root.
- Config editor generates UI from real files (`server.properties`, `pnx.yml`, localized BDS keys); unknown keys appear under "Other" with search, per-key revert, validation, and minimal merge writes.

</details>

<details>
<summary><b>💾 Backups, Crash Reports & Tunnels</b></summary>

- Snapshot backup, restore, delete, and SAF export for Overworld, Nether, and End; BDS upgrades back up `worlds/` and three configs first.
- Abnormal exits capture Watchdog dumps, exception stacks, and the last 800 `latest.log` lines alongside native `crash-reports/` from all servers.
- Tunnels: self-hosted frp (importable `.ecpkg`), **Playit.gg** (raw key / Compose / CLI / TOML sanitization, TCP/UDP), SakuraFrp, and ME Frp, plus independent STUN and EasyTier lanes. `bore` remains in code without a UI entry.
- One-tap LAN & public address copy with automatic port re-read.

</details>

<details>
<summary><b>🤖 Automation, MCP, FTP & Keep-Alive</b></summary>

- Daily scheduled start/stop (exact alarm with window fallback) and periodic tasks (interval / every N days / weekly / custom cron).
- Interval-based auto backups staggered across servers, advancing timestamps even on failure.
- **MCP server**: single `POST /mcp` Streamable HTTP endpoint with Bearer auth on `127.0.0.1:8931` (`Origin` rejected). **95 tools** cover server control (`wait=true`), line-ranged file reads, parallel plugin search (`search_plugins`), 4-source installs (`install_plugin`), runtime setup, backups, configs, diagnostics, Gitee mirror selection, and long jobs.
- **FTP server**: default port `2121`, anonymous or user/password, write toggle, and IPv6 dual stack.
- **Keep-alive**: `specialUse` foreground service, persistent notification, active-only wake locks, boot start, WorkManager checks, and optional status overlay. OEM battery policies can still terminate background work — disable optimization and keep powered.

</details>

---

## 📱 How It Works

Java 11/17/21/25 (and Pojav/FCL JREs) run via `liblaunch.so` (`dlopen(libjli.so)`) inside `nativeLibraryDir`, satisfying `targetSdk 36` W^X rules. glibc servers (including Java 8) run in PRoot (`libproot.so` + `libproot-loader.so`); PocketMine-MP loads through `libphploader.so`; BDS translates through PRoot Ubuntu + `box64`. All are ordinary child processes managed via `libminexapty.so` (PTY) or `ProcessBuilder` — no root involved.

> See **[ARCHITECTURE.md](./ARCHITECTURE.md)** for full pipeline diagrams, concurrency invariants, and 1.6.0–1.6.1 evolution notes.

---

## 🌐 Official Sites & Cloud Backend

| Site / Service | URL | Notes |
|---|---|---|
| **Official Website (ZH / EN)** | [minexa.xn--fjqu03a.top](https://minexa.xn--fjqu03a.top) · [/en/](https://minexa.xn--fjqu03a.top/en/) | Showcase, v1.6.1 screenshots & APK links |
| **Official Chinese Manual** | [manual.xn--fjqu03a.top](https://manual.xn--fjqu03a.top) | 69 user & troubleshooting guides |
| **Bilingual Encyclopedia** | [minexa-blog.pages.dev](https://minexa-blog.pages.dev) · [GitHub Pages](https://lovehutaocute.github.io/minexa-articles/) | 120 SEO articles & tutorials |
| **Unified Admin Worker** | `admin.xn--fjqu03a.top` (`cloudflare-admin/`) | Routes `mcc`, `crash`, and `donate` APIs |

## 📄 License

Licensed under [GNU GPL v3.0 or later](LICENSE).
