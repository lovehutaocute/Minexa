# Minexa AI Registry

本目录原为独立仓库 `lovehutaocute/Minexa-AI-Registry`，现已合并至主仓库 `lovehutaocute/Minexa`（`master` 分支 `ai-registry/` 目录），用于按需 OTA 分发 Minexa AI Agent 运行时与工具包，不占用主安装包体积。

## 目录结构

- `manifest.json`：最新版本索引、ABI 契约版本、最低 App 版本号、多镜像直链与强制 SHA-256 校验值。
- `releases/vX.Y.Z/ai-agent-runtime.dex`：通过 Android SDK `d8` 编译的单文件运行时字节码。
- `releases/vX.Y.Z/tool-pack.json`：工具中文名、分组映射、快捷指令与运维 Playbook。

## 更新与发布

在仓库根目录执行：

```bash
./gradlew :ai-agent-runtime:packageAiDist
```

构建任务会自动编译 `ai-agent-runtime.dex`、生成最新 `manifest.json` 并同步到本目录，提交并推送至 `master` 即可生效。

## CDN 缓存与发布注意事项

- **客户端拉取策略**：自下一个大于 `1.5.9`（`versionCode 70`）的 App 版本起，客户端在拉取 `manifest.json` 时会优先直连 `raw.githubusercontent.com`（`preferGithubDirect = true`），并将 jsDelivr 与反代作为后备；当已命中版本均 `<=` 本地已装版本时，竞速等待延长至 `3000ms`（命中更高版本仍于 `600ms` 收口），以避开 jsDelivr `@master` 的 12 小时缓存滞后。而 `ai-agent-runtime.dex` 与 `tool-pack.json` 带版本号路径不变，仍走 jsDelivr 优先。
- **App 发版前及旧版兼容**：当前主程序版本为 `1.5.9`（`versionCode 70`），该客户端修改需 **App 发版后**才会对用户生效；在发版前（以及存量 `<= 1.5.9 / 70` 用户尚未升级期间），推送 `ai-registry/` 更新至 `master` 后，仍需**手动 purge jsDelivr 缓存**：

```bash
curl -fsSL "https://purge.jsdelivr.net/gh/lovehutaocute/Minexa@master/ai-registry/manifest.json"
```
