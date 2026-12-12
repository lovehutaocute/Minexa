# Minexa 性能与资源基线报告

> 本轮仅做真机实测与源码定位，**未修改任何业务代码**。所有实测数据均采自真实物理设备无线调试会话，不含模拟器或估算数据。

## 1. 测试环境与被测包信息

| 项目 | 实测值 | 采集命令 / 来源 |
| :--- | :--- | :--- |
| 设备机型 | **iQOO Neo11**（`V2520A` / `PD2520`，vivo） | `getprop ro.vivo.market.name` / `ro.product.model` |
| SoC 平台 | **SM8750**（Qualcomm Snapdragon 8 Elite，`qcom` / `sun`） | `getprop ro.soc.model` / `ro.board.platform` |
| 系统版本 | **Android 17**（SDK `37`，`PD2520B_A_17.1.15.2.W10`） | `getprop ro.build.version.release` / `sdk` |
| 模拟器标识 | 非真机模拟器（`ro.kernel.qemu` 为空） | `getprop ro.kernel.qemu` |
| 省电模式 | **关闭**（`low_power = 0`，`mSettingBatterySaverEnabled = false`） | `settings get global low_power` / `dumpsys power` |
| 电池与供电 | 未插电（`AC/USB/Wireless = false`），电量 `47% -> 43%` | `dumpsys battery` |
| 电池优化与待机分组 | **未豁免电池优化**（不在 `deviceidle whitelist`）；Standby Bucket = `10`（Active） | `dumpsys deviceidle whitelist` / `am get-standby-bucket` |
| 真机安装版本（运行时测试） | `com.mineserve.mobile` `v1.5.9`（`versionCode=70`），**Debug 构建**（`DEBUGGABLE=true`，`2026-12-12 15:05:23`） | `dumpsys package com.mineserve.mobile` |
| 托管测试服务端 | `PvP-Lite`（Fabric `1.21.1`，Termux · Java 25，`-Xmx2048m`，`-XX:+UseSerialGC`，无在线玩家） | `files/datastore/mc_config.preferences_pb` |
| 设备既有自动化配置 | 已启用 1 条 `BroadcastMessage` 定时任务（`intervalMinutes = 1`） | `files/datastore/mc_config.preferences_pb` |
| 静态 APK 分析对象 | `Minexa-arm64-v8a-release.apk`（`13,621,252 B`，`2026-12-11 19:29:06`）与 `Minexa-arm64-v8a-debug.apk`（`38,139,275 B`） | 仓库构建产物 `app/build/outputs/apk/` |

> [!NOTE]
> 运行时 5 项测试基于手机上当前已安装的 **Debug 构建**（`DEBUGGABLE=true`、`classes*.dex` 未经 R8 裁剪且 `.dex mmap` 达 `77,145 KB`），未覆盖刷写 Release 包以保留现场配置与 `run-as` 采集能力；Release 包的冷启动与空闲内存预期差异在本报告中不做估算。

---

## 2. 性能与资源基线表

| 指标 | 数值（中位数 / 波动范围） | 采样方法 | 判定阈值 | 是否达标 |
| :--- | :--- | :--- | :--- | :--- |
| 冷启动 `TotalTime` | **977 ms**（范围 `965–1006 ms`） | `am force-stop` 后执行 `am start -W -n com.mineserve.mobile/.MainActivity`，连续 5 次 | `< 1.5 s`（1500 ms） | **达标** |
| 冷启动 `WaitTime` | **978 ms**（范围 `967–1008 ms`） | 同上，同步记录 `WaitTime`（5 次） | `< 1.5 s`（参考） | **达标** |
| 空闲 5 分钟 `TOTAL PSS` | **194,441 KB (189.88 MiB)**（范围 `193,308–212,218 KB`，即 `188.78–207.24 MiB`） | 冷启动后静置 5 分钟，于 `5m00s–6m00s` 间隔 20s 执行 `dumpsys meminfo com.mineserve.mobile` 采样 4 次 | `< 200 MB` | **中位数达标 / 峰值瞬时超限**（Sample 1 达 `207.24 MiB`） |
| 空闲 5 分钟 `Java Heap` | **20,278 KB (19.80 MiB)**（范围 `19,156–38,288 KB`） | 同上 4 次 `dumpsys meminfo` | — | — |
| 空闲 5 分钟 `Native Heap` | **19,786 KB (19.32 MiB)**（范围 `19,724–19,864 KB`） | 同上 4 次 `dumpsys meminfo` | — | — |
| 开服 10 分钟峰值内存（App + MC 子进程合并 PSS） | 10 分钟内常规采样峰值 **728,579 KB (711.50 MiB)**；启动初期 `t≈45s` 瞬时峰值 **755,724 KB (738.01 MiB)**；3 个 10 分钟窗口中位数分别为 **690.29 / 643.87 / 643.50 MiB**（范围 `643.42–711.50 MiB`） | 启动 Fabric 1.21.1（`-Xmx2048m`），前 10 分钟（`n=19`）+ 后续两段 10 分钟（`n=19×2`）每 30s 同步采集 `com.mineserve.mobile` 与子进程 `liblaunch.so` 的 `dumpsys meminfo` | `< 1.2 GB`（1228.8 MiB） | **达标**（空服场景） |
| Release APK 总体积 | **13,621,252 B (12.99 MiB)**（Debug APK：`38,139,275 B / 36.37 MiB`） | 解析 `Minexa-arm64-v8a-release.apk` ZIP 条目压缩后占用与原始大小 | — | — |
| 终端 1000 行/秒刷屏 UI 掉帧率 | **91.03%**（范围 `89.16%–91.03%`）；帧耗时 P50 **34 ms**（`34–34 ms`）、P90 **42 ms**（`42–44 ms`） | `原生终端 1` 中以 `echo` + `usleep 30000` 实测 `1062.9–1072.5 行/秒` 输出 15,000 行，执行 3 轮独立采样，`dumpsys gfxinfo` 统计 | `< 5%` | **<span style="color:red">严重不达标</span>** |
| 终端 1000 行/秒刷屏内存增长 | 压测期 `TOTAL PSS` 峰值增量 **+20,886 KB (+20.40 MiB)**（范围 `+20,471 ~ +30,070 KB`）；`Java Heap` 峰值增量 **+20,348 KB (+19.87 MiB)**（范围 `+20,164 ~ +25,772 KB`） | 同上 3 轮压测，每轮分别于压测前、`t=8s`（峰值）、`t=18–19s`（结束后）采集 `dumpsys meminfo` | — | **<span style="color:red">存在高频 GC 脉冲</span>** |
| 开服 30 分钟 `WakeLock` 持有 | `MineServeMobile::McWake` 亮屏期（0–10m）全程持有（`ACQ=-9m39s14ms`）；熄屏后被系统冻结为 `DISABLED (isFrozen=true)`，熄屏 20m 有效持锁仅 **5.552 s**。`McWifi`（`WIFI_MODE_FULL_LOW_LATENCY`）亮屏期持有 `579.126 s`，熄屏后被系统强制释放（总计 `589.664 s`） | `dumpsys batterystats --reset` 后开服 30 分钟（0–10m 亮屏、10–30m 熄屏），每 10 分钟窗口检查 `dumpsys power`、`dumpsys wifi`、`batterystats` | — | **<span style="color:red">异常：亮屏重锁空持 + 熄屏即被系统冻结失效</span>** |
| 开服 30 分钟 `Alarm` 唤醒次数 | 30 分钟总计 `AlarmManager` 唤醒 **1 次**（`KEEP_ALIVE_HEARTBEAT`）；三个 10 分钟窗口唤醒次数分别为 `[1, 0, 0]`，中位数 **0 次/10min**（范围 `0–1 次/10min`）；`16:08:27` 熄屏后全部闹钟被系统以 `Reason=frozen` 取消 | 同上 30 分钟，检查 `dumpsys alarm`（`Alarm stats` 与 `App Alarm history`）及 `batterystats` | — | **<span style="color:red">异常：熄屏冻结导致闹钟链路中断</span>** |

---

## 3. 各测量项明细数据

### 3.1 冷启动（`com.mineserve.mobile/.MainActivity`）
| 轮次 | LaunchState | TotalTime (ms) | WaitTime (ms) |
| :--- | :--- | :--- | :--- |
| Run 1 | COLD | 1006 | 1008 |
| Run 2 | COLD | 977 | 978 |
| Run 3 | COLD | 977 | 980 |
| Run 4 | COLD | 974 | 976 |
| Run 5 | COLD | 965 | 967 |
| **中位数（范围）** | — | **977 (965–1006)** | **978 (967–1008)** |

### 3.2 常驻内存：空闲 5 分钟后（`dumpsys meminfo com.mineserve.mobile`）
冷启动（Run 5，15:46:31）后在无操作空闲状态下等待 5 分钟，于 `15:51:53` 起每 20s 采样：
| 采样点 | 时间 | TOTAL PSS (KB) | Java Heap (KB) | Native Heap (KB) | Code (KB) | Graphics (KB) |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Sample 1 | 15:51:53 | 212,218 | 38,288 | 19,844 | 79,812 | 38,376 |
| Sample 2 | 15:52:14 | 194,396 | 20,196 | 19,864 | 79,812 | 38,376 |
| Sample 3 | 15:52:34 | 194,486 | 20,360 | 19,724 | 79,816 | 38,376 |
| Sample 4 | 15:52:55 | 193,308 | 19,156 | 19,728 | 79,816 | 38,376 |
| **中位数（范围）** | — | **194,441 (193,308–212,218)** | **20,278 (19,156–38,288)** | **19,786 (19,724–19,864)** | **79,814** | **38,376** |

> [!NOTE]
> Sample 1 记录到 `Java Heap = 38,288 KB` 后于 Sample 2 经 GC 回落至 `20,196 KB`；另外 Debug 包 `.dex mmap` 占 `77,145 KB`（`Code` 合计 `79,812–79,816 KB`），`Graphics`（`EGL mtrack = 36,632 KB`）在空闲期常驻约 `37.5 MiB`。

### 3.3 常驻内存：开服 30 分钟分段（含前 10 分钟峰值）
在 `15:58:21` 启动 `PvP-Lite`（App PID `15596`，子进程 `liblaunch.so` PID `21106`），三个 10 分钟窗口（每窗口 `n=19`，间隔 30s）统计如下：
| 时间窗口 | 样本数 | App PSS 中位数 (范围) | 子进程 PSS 中位数 (范围) | 合并总 PSS 中位数 (范围) | 子进程 RSS 峰值 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `0–10m`（亮屏） | 19 | `231,817 KB` (`225,674–232,773`) | `475,190 KB` (`474,248–497,023`) | **690.29 MiB** (`684.28–711.50 MiB`) | `500,508 KB` (`488.78 MiB`) |
| `10–20m`（熄屏冻结） | 19 | `183,085 KB` (`182,831–186,514`) | `476,234 KB` (`476,227–476,262`) | **643.87 MiB** (`643.61–647.21 MiB`) | `479,716 KB` |
| `20–30m`（熄屏冻结） | 19 | `182,700 KB` (`182,634–182,835`) | `476,243 KB` (`476,228–476,263`) | **643.50 MiB** (`643.42–643.63 MiB`) | `479,716 KB` |

*注：`0–10m` 周期采样之前，启动期 `t≈45s`（`15:59:06` 前）单独探测曾录得 App `281,121 KB` + 子进程 `474,603 KB` = `755,724 KB (738.01 MiB)`，同样远低于 `1.2 GB` 阈值。*

### 3.4 APK 体积拆解（`Minexa-arm64-v8a-release.apk`）
- **Release APK 文件总大小**：`13,621,252 B`（`12.99 MiB` / `13.62 MB`；压缩条目合计 `13,604,008 B`，原始未压缩条目合计 `22,897,852 B`）
- **Debug APK 对比**：`38,139,275 B`（`36.37 MiB`，其中未混淆 `classes*.dex` 占 `25,468,256 B` 压缩 / `78,965,704 B` 原始）

**Release APK 分类占比（按 APK 内实际压缩后体积）：**
| 目录 / 类型 | 压缩后大小 | 占比 | 原始未压缩大小 |
| :--- | :--- | :--- | :--- |
| `assets/` | `4,905,460 B` (`4.68 MiB`) | **36.1%** | `4,997,125 B` (`4.77 MiB`) |
| `dex`（`classes.dex`） | `3,967,180 B` (`3.78 MiB`) | **29.2%** | `8,962,588 B` (`8.55 MiB`) |
| `jniLibs`（`lib/arm64-v8a/`） | `3,615,115 B` (`3.45 MiB`) | **26.6%** | `7,765,872 B` (`7.41 MiB`) |
| `res/` + `resources.arsc` | `1,100,436 B` (`1.05 MiB`) | **8.1%** | `1,114,160 B` (`1.06 MiB`) |
| `other`（Manifest / `META-INF` 等） | `15,817 B` (`0.02 MiB`) | **0.1%** | `58,107 B` (`0.06 MiB`) |

**Release APK Top 10 大文件（按 APK 内占用大小降序）：**
| 排名 | 文件路径 | 压缩后大小 | 原始大小 | 所属分类 |
| :---: | :--- | :--- | :--- | :--- |
| 1 | `classes.dex` | `3,967,180 B` (`3,874.2 KiB`) | `8,962,588 B` | `dex` |
| 2 | `assets/box64/box64.xz` | `3,322,988 B` (`3,245.1 KiB`) | `3,322,988 B`（STORED） | `assets` |
| 3 | `lib/arm64-v8a/libplayit.so` | `1,917,229 B` (`1,872.3 KiB`) | `3,580,200 B` | `jniLibs` |
| 4 | `assets/box64/x86libs.tar.xz` | `1,179,144 B` (`1,151.5 KiB`) | `1,179,144 B`（STORED） | `assets` |
| 5 | `lib/arm64-v8a/libconscrypt_jni.so` | `1,102,233 B` (`1,076.4 KiB`) | `2,830,392 B` | `jniLibs` |
| 6 | `resources.arsc` | `778,904 B` (`760.6 KiB`) | `778,904 B`（STORED） | `res` |
| 7 | `assets/themes/furina-cloud.mctheme` | `376,158 B` (`367.3 KiB`) | `379,135 B` | `assets` |
| 8 | `lib/arm64-v8a/libzstd-jni-1.5.7-12.so` | `266,453 B` (`260.2 KiB`) | `628,680 B` | `jniLibs` |
| 9 | `lib/arm64-v8a/libmksh.so` | `167,786 B` (`163.9 KiB`) | `326,560 B` | `jniLibs` |
| 10 | `lib/arm64-v8a/libproot.so` | `130,820 B` (`127.8 KiB`) | `308,288 B` | `jniLibs` |

### 3.5 终端高频刷屏（`1000 行/秒`，3 轮实测）
在 `原生终端 1` 执行 15,000 行循环 `echo`（`[16:00:00] [Server thread/INFO]: stress test log line $n` + 每 50 行 `usleep 30000`）：
| 轮次 | 实测耗时 / 速率 | 渲染帧数 | 掉帧数 / 掉帧率 | P50 / P90 / P99 | Slow UI Thread | PSS 峰值增量 (t=8s) | Java Heap 峰值增量 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Trial 1 | `13,986 ms` (`1,072.5 行/秒`) | 83 | `74` (**89.16%**) | `34 / 44 / 61 ms` | 74 | `+30,070 KB` (`217,892 -> 247,962`) | `+25,772 KB` (`27,332 -> 53,104`) |
| Trial 2 | `14,037 ms` (`1,068.6 行/秒`) | 78 | `71` (**91.03%**) | `34 / 42 / 48 ms` | 71 | `+20,886 KB` (`218,602 -> 239,488`) | `+20,348 KB` (`23,864 -> 44,212`) |
| Trial 3 | `14,112 ms` (`1,062.9 行/秒`) | 78 | `71` (**91.03%**) | `34 / 42 / 46 ms` | 71 | `+20,471 KB` (`219,787 -> 240,258`) | `+20,164 KB` (`24,048 -> 44,212`) |
| **中位数** | **1,068.6 行/秒** | **78** | **91.03%** | **34 / 42 / 48 ms** | **71** | **+20,886 KB (+20.40 MiB)** | **+20,348 KB (+19.87 MiB)** |

### 3.6 耗电与唤醒（开服 30 分钟：`15:58:21` – `16:29:19`）
- **0–10m（亮屏）**：电量 `46% -> 43%`；`MineServeMobile::McWake` 全程持有（`ACQ=-9m39s14ms LONG`）；`MineServeMobile::McWifi`（`type=4 FULL_LOW_LATENCY`）累计持有 `579.126 s`；`KEEP_ALIVE_HEARTBEAT` 发生 **1 次唤醒**（`16:00:21`）。
- **10–20m（熄屏，16:08:11 熄屏）**：电量 `43% -> 43%`；熄屏后系统冻结 UID `u0a754`（`isFrozen=true`, `mIsFrozen`），`MineServeMobile::McWake` 状态变为 **`DISABLED`**，`MineServeMobile::McWifi` 被强制释放（`32 acquired / 32 released`，累计停在 `589.664 s`）；待触发的 `KEEP_ALIVE_HEARTBEAT` 与 `AutomationAlarmReceiver` 在 `16:08:27` 均被以 **`Reason=frozen`** 取消，Alarm 唤醒 **0 次**。
- **20–30m（熄屏）**：电量 `43% -> 43%`；继续保持冻结态，`McWake` / `McWifi` 均为 `0 s` 新增，Alarm 唤醒 **0 次**。直至 `16:29:47` 重新亮屏解冻瞬间，应用重新 `ACQ MineServeMobile::McWake`。
- **30 分钟 `batterystats` 汇总**：总估耗 `24.8 mAh`（screen `15.2` + cpu `9.48` + wakelock `0.0436` + wifi `0.00656`），熄屏期 `McWake` 有效归因仅 `5,552 ms`（`partial 2,623 ms`），`McWifi` 累计 `9m 49s 664ms`（全部产生于亮屏期及熄屏前 ~10s），`KeepAliveWorker` Job 触发 `1` 次（`11 ms`）。

---

## 4. Top 3 最该修的问题

### 问题 1：终端 1000 行/秒刷屏下 UI 掉帧率高达 91.03% 且 Java Heap 脉冲 +20 MiB
- **证据（数据）**：
  - 3 轮 1,000 行/秒实测：`Janky frames` 中位数 **91.03%**（`89.16%–91.03%`），远超 `< 5%` 阈值；P50 帧耗时 **34 ms**，`Slow UI thread` 占总帧数 89%–91%，`Slow issue draw commands` 达 `68–69 / 78–83` 帧。
  - 压测第 8s 内存脉冲：`TOTAL PSS` 增加 `+20.40 ~ +29.37 MiB`，`Java Heap` 增加 `+19.69 ~ +25.17 MiB`。
- **根因（文件与行号）**：
  1. [TerminalScreen.kt#L894-L910](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/screens/TerminalScreen.kt#L894-L910)：`PtyTerminalViewport` 的 `LazyColumn` 使用下标 `key = { idx -> idx }`。当 `TerminalBuffer` 达到 `maxScrollback = 1000` 上限（[TerminalBuffer.kt#L89](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/terminal/TerminalBuffer.kt#L89)、[L251-L254](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/terminal/TerminalBuffer.kt#L251-L254)）发生头部淘汰时，所有行下标整体偏移 `-1`。每 `logFlushMs = 200ms`（[McViewModel.kt#L756](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/McViewModel.kt#L756)、[TerminalSessionsDelegate.kt#L387-L407](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/vm/TerminalSessionsDelegate.kt#L387-L407)）发布新 `TerminalSnapshot` 时，屏幕内所有可见行全部击穿 `remember(styledLine, ...)` 并于 UI 线程重新执行 `buildTerminalAnnotatedLine`（[TerminalScreen.kt#L917-L973](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/screens/TerminalScreen.kt#L917-L973)）和 `Text` 重排版。
  2. [TerminalBuffer.kt#L227-L249](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/terminal/TerminalBuffer.kt#L227-L249) 与 [L320](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/terminal/TerminalBuffer.kt#L320)：`snapshot()` 每 200ms 全量拷贝 `1000+` 行列表；`putPrintable` 每写入一个字符即创建 `Cell(ch, curFg, curBg, curBold)` 对象，`feedBytes`（[L33-L45](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/terminal/TerminalBuffer.kt#L33-L45)）每次解码均新建组合 `ByteArray` 与 `String`，导致短命对象激增并触发高频 GC。
  3. 关联路径隐患：[RuntimeSessionLogger.kt#L190-L200](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/runtime/RuntimeSessionLogger.kt#L190-L200) 的 `appendToSessionLog` 在每次 `emitLog` 时重复打开/关闭 `FileOutputStream` 写入单行日志。
- **修复方案**：
  1. 为 `TerminalStyledLine` 引入单调递增唯一 `id: Long`，`PtyTerminalViewport` 改用 `key = { idx -> lines[idx].id }`，并把 `AnnotatedString`（或等价渲染段）构建移出 Compose 组合阶段或在后端生成行时一次性预构建缓存。
  2. 改造 `TerminalBuffer` 内部行存储为扁平基本类型数组（`CharArray` + `IntArray` 存属性）以消除逐字符 `Cell` 对象分配；`snapshot()` 使用不可变持久列表或环形分段快照，避免每次 200ms 刷新都全量搬运 1000+ 行。
  3. 对高刷屏窗口（例如 200ms 内涌入超过一屏行数的批量输出）先完成缓冲区消费，仅对最终可见/尾部增量构建 `TerminalStyledLine` 发布到 UI。
- **预期收益**：消除滚动淘汰导致的整屏重组与逐字符 GC 风暴，显著降低 UI 线程 `measure/draw` 耗时，预期将 1000 行/秒刷屏掉帧率压低至 `< 5%` 目标线内并大幅削减 Java Heap 瞬时尖峰（修复后需复测确认具体降幅）。
- **改动风险**：改动 `TerminalBuffer` 数据结构与行 `id` 需同步验证光标定位、ANSI 擦除（`K`/`J`）、中文双宽字符截断及复制整段日志功能，建议先补齐 `TerminalBuffer` 单测再替换。

---

### 问题 2：熄屏后保活锁与闹钟被系统冻结失效，同时亮屏期无条件持有高功耗低延迟 Wi-Fi 锁
- **证据（数据）**：
  - `0–10m` 亮屏开服：`MineServeMobile::McWake` 全程持有（`ACQ=-9m39s14ms`），`MineServeMobile::McWifi`（`WIFI_MODE_FULL_LOW_LATENCY`）持有 `579.126 s`（占 98.1% 时长），电量下降 `3%`（`46% -> 43%`）。
  - `10–30m` 熄屏开服（设备未在 `deviceidle whitelist` 中）：熄屏后 `uid=10754` 被系统置为 `isFrozen=true`，`McWake` 被强制置为 **`DISABLED`**（20 分钟内仅有效持锁 `5.552 s`），`McWifi` 被系统释放（熄屏后仅存活 ~10.5s），`KEEP_ALIVE_HEARTBEAT` 与 `AutomationAlarmReceiver` 在 `16:08:27` 均因 **`Reason=frozen`** 被取消，熄屏后 **0 次 Alarm 唤醒**。
- **根因（文件与行号）**：
  1. [McForegroundService.kt#L700-L729](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/service/McForegroundService.kt#L700-L729)：只要 MC 进程存活（`alive == true`），`syncLocks()` 即无条件持有无超时的 `PARTIAL_WAKE_LOCK` 和最高功耗档位的 `WIFI_MODE_FULL_LOW_LATENCY` 锁，未区分「本地单人/0 人空服」与「高实时联机」场景。
  2. [KeepAliveWatchdog.kt#L41](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/service/KeepAliveWatchdog.kt#L41)、[L108-L126](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/service/KeepAliveWatchdog.kt#L108-L126) 与 [AutomationScheduler.kt#L110-L132](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/data/AutomationScheduler.kt#L110-L132)：保活链高度依赖 `ELAPSED_REALTIME_WAKEUP` / `RTC_WAKEUP` 闹钟，但未在开服主路径强制校验证书/电池优化白名单；在 Android 17 / OriginOS 未加入电池优化白名单时，`specialUse` 前台服务与闹钟会在熄屏后被 App Freezer 一并冻结。
  3. [McForegroundService.kt#L557-L581](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/service/McForegroundService.kt#L557-L581)：Watchdog 运行期每 30s 唤醒协程扫描 `/proc` 并刷新全部桌面小组件（`WidgetUpdater.refresh`），每 60s 向 MC 注入 `list`/`tps` 命令，一旦设备加入白名单阻止冻结，上述常驻轮询 + `FULL_LOW_LATENCY` 锁会持续产生背景功耗。
- **修复方案**：
  1. 开服前检查 `PowerManager.isIgnoringBatteryOptimizations`（复用 [KeepAliveScreen.kt#L80](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/screens/KeepAliveScreen.kt#L80)），未豁免时在启动卡片或首次开服提示「熄屏将被系统冻结」，引导直达白名单设置。
  2. 将 `MineServeMobile::McWifi` 设为按需升级：默认降档或仅在启用了内网穿透（FRP/Playit/STUN/EasyTier）或存在在线玩家时持有 `FULL_LOW_LATENCY`，0 玩家且无外部连接时释放高功耗 Wi-Fi 锁。
  3. 对 Watchdog 轮询（30s `/proc` 扫描 + `WidgetUpdater.refresh`）引入退避：无桌面组件实例时不执行 `WidgetUpdater.refresh`，熄屏且 `standbyAutoWakeEnabled` 开启时尽快进入低功耗待机监听。
- **预期收益**：避免未豁免用户「误以为已保活但熄屏即断服」，同时在已豁免长期挂机场景降低不必要的 Wi-Fi 射频唤醒与轮询开销。
- **改动风险**：若按需释放 `FULL_LOW_LATENCY`，部分路由器在 WMM 省电模式下首包响应延迟可能增加，需对有玩家在线或隧道运行态保持持锁。

---

### 问题 3：空闲 PSS 贴近/瞬时触及 200 MB 线，且静态安装包 43.9% 体积由低频可选模块占用
- **证据（数据）**：
  - 空闲 5 分钟后 4 次采样中位数为 `194,441 KB (189.88 MiB)`，其中 Sample 1 达 **`212,218 KB (207.24 MiB)`**（超 200 MB 线），`Graphics` 常驻 `38,376 KB`（`EGL mtrack = 36,632 KB`），Debug 包 `.dex mmap` 占 `77,145 KB`。
  - Release APK（`13,621,252 B = 12.99 MiB`）中：`assets/box64/box64.xz`（`3,322,988 B`）+ `assets/box64/x86libs.tar.xz`（`1,179,144 B`）合计 `4,502,132 B`（**33.1%**）；`lib/arm64-v8a/libconscrypt_jni.so` 占 `1,102,233 B`（**8.1%**，未压缩 `2,830,392 B`）；`assets/themes/furina-cloud.mctheme` 占 `376,158 B`（**2.8%**）。三者合计占整包 **43.9%**。
- **根因（文件与行号）**：
  1. [McApplication.kt#L76-L86](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/McApplication.kt#L76-L86) 与 [SkinRepository.kt#L138-L180](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/data/skin/SkinRepository.kt#L138-L180)：空闲后台期仍常驻主题位图与 Compose `EGL` 表面/渲染管线资源（`38.4 MB Graphics`），且 [McApplication.kt#L291](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/McApplication.kt#L291) 与 [L354-L379](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/McApplication.kt#L354-L379) 在冷启动 3 秒后无条件常驻 `McForegroundService` 与 `WorkManager`（即便未运行服务器）。
  2. [app/build.gradle.kts#L191](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/build.gradle.kts#L191) 无条件打包仅服务 Android 8/9（API < 29）的 `conscrypt-android`（[McApplication.kt#L238](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/McApplication.kt#L238) 已注明 API >= 29 不调用），且纯 Java/PHP 用户也必须随主包下载 `4.29 MiB` 的 BDS Box64 转译包。
- **修复方案**：
  1. 在 `McApplication.onTrimMemory(level)`（针对 `TRIM_MEMORY_UI_HIDDEN` / `TRIM_MEMORY_BACKGROUND`）中释放 `SkinRepository` 缓存的主题背景 `ImageBitmap` 与毛玻璃离屏纹理，回到前台时再按需异步解码，压低纯后台常驻 PSS。
  2. 建立 Release（或 Profileable）构建下的内存/冷启动回归门禁，消除 Debug 包 `77 MB` `.dex mmap` 造成的基线噪声。
  3. 将 `assets/box64/` 合并到 `BdsEnvironmentManager` 的按需环境下载流程（非 BDS 用户免下载），并评估按 Android API 版本分包或按需下发 `conscrypt` 原生库。
- **预期收益**：退后台释放图像/GPU 纹理缓存可压低空闲与挂机时的 App PSS；移出 Box64 与 Conscrypt 后，Release APK 可从 `12.99 MiB` 缩减约 `5.35 MiB`（降幅约 41%）。
- **改动风险**：Box64 改为按需下载后，首次初始化 BDS 需要联网下载约 `4.3 MiB`；退后台释放纹理缓存后，切回 App 首帧可能出现短暂异步重载闪烁，需保留占位底色平滑过渡。

---

## 5. 正常、不需要动的指标

以下实测指标均表现良好或已在代码层完成合理优化，**本轮之后无需改动**：

1. **冷启动速度（`TotalTime` 中位数 `977 ms`，`WaitTime` 中位数 `978 ms`）**：
   - 在 Debug 包（未开 R8、带 StrictMode 与调试检查）条件下仍显著低于 `< 1.5 s` 阈值（全部 5 次均在 `965–1006 ms`）。
   - [McApplication.kt#L167-L328](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/McApplication.kt#L167-L328) 已将崩溃补传、主题预热、BDS 存储探测、通知通道与配置迁移全部异步化到 IO 协程，[MainActivity.kt#L50](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/MainActivity.kt#L50) 及时切换启动主题且 [McApp.kt#L113](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/McApp.kt#L113) 配合 `ReportDrawn()`，启动链路健康，不需要动。
2. **开服 10 分钟峰值内存（常规峰值 `711.50 MiB`，启动瞬时最高 `738.01 MiB`）**：
   - Fabric 1.21.1（配置 `-Xmx2048m`）+ 宿主 App 双进程合并 PSS 远低于 `< 1.2 GB` 阈值，10–30 分钟稳态约 `643.5–690.3 MiB`。
   - [JvmLaunchCommandBuilder.kt#L83-L89](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/runtime/JvmLaunchCommandBuilder.kt#L83-L89) 使用 `-XX:+UseSerialGC`、`-Xss768k` 与 `libheaptagfix.so` 已经有效控制了手机端 JVM 内存占用，不需要改动 JVM 参数。
3. **Release APK 的 `dex`（`3.78 MiB`）与 `res/resources.arsc`（`1.05 MiB`）体积**：
   - [app/build.gradle.kts#L38-L44](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/build.gradle.kts#L38-L44) 已通过 `localeFilters` 裁剪 80+ 种系统冗余语言且仅打包 `arm64-v8a`，[proguard-rules.pro](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/proguard-rules.pro) 已开启精确 R8 裁剪与资源压缩，基础代码与资源体积控制合理，不需要动。
4. **App 空闲期 `Native Heap`（中位数 `19.32 MiB`，`19,724–19,864 KB`）与停服锁释放配对**：
   - 空闲阶段原生堆平稳无爬升，且停服退出时（`16:30:34`）观测到 `REL MineServeMobile::McWake` 正常配对释放，[McForegroundService.kt#L698-L745](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/service/McForegroundService.kt#L698-L745) 的 `lockGuard` 并发保护有效，不需要动。

---

## 6. 修复后 Release 真机复测与前后对比（2026-12-12）

完成 **问题 1（终端渲染重构）**、**问题 2（合规保活锁策略与厂商后台引导）**、**问题 3（退后台缓存裁剪 + `box64` 外置托管至 [minexa-bds-assets](https://github.com/lovehutaocute/minexa-bds-assets) `v0.4.5-20261024`）** 后，于同一台真机 **iQOO Neo11（V2520A，Android 17 SDK 37，120/144Hz 显示）** 上重新执行 Release 构建（`Minexa-arm64-v8a-release.apk`，`versionCode=70`）与全量复测：

### 6.1 核心指标前后对比

| 指标 | 修复前基线（Debug 运行时 / 原 Release APK） | 修复后实测（新 Release APK） | 变化 / 是否达标 |
| :--- | :--- | :--- | :--- |
| 冷启动 `TotalTime` | `977 ms`（`965–1006 ms`，Debug） | **`138 ms`**（`131–144 ms`，Release 5 轮） | **-85.9%**（远优于 `< 1.5 s`） |
| 冷启动 `WaitTime` | `978 ms`（`967–1008 ms`，Debug） | **`141 ms`**（`133–145 ms`，Release 5 轮） | **-85.6%**（达标） |
| Release APK 体积 | `13,621,252 B (12.99 MiB)` | **`9,263,432 B (8.83 MiB)`** | **-4,357,820 B (-32.0%)** |
| APK `assets/` 占用 | `4,905,460 B (36.1%)` | **`403,359 B (4.35%)`** | **-91.8%**（`box64.xz`/`x86libs.tar.xz` 托管至 `minexa-bds-assets` 并强制 SHA-256 校验） |
| 前台无刷屏空闲 `TOTAL PSS` | `194,441 KB (189.88 MiB)`（峰值 `212,218 KB`） | **`91,340 KB (89.20 MiB)`** | **-53.0%** |
| 退后台（`onTrimMemory`）`Graphics` / `PSS` | `Graphics 38,376 KB` / `PSS 194,441 KB` | 前台即降 `89.20 MiB`；退后台 `t=3s` 降至 `53,171 KB (51.92 MiB)`；预热版本 `20–35s` 稳态 `Graphics = 384 KB`、`PSS = 59,954–59,975 KB (58.55–58.57 MiB)`；`5m` 空闲无服可被系统回收至 `0 KB` | **`Graphics -99%`，远低于 `< 200 MB`** |
| 终端 `1000 行/秒` 掉帧率 | **`91.03%`**（`89.16%–91.03%`），`P50 = 34 ms`，`Slow UI thread = 71` | **`0.00%`**（3 轮：`0.00% / 0.00% / 0.31%`），`P50 = 5 ms`、`P99 = 8 ms`、`GPU = 3 ms`、`Slow UI thread = 0–1` | **从 91.03% 降至 0.00%（达标 `< 5%`）** |
| 终端 `1000 行/秒` 压测内存峰值增量 | `PSS +20.40 MiB` / `Java Heap +19.87 MiB` | `PSS +6.45 ~ +7.48 MiB`（`+6,607 ~ +7,655 KB`） / `Java Heap +6.36 ~ +7.09 MiB` | **尖峰降幅 ~66%**（压测结束回落至 `108,919–114,573 KB`） |
| 亮屏空服 `McWifi`（`FULL_LOW_LATENCY`） | `579.126 s`（亮屏全时段空持 `98.1%`） | 空服 & 无隧道 **`0 ms`**（0 次申请）；开启 `STUN` 隧道瞬间精确持锁（`35 -> 36`），停服配对释放（`36/36`） | **按需持锁验证通过** |
| 待机空载周期闹钟与冻结提醒 | 冷启 3s 后即挂常驻心跳闹钟；无开服前白名单引导 | 空载 `NO_IDLE_HEARTBEAT_ALARM` / `NO_IDLE_MCWAKE`；已接入 [DashboardScreen.kt](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/screens/DashboardScreen.kt) AOSP 电池豁免前置检查与厂商「自启动 / 后台高耗电」次级引导 | **合规保活链就绪** |

### 6.2 各修复项真机明细与验证状态

1. **终端 1,000 行/秒（`PtyTerminalView` + `TerminalBuffer` +自适应 `33ms` 刷新，3 轮实测）**：
   - 演进验证（同一台 120/144Hz 真机）：仅修 `LazyColumn key=id` + 数组化 `TerminalBuffer` 时掉帧由 `91.03%` 降至 `46.41%`（`P50=18 ms`，`40` 个 Compose `Text` 仍阻塞绘制）；改为硬件加速纯 `Canvas` 视口 [PtyTerminalView.kt](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/terminal/PtyTerminalView.kt) 后 `Slow UI thread` 降至 `0–1`；进一步加入突发态 `33ms` 自适应刷新与不透明表面标记（`isOpaque`）消除 GPU `200ms` 间歇休眠唤醒延迟后，3 轮实测分别为：
     - Trial 1（`14,691 ms`，`1,021.0 行/秒`）：`327` 帧，`0` 掉帧（`0.00%`），`P50/P90/P99 = 5/8/8 ms`，`GPU 50th/90th = 3/3 ms`。
     - Trial 2（`14,880 ms`，`1,008.1 行/秒`）：`320` 帧，`0` 掉帧（`0.00%`），`P50/P90/P99 = 5/7/8 ms`，`PSS +7,655 KB` / `Java Heap +7,264 KB`。
     - Trial 3（`14,950 ms`，`1,003.3 行/秒`）：`326` 帧，`1` 掉帧（`0.31%`），`P50/P90/P99 = 5/7/8 ms`，`PSS +6,607 KB` / `Java Heap +6,516 KB`（完成后回落至 `108,919 KB`）。
2. **`McWifi` 按需持锁与 OriginOS 边界说明**：
   - `PvP-Lite` 0 人无隧道开服：`McWake` 在启动 `<1s` 内获取，`McWifi` 保持 `0` 持锁；切换至 `网络 -> STUN` 启动穿透拿到公网地址 `113.137.124.105:60947` 时，系统立即记录 `WifiLock{MineServeMobile::McWifi type=4 uid=10754}`（`35 -> 36`），停止服务后 `McWifi`（`36/36`）与 `McWake` 全部配对释放。
   - **OEM 限制备注**：在 iQOO / OriginOS 上即使完成 AOSP `deviceidle whitelist`（Bucket `5`），仍需用户在系统设置手动允许「自启动 / 后台高耗电」，否则系统 `vivo_freezer` 仍会在熄屏约 `6s` 后冻结进程；已在 [DashboardScreen.kt](file:///c:/Users/DELL/Desktop/AI/VSCode2/MCServerManager/app/src/main/java/com/mineserve/mobile/ui/screens/DashboardScreen.kt) 新增厂商后台引导条，不采用任何黑产保活手段。
3. **GitHub 资源托管与 Release 产物校验**：
   - 已创建公开仓库 `https://github.com/lovehutaocute/minexa-bds-assets` 与 Release `v0.4.5-20261024`，托管 `box64.xz`（`3,322,988 B`，SHA-256 `b0843f9b...`）、`x86libs.tar.xz`（`1,179,144 B`，SHA-256 `7215d094...`）与 `box64.box64rc`（`30,283 B`），客户端接入 5 路 HTTPS 镜像（`cdn/fastly/gcore.jsdelivr.net` + `GitHub Release` + `GitHub Raw`，均实测 HTTP `200`）并在落盘后执行 SHA-256 与 ELF 架构校验；`libconscrypt_jni.so`（`1.05 MiB`）因需支撑 `minSdk=26`（Android 8/9）TLS 1.3 源访问而保留。
4. **单元测试与静态检查**：
   - 最终代码运行 `:app:testDebugUnitTest --rerun-tasks --no-daemon`：`151` 个测试集 / `1,250` 条用例中 **`1,241` 通过、`0` 失败、`0` 错误**（`9` 条需 `-DbdsCompat=live` / `-DbdsMatrix` 联网参数或离线 `x86libs.tar.xz` 样本的可选用例按 `assumeTrue` 跳过）。
