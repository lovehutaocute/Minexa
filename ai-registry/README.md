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
