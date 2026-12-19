<div align="center">

<img src="docs/assets/app-icon.png" alt="Minexa App Icon" width="112" />

# Minexa

**把完整的 Minecraft 服务端装进安卓口袋 —— 免 Root 运行 Java 版 & 官方基岩版（BDS）**

<sub>旧名：MineServe Mobile · 当前版本 <b>v1.6.1（versionCode 72）</b> · AI 运行时 <b>v1.4.9</b></sub>

<p>
  <a href="https://github.com/lovehutaocute/Minexa/releases"><img src="https://img.shields.io/badge/release-v1.6.1-5cc94c?style=flat-square&logo=github" alt="Release v1.6.1" /></a>
  <img src="https://img.shields.io/badge/Android-8.0--16%20(API%2036)-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0-16" />
  <img src="https://img.shields.io/badge/ABI-arm64--v8a%20%7C%2016KB-2f6feb?style=flat-square" alt="ABI arm64-v8a" />
  <img src="https://img.shields.io/badge/AI%20Runtime-v1.4.9-6f42c1?style=flat-square" alt="AI Runtime v1.4.9" />
  <img src="https://img.shields.io/badge/MCP-95%20Tools-0e8a16?style=flat-square" alt="95 MCP Tools" />
  <img src="https://img.shields.io/badge/Locales-5%20(含德语)-1d76db?style=flat-square" alt="5 Locales" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square" alt="GPL-3.0" /></a>
</p>

<p>
  <a href="./README.md">English</a> ·
  <a href="https://minexa.xn--fjqu03a.top">主官网</a> ·
  <a href="https://manual.xn--fjqu03a.top">中文说明书</a> ·
  <a href="https://minexa-blog.pages.dev">专题百科</a> ·
  <a href="./ARCHITECTURE.md">架构文档</a> ·
  <a href="./CHANGELOG.md">更新日志</a> ·
  <a href="https://github.com/lovehutaocute/Minexa/releases">下载 APK</a>
</p>

</div>

---

Minexa 是一款原生 Android 应用（`targetSdk 36` / Android 16，仅 `arm64-v8a`，全原生二进制支持 16 KB 页对齐），在手机上免 Root 运行 Minecraft **Java 版与基岩版**服务端：

- **Java 系**：通过 NDK 原生启动器 `liblaunch.so` 运行宿主原生运行时（纯 Kotlin APT 安装 JDK）、PRoot Linux 容器（`libproot.so`）或 Pojav / FCL 原生 JRE（覆盖 **Java 8–25**）。
- **基岩版**：支持 PowerNukkitX / PocketMine-MP（`libphploader.so`） / Allay，以及 **Mojang 官方基岩版专用服务器（BDS）**（PRoot Ubuntu + `box64` 转译）。
- **智能运维**：独立 DEX 热更新 **AI Agent 智能体（v1.4.9）**、**95 工具 MCP 服务器**、Canvas 自绘 PTY 终端、内网穿透（含 **Playit.gg**）与低功耗待机唤醒。

---

## 🎬 视频演示

<table>
  <tr>
    <th width="50%">🚀 功能速览动图（自制演示）</th>
    <th width="50%">📺 B 站完整演示视频（01:34）</th>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/assets/minexa-demo.mp4">
        <img src="docs/assets/minexa-demo.gif" alt="Minexa v1.6.1 自制功能演示动图" width="100%" />
      </a>
      <br />
      <sub><a href="docs/assets/minexa-demo.mp4">▶ 点击查看高清 MP4（1280×720 · 30fps · 1.15 MB）</a></sub>
    </td>
    <td align="center">
      <a href="https://www.bilibili.com/video/BV1ZK15zeEMF">
        <img src="docs/assets/bilibili-cover.jpg" alt="Minexa B站演示视频封面" width="100%" />
      </a>
      <br />
      <sub><a href="https://www.bilibili.com/video/BV1ZK15zeEMF">▶ 前往 B 站观看完整视频（BV1ZK15zeEMF）</a> · <a href="https://b23.tv/2AJGc2n">b23.tv 短链</a></sub>
    </td>
  </tr>
</table>

> **视频标题**：《把 Minecraft 服务器装进口袋！安卓免 Root 直开 Java 版 & 官方基岩版（BDS），内置穿透还能让 AI 接管｜开源项目 Minexa》

---

## 📸 界面实拍（v1.6.1）

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-dashboard.jpg" alt="概览与启动进度" width="100%" /><br />
      <sub><b>概览与启动</b><br />TPS / CPU / 内存 / 启动进度</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-ai-agent.jpg" alt="AI 智能体" width="100%" /><br />
      <sub><b>AI 智能体</b><br />自主排障 / 快捷运维卡片</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-download.jpg" alt="核心下载" width="100%" /><br />
      <sub><b>核心下载</b><br />18 核心分类 / 校验修复</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-server.jpg" alt="服务器管理" width="100%" /><br />
      <sub><b>服务器管理</b><br />包管理 / 玩家 / 世界 / 配置</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-terminal.jpg" alt="终端与控制台" width="100%" /><br />
      <sub><b>Canvas PTY 终端</b><br />中英日志 / 多会话 / 快捷键</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-files.jpg" alt="文件管理" width="100%" /><br />
      <sub><b>文件管理</b><br />公共目录 / 中文用途标注</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-settings.jpg" alt="设置" width="100%" /><br />
      <sub><b>设置与镜像</b><br />Gitee 优先 / 测速 / 多线程</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screenshot-more.jpg" alt="更多功能" width="100%" /><br />
      <sub><b>更多功能</b><br />11 项工具 / 小组件 / 外观</sub>
    </td>
  </tr>
</table>

---

## ✨ 核心特性

| 维度 | 亮点能力 |
|---|---|
| **免 Root · 16 KB 对齐** | 移除内置 Termux bootstrap 与冗余 `.so`；纯 Kotlin APT（`TermuxAptClient` / `DebArchiveExtractor`）拉取 `.deb` 解包，由 `nativeLibraryDir` 内的 NDK 可执行体（`liblaunch.so`、`libmksh.so`、`libproot.so`、`libphploader.so`）启动，符合 Android 16 W^X 规范。 |
| **Java 8–25 + PHP + BDS** | 三套 Java 来源（宿主原生 APT / Pojav JRE / PRoot Ubuntu）并存且**绝不偷改用户选择**；PocketMine-MP 走用户态 ELF 加载器 `libphploader.so`；官方 BDS 经 PRoot + `box64` 转译（资产自 1.6.0 起外置按需下载并校验 SHA-256 / ELF）。 |
| **AI Agent 智能体** | 独立动态 DEX（**v1.4.9 / versionCode 17**，不占主包体积），支持多模型预设、联网融合检索、上下文压缩、`ToolLoopGuard` 防死循环熔断，配有应用内悬浮球/胶囊/展开卡、环境辉光与退后台系统悬浮窗。 |
| **Canvas 自绘 PTY 终端** | 基于 `libminexapty.so` 的真伪终端与不透明画布 `PtyTerminalView`（实测字宽修复中文 / Emoji 错位），支持长按局部选择复制、Raw PTY / 命令行双模式、23 个快捷指令与多会话标签。 |
| **95 工具 MCP + FTP** | 内嵌 Streamable HTTP MCP 服务器（默认 `127.0.0.1:8931`，Bearer 鉴权，拒绝 `Origin`），支持并行搜插件（Modrinth / Hangar）、4 来源安装与 `wait=true` 启停控制；内置 FTP 服务器（默认端口 `2121`）。 |
| **穿透组网 & 待机唤醒** | 自建 frp、**Playit.gg**（TCP/UDP 固定域名，自动清洗密钥）、SakuraFrp、ME Frp，以及 STUN / EasyTier 独立通道；支持**低功耗待机自动唤醒**（停服释放锁，监听 SLP / RakNet 探测包自动拉起）。 |
| **下载加速 & 国内源** | 统一 `MirrorUrlResolver` 调度，新增 **Gitee 国内源**；应用内更新接入健康度排序、前 4 源并发 64 KB Range 测速竞速与 `MultiThreadDownloader` 多线程分片下载。 |
| **备份、诊断与区块优化** | 世界/整服快照备份与纯 Kotlin Anvil `.mca` 区块优化器；崩溃报告重做，含 `CrashShareFormatter` 精简分享、一键重分析、双层堆指针标签修复（`mallopt(-204)`）与私有 `jvm-tmp` 隔离。 |
| **主题包、小组件与多语言** | Material 3 / Jetpack Compose，内置「芙宁娜 · 枫丹云阁」主题包（`furina-cloud.mctheme`）；1.6.1 全面重绘 4 类桌面小组件；内置 **5 种语言**（简中 / 繁中 / 英语 / **德语** / 波斯语）。 |

---

## 🚀 快速开始

### 1. 获取应用

- **直接安装（推荐）**：前往 [Releases 页面](https://github.com/lovehutaocute/Minexa/releases) 下载 `arm64-v8a` APK。
- **自行编译**：

```powershell
git clone https://github.com/lovehutaocute/Minexa.git
cd Minexa
.\gradlew.bat :app:assembleDebug
# APK 输出路径：app/build/outputs/apk/debug/
```

### 2. 五步开服

1. **授权存储**：首次打开按提示授予「所有文件访问」权限（Android 11+ 必需）。
2. **初始化运行时**：Java 版在「依赖与环境管理」装 JDK；官方基岩版 BDS 在「BDS」一栏点「初始化环境」。
3. **下载或导入**：在「下载」页选核心与版本，或通过「导入服务器」导入文件夹、压缩包、JAR 或 Modrinth `.mrpack`。
4. **接受 EULA**（仅 Java 版）：阅读并同意生成的 `eula.txt`。
5. **启动并连接**：在概览页启动；局域网玩家用显示的手机 IP 与端口连接（Java TCP `25565` / 基岩 UDP `19132`），公网联机请配置穿透或端口映射。

### 3. 系统要求与存档位置

- **设备**：Android 8.0（API 26）– Android 16（API 36），`arm64-v8a`，支持 16 KB 内存页；建议 ≥ 4 GB RAM，BDS 额外需要约 380 MB 磁盘。
- **网络**：安装运行时、下载核心、AI 运行时 OTA 与整合包导入需联网；局域网联机可离线运行。
- **统一存放路径**（卸载重装不丢存档，可直接用系统文件管理器查看）：

```text
/storage/emulated/0/Minexa/Minecraftserver/<服务器名>/
```

> 从 `1.3.2` 及更早版本升级时，检测到私有目录里有旧服务器会询问是否迁移：先完整复制并逐文件校验，通过后才删旧目录；单个读不出来的文件不会中断整棵树。

---

## 🧩 支持的核心（18 个选项）

下载页共提供 **18 个核心选项**：下表 17 个可下载，另有「未知」占位（用于识别失败的导入或还原）。

<details>
<summary><b>点击展开完整核心对比表</b></summary>

<br />

| 核心 | 类型 | 插件 | 模组 | 说明 |
|---|---|---|---|---|
| Paper | Java | ✅ | ❌ | 高性能插件服，版本取自 PaperMC v3 API |
| Purpur | Java | ✅ | ❌ | Paper 分支，更多可调项 |
| Leaves | Java | ✅ | ❌ | Paper 分支，高版本生存优化 |
| Leaf | Java | ✅ | ❌ | Paper 分支，兼容 Bukkit 插件 |
| Spigot | Java | ✅ | ❌ | 经典插件服 |
| CraftBukkit | Java | ✅ | ❌ | Spigot 上游 |
| Fabric | Java | ❌ | ✅ | 轻量模组加载器 |
| Forge | Java | ❌ | ✅ | 传统模组加载器，installer 流程 |
| NeoForge | Java | ❌ | ✅ | Forge 继任者，installer 流程 |
| Quilt | Java | ❌ | ✅ | Fabric 分支，installer 流程 |
| Vanilla | Java | ❌ | ❌ | 官方原版 |
| Velocity | Java | ❌ | ❌ | 代理端，支持 velocity 加载器生态 |
| BungeeCord | Java | ❌ | ❌ | 代理端，支持 bungeecord 加载器生态 |
| PowerNukkitX | 基岩 | ✅ | ❌ | Nukkit 核心，JVM 承载，UDP |
| PocketMine-MP | 基岩 | ❌ | ❌ | PHP 服务端，按需下载原生 PHP 运行时 |
| Allay | 基岩 | ❌ | ❌ | 新一代基岩服务端，需 Java 21+ |
| BDS | 基岩 | ❌ | ❌ | Mojang 官方 `bedrock_server`，PRoot + box64 转译 |

</details>

---

## 📖 功能详解

<details>
<summary><b>🧩 核心下载与多源加速</b></summary>

- 版本列表从各核心官方 API 实时获取（含 Fabric、Forge、NeoForge、Quilt），支持自定义版本字符串；切换核心立即清空旧版本并忽略晚到的旧请求。
- Forge、NeoForge、Quilt 下载后自动执行 installer；版本排序按数字段比较（`26.2` 正确排在 `1.21.11` 之前）。
- 统一走 `MirrorUrlResolver` 多源下载层：支持 **Gitee 国内源**、GitHub Release、jsDelivr 与多路反代，失败自动换源并在控制台说明，每源硬超时 + 整体总预算。应用内更新额外接入并发 64 KB Range 测速竞速与多线程分片下载。
- 核心名称不允许重名，重名在下载前直接拦截。

</details>

<details>
<summary><b>🪨 官方基岩版（BDS）</b></summary>

- **历史版本**：内置 123 条版本清单（`1.7.0.13` → `1.21.100.6`），与 Mojang 官方 links 接口、远端带 SHA-256 清单三路合并；「历史版本」弹窗支持搜索、稳定/预览筛选与降级二次确认。
- **三档完整性校验**：清单 SHA-256 → 本地固定摘要 → zip 结构 + 全条目 CRC；不通过可原地重新下载。
- **跨版本解压与安全升级**：按 zip 真实结构生成安装计划；只备份用户数据面，合并安装只写不删，旧核心保留为 `bedrock_server.old-<版本>`，落地复检失败自动回滚。
- **依赖自愈**：解析 ELF 的 `DT_NEEDED`，按 SONAME 补别名软链，启动前报告缺失库；历史版本的 x86_64 兼容库按依赖闭包自动补齐。
- **诚实说明**：官方仅发布 Linux x86_64 构建，转译启动较慢、性能约为原生一半，属正常现象。`box64.xz` 与 `x86libs.tar.xz` 自 1.6.0 起外置按需下载并校验。

</details>

<details>
<summary><b>⚙️ 运行环境与 Java 三来源</b></summary>

- 概览页「运行环境」入口可切换 Java / PHP，你的选择完全生效，应用不会私自把 PRoot 换成 Termux。
- 「依赖与环境管理」将 Java、依赖、Termux 环境、PHP、BDS 独立分类，各自提供安装/卸载与实时状态。

| 分类 | 说明 | 可安装版本 |
|---|---|---|
| **宿主 / Termux JDK** | 纯 Kotlin APT（`TermuxAptClient`）安装至 `native-runtime/`，由 `liblaunch.so` 启动 | Java 11 / 17 / 21 / 25 |
| **Pojav / FCL JRE** | 原生 Android JRE（`.ecpkg`），自带 IPv6 支持，由 `liblaunch.so` 启动 | Java 17 / 21 / 25 |
| **PRoot 容器** | 标准 glibc 容器（`libproot.so`），App 内下载 rootfs 后 apt 安装 | Java 8 / 11 / 17 / 21（随发行版） |

- Ubuntu 20.04（`focal`）：Java 8 / 11 / 17；Ubuntu 22.04（`jammy`）：Java 11 / 17 / 21。**Java 8 仅在 focal 提供**，容器内无 Java 25（arm64 源无此包）。
- 独立 **Termux 终端环境**（`TermuxBootstrapInstaller`，位于 `filesDir/termux/`）与服务端宿主运行时完全解耦，仅在终端页打开 Termux 标签时按需安装。
- **PHP 运行时**：Android aarch64 原生构建，约 10 MB 按需下载，多服共享，由 `libphploader.so` 用户态加载执行以符合 W^X。
- **BDS 环境独立**：不属于任何 Java 来源，初始化分「容器 → box64 → 实测」三段进度，另提供「环境体检」（DNS / TCP / TLS / CA 证书）。

</details>

<details>
<summary><b>🔌 插件、模组、文件与配置</b></summary>

- 插件与模组支持扫描、启停、删除、SAF 上传、URL 安装，以及 Modrinth / Hangar 搜索下载（按 MC 版本与加载器匹配）。
- 文件页是完整文件管理器：新建文件/文件夹、行内重命名、复制粘贴、多选批量删除、排序、隐藏文件、详情与路径复制；空列表区分「未授权 / 根目录未创建 / 只有隐藏文件 / 确实是空」。
- 内置加固后的 `MTDataFilesProvider`，兼容的文件管理器可在免 Root 下访问应用数据。
- 配置页按服务器目录真实存在的配置文件动态生成：`server.properties`（Java）、`pnx.yml`（PowerNukkitX）、中文化基岩专属键（BDS）；未收录键落到「其它」区，支持搜索、单项还原、范围校验与增量合并写回。

</details>

<details>
<summary><b>💾 备份、崩溃诊断与内网穿透</b></summary>

- 主世界/下界/末地快照备份、还原、删除与 SAF 导出；BDS 升级前自动备份 `worlds/` 与三份配置。
- 异常退出保存关键日志片段（Watchdog 转储、异常栈、致命错误）与 `latest.log` 最后 800 行，汇总所有核心的原生 `crash-reports/`。
- 隧道：自建 frp（支持导入 `.ecpkg` 引擎）、**Playit.gg**（纯密钥及 Compose/CLI/TOML 自动清洗校验，TCP/UDP 双协议）、SakuraFrp、ME Frp；另有 STUN 直连与 EasyTier 组网两条独立通道。`bore` 后端仍在代码中保留，但网络页无入口。
- 局域网与公网地址均可一键复制，端口真源变更后自动重读。

</details>

<details>
<summary><b>🤖 自动化、MCP、FTP 与后台保活</b></summary>

- 每日定时开/停服（精确闹钟，无权限时降级窗口闹钟）；周期任务支持间隔 / 每 N 天 / 每周指定日 / 自定义 cron。
- 按间隔自动备份（多服错峰，失败亦推进时间戳防止每分钟重试）。
- **MCP 服务器**：`POST /mcp` 单端点 Streamable HTTP，Bearer 鉴权，默认仅绑 `127.0.0.1:8931`，带 `Origin` 请求一律拒绝；**95 个工具**覆盖启停控制（`wait=true`）、文件分页安全读取、并行插件搜索（`search_plugins`）、4 来源安装（`install_plugin`）、运行时安装、备份、配置、诊断、Gitee 镜像切换与长任务。
- **FTP 服务器**：默认端口 `2121`，支持匿名/账号密码、可写开关与 IPv6 双栈。
- **后台保活**：`specialUse` 前台服务、常驻通知、按需持锁、开机自启、WorkManager 周期检查与可选状态悬浮条。Android 与厂商省电策略仍可能终止后台进程，请关闭电池优化并保持供电；CPU 读数受 `/proc` 限制，部分设备可能不可用。

</details>

---

## 📱 工作原理简述

Java 11/17/21/25（及 Pojav/FCL JRE）通过 `nativeLibraryDir` 内的 `liblaunch.so` 直接 `dlopen(libjli.so)` 启动，满足 `targetSdk 36` W^X 限制；需要标准 glibc 的服务端（含 Java 8）运行在 PRoot 容器（`libproot.so` + `libproot-loader.so`）；PocketMine-MP 由用户态 ELF 加载器 `libphploader.so` 承载；BDS 由 PRoot Ubuntu + `box64` 转译。全部进程经 `libminexapty.so`（PTY）或 `ProcessBuilder` 托管，无需 Root。

> 完整进程链路、并发模型、Mermaid 架构图与 1.6.0–1.6.1 演进细节见 **[ARCHITECTURE.md](./ARCHITECTURE.md)**。

---

## 🌐 官方网站与云端服务

| 站点 / 服务 | 地址 | 说明 |
|---|---|---|
| **主官网（中文 / English）** | [minexa.xn--fjqu03a.top](https://minexa.xn--fjqu03a.top) · [/en/](https://minexa.xn--fjqu03a.top/en/) | 项目展示、v1.6.1 新截图与下载入口 |
| **官方中文说明书** | [manual.xn--fjqu03a.top](https://manual.xn--fjqu03a.top) | 69 篇完整使用与排障文档 |
| **双语专题百科 / 博客** | [minexa-blog.pages.dev](https://minexa-blog.pages.dev) · [GitHub Pages](https://lovehutaocute.github.io/minexa-articles/) | 120 篇 SEO 百科与教程 |
| **统一管理后台 Worker** | `admin.xn--fjqu03a.top`（`cloudflare-admin/`） | 按域名整合 `mcc`、`crash`、`donate` 三个 App 接口 |

## 📄 许可证

本项目采用 [GNU GPL v3.0 或更高版本](LICENSE)。
