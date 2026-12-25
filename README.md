# AE2 Toolkit · AE2 通用工具箱

<p align="center">
  <strong>All-in-One Applied Energistics 2 Diagnostics, Operations & Universal Multiblock Builder for NeoForge 1.21.1</strong><br>
  <strong>面向 Minecraft 1.21.1 (NeoForge) 的全能 AE2 网络诊断、运维管理与通用多方块构筑套件</strong>
</p>

<p align="center">
  <a href="#中文文档">🇨🇳 中文文档</a> ·
  <a href="#english-documentation">🇺🇸 English Documentation</a> ·
  <a href="docs/INTEGRATION_API.md">🔌 开放接口文档 / Open Integration API</a> ·
  <a href="CHANGELOG.md">📋 Changelog</a> ·
  <a href="docs/PERF.md">⚡ 性能报告 / Benchmarks</a>
</p>

---

## 中文文档

### 1. 项目简介

**AE2 Toolkit（AE2 通用工具箱，`mod_id: ae2toolkit`）** 是一款为 **Applied Energistics 2 (19.2+)** 及大型科技整合包打造的轻量级、高可靠、全面开放扩展的通用工具模组。它提供两大核心工具与一套完整的开发者/整合包开放接口：

1. **ME 诊断仪 (`ae2toolkit:diagnostic_tool`)**：
   - **网络体检与卡顿定位**：实时统计每个 AE2 设备及任意模组方块实体的平均耗时（µs/t）、峰值耗时、运行频率、反复启停震荡分（Oscillation）、IO 吞吐与待机耗电；内置 **200 µs/tick 服务端切片预算**，大型 500+ 节点网络平均开销仅 ~0.013 ms/tick。
   - **单机与多方块深度详情 (`MachineDetailScreen`)**：右键任意 AE2 节点或普通机器即可查看性能评级、实时指标、完整 NBT；面对多方块时自动识别结构尺寸与成型状态，将同类组件折叠聚合展示并支持一键展开。
   - **自动合成卡单诊断（11 条内置规则 + 可扩展）**：自动检测合成 CPU 长时间无进展，精准定位根因（区块未加载 / 供应器离线 / 样板损坏 / 无目标容器 / 目标已满 / 阻挡锁死 / 发料堵塞 / 缺原料 / 成品未回流 / 目标机器没电 / 兜底状态），支持一键 3D 框选定位与沿 ME 线缆的 BFS 寻路指引线。
   - **P2P 逻辑管理面板**：按频段与类型聚合全网 P2P 隧道，支持持久化自定义名称（自动同步至 Jade）、缺失输入/输出/缺频道/跨维度异常标记，以及 3D 贝塞尔曲线连线预览。
   - **全网样板审计与安全批量换料**：扫描全网失效样板，构建 1000+ 样板级别的毫秒级上下游依赖图与死循环检测；支持按全网 / 依赖结果 / 勾选范围批量替换样板原料（含 `#tag`），先 **Dry-Run 预览对比**，执行前**自动持久化备份**，随时可用 `/ae2toolkit pattern undo <batchId>` 字节级原子回滚。
   - **报告导出 & Jade 集成**：`/ae2toolkit report` 导出 Markdown + JSON 双格式运维报告；Jade 提示条实时显示五级负载评级（流畅 / 轻载 / 中载 / 高载 / 过载）、多方块信息与 P2P 名称。

2. **ME 多方块构筑器 (`ae2toolkit:multiblock_builder`)**：
   - **海量多方块零代码自动发现**：自动采集并支持主流 AE2 生态与大型科技模组多方块，同时支持数据驱动 JSON 与 Java 开放 API 扩展。
   - **高帧率 3D 交互预览**：支持 `构筑前 / 构筑后 / 通电效果` 三态切换、`全部 / 仅单层 / 逐层加` 三模式分层切面、鼠标拖拽旋转/平移/最高 `8.0×` 缩放、悬浮 3D 方块信息卡片，以及**构筑前 3D 预览右键白名单换方块**（支持 `同类全部 ⇄ 仅此单格` 切换，直接修改外壳/仓口/线圈并同步至投影、库存对比与实际建造）。
   - **参数化动态蓝图**：对 AE2 合成 CPU、ME 控制器框架、生态 AE (NeoEcoAE)、高级 AE、扩展 AE、闪电科技、万象构序、通用机械、极限反应堆、气动工艺等支持尺寸/等级/仓口实时调整。
   - **真实贴图 GPU VBO 世界投影**：常规与大型结构走完整 `ModelBlockRenderer` 与全量邻居虚拟世界，完美支持 **Sodium + Iris + Continuity / Athena CTM 连接纹理**；超巨型结构（如 `235×121×235` 双星调度中枢）自动启用 6 面真实图集 VBO 编译，彻底告别纯色方块；支持 `10%~100%` 透明度调节、`Alt+滚轮` 沿视线微调（`Shift×5`）、`R` 旋转 90°、`X` 清除与搭建完成自动关闭投影。
   - **严格 AE 链接、工具库与无线自动连网**：仅允许通过 ME 无线访问点绑定 AE 网络；生存模式严格校材与扣料；内置 **18 格工具库** 托管特定模组搭建器/工程师锤/神秘学粉笔与仪式挎包，建后自动调用已绑定的 AE 无线连网卡/权柄完成无线连网。
   - **安全一键拆除**：右键已建多方块或点击构筑器内「一键拆除」，自动识别控制器及无控制器多方块，拆除前安全提取容器与样板内全部物品，一键回收至 **AE 网络 ⇄ 玩家背包**，绝不吞物。
   - **6 套 UI 主题 & 自由拖动设置**：顶栏 `⚙ 设置` 支持实时切换 6 套配色主题（曜石黑 / 雪原白 / 量子蓝 / 翡翠绿 / 琥珀金 / 绯红核）及全屏自由拖动投影信息浮窗。

---

### 2. 合成配方与快捷操作

| 物品 | 物品 ID | 合成配方 | 主要用法 |
| :--- | :--- | :--- | :--- |
| **ME 诊断仪** | `ae2toolkit:diagnostic_tool` | `AE2 网络工具` + `赛特斯石英水晶` + `逻辑处理器` | 右键机器：单机/多方块详情；`Shift + 右键`：ME 网络列表；右键空气 / 按 `X`：清除指引线 |
| **ME 多方块构筑器** | `ae2toolkit:multiblock_builder` | `1× #minecraft:logs` + `4× minecraft:stick` | 右键空气/地面：打开构筑器界面；右键已建多方块：打开一键拆除；`Shift + 右键` ME 无线访问点（或放入绑定槽）：绑定 AE 网络 |

#### 常用按键
- `X`（可改键）：清除世界指引线 / 多方块全息投影
- `R`（可改键）：顺时针旋转世界投影 90°
- `Alt + 滚轮`（手持构筑器，投影激活时）：沿当前视线微调投影锚点位置（按住 `Shift` 每次 5 格）
- 构筑器 3D 预览区：左键旋转 · 中键/`Shift+左键` 平移 · 滚轮缩放 · `Shift+滚轮` 切层 · 构筑前右键点击方块弹出合法替换白名单 · `E` 键快速关闭任意界面

---

### 3. 命令参考 (`/ae2toolkit`)

| 命令 | 权限 | 说明 |
| :--- | :---: | :--- |
| `/ae2toolkit grids` | 玩家/OP | 列出当前可访问的所有活跃 ME 网络 |
| `/ae2toolkit top <tick\|max\|freq\|osc\|io\|power> [gridId\|all] [limit]` | 玩家/OP | 查看指定维度的卡顿/高负载节点排行榜（带可点击坐标与 `[定位]`） |
| `/ae2toolkit locate <gridId> <x> <y> <z>` | 玩家 | 在世界中 3D 高亮并生成路径指引线定位指定节点 |
| `/ae2toolkit report [gridId\|all] [seconds]` | OP | 持续采样并导出 Markdown + JSON 诊断报告至 `ae2toolkit/reports/` |
| `/ae2toolkit self` | OP | 查看 AE2 Toolkit 自身每 tick 耗时、预算切片与 Mixin 挂载状态 |
| `/ae2toolkit pattern backups` | 玩家/OP | 列出当前存档的样板批量替换备份记录 |
| `/ae2toolkit pattern undo <batchId>` | 玩家/OP | 原子撤销指定批次的样板批量替换（若目标槽位已被外部修改则安全中止） |

---

### 4. 已适配与自动发现模组生态

- **AE2 核心与附属**：Applied Energistics 2、ExtendedAE、ExtendedAE Plus、AdvancedAE、NeoEcoAE、AE2 Lightning Tech (`ae2lt`)、AE2 Gravity Tech (`ae2_gvt`)、AE2 Lunyi (`ae2_lunyi`)、AE2 More Machines (`ae2mm`)、AE2 TimeSpace (`ae2ts`)、AE2WTLib、MEGA Cells、BiggerAE2
- **主流科技与魔法多方块**：Oritech、Mekanism (+ Generators / Extras)、Extreme Reactors (`bigreactors`)、PneumaticCraft、Immersive Engineering、Draconic Evolution、Occultism、OmniSequence (`molecularmanipulator`)、UFO、Dyson Cube Project
- **通用框架零代码自动发现**：Modular Machinery Reborn (`mmreborn`)、CustomMachinery (`custommachinery`)、Modern Industrialization (`modern_industrialization`)、Multiblocked2 (`mbd2`)、AnvilCraft (`anvilcraft`)、Patchouli、Modonomicon
- **渲染与辅助生态**：Sodium、Iris、Continuity、Athena、Jade、JEI、GuideME

---

### 5. 配置文件

- **服务端配置**（`world/serverconfig/ae2toolkit-server.toml`）：采样周期、每 tick 耗时预算（默认 `200 µs`）、分页大小、操作距离限制、OP/网络权限策略、报告导出目录等。
- **客户端配置**（`config/ae2toolkit-client.toml`）：UI 主题（6 套可选）、世界投影透明度（`10%~100%`）、搭建完成后自动关闭投影、投影浮窗开关与归一化屏幕坐标、外框/阻挡红框开关、3D 预览默认自转与悬浮方块卡片开关。

---

### 6. 开发者与整合包开放接口

AE2 Toolkit 为模组开发者、整合包作者与 KubeJS / 数据包作者提供极高自由度的开放扩展能力：

- **零代码 JSON 蓝图**：只需在 `data/<namespace>/ae2toolkit/multiblocks/*.json`（支持数据包 / KubeJS / 模组 JAR）放置 JSON，即可完整接入构筑器、合法替换白名单（`#tag` / `alternatives` / `replaceGroups`）、必需工具（`requiredItem`）与 3D 构筑后/通电外观映射（`previewAfter` / `previewPowered`），`/reload` 即刻生效。
- **Java 开放 API (`com.ae2toolkit.api.Ae2ToolkitApi`)**：提供 **13 项**线程安全扩展与查询接口（静态/流式蓝图注册、参数化可配置多方块、合法替换白名单、3D 预览状态变换器、建造前置校验器、必需工具规则、无线 AE 自动连网处理器、建后回调、拆除前置/后置钩子、只读蓝图目录查询、多方块诊断器、单机详情贡献器、自定义合成卡单规则）。

👉 **完整中英双语接口文档与示例代码请查阅：[docs/INTEGRATION_API.md](docs/INTEGRATION_API.md)**

---

### 7. 从源码构建

环境要求：**Java 21**、Minecraft `1.21.1`、NeoForge `21.1.262`。

1. 将必需依赖 JAR 放入项目根目录的 `libs/` 文件夹（`libs/*.jar` 已被 `.gitignore` 忽略）：
   - 必需：`appliedenergistics2-19.2.18.jar`、`guideme-21.1.19.jar`
   - 可选编译依赖（用于兼容模块编译）：`ExtendedAE`、`Glodium`、`extendedae_plus`、`neoecoae`、`Jade`、`ae2wtlib`（具体文件名见 [`build.gradle`](build.gradle)）
2. 运行测试、GameTest 与打包：
   ```bash
   ./gradlew test runGameTestServer build --no-daemon
   ```
3. 构建产物与 Releases 文件说明：

| 文件名 | 适用人群 | 说明 |
| :--- | :--- | :--- |
| **`ae2toolkit-<version>.jar`** | **普通玩家 / 整合包 / 服务端** | 模组正式运行包，直接放入游戏目录的 `mods/` 文件夹即可使用。 |
| **`ae2toolkit-<version>-sources.jar`** | **模组开发者（玩家无需下载）** | Java 源码附件包（不含已编译 `.class` 文件，放入 `mods/` 不会被游戏加载）；供第三方开发者在 IDEA / Eclipse 中关联，调用 `Ae2ToolkitApi` 等开放接口时直接查看源码、参数名与中英双语 Javadoc 注释。 |

---

### 8. 许可协议

本项目采用 **[MIT + No Capture License (MITNC-1.1)](LICENSE)**（`SPDX-License-Identifier: LicenseRef-MITNC-1.1`）发布。

---

---

## English Documentation

### 1. Overview

**AE2 Toolkit (`mod_id: ae2toolkit`)** is an all-in-one diagnostics, network operations, and universal multiblock building suite for **Applied Energistics 2 (19.2+)** on **Minecraft 1.21.1 (NeoForge)**. It ships with two signature tools and an extensive open developer/modpack API:

1. **ME Diagnostic Tool (`ae2toolkit:diagnostic_tool`)**:
   - **Network Health & Lag Profiling**: Tracks per-node average tick time (µs/t), peak tick time, run frequency, oscillation/toggle churn, I/O rate, and idle power across AE2 nodes and arbitrary modded BlockEntities. Protected by a strict **`200 µs/tick` server slice budget** (~0.013 ms/tick avg on a 500-node network).
   - **Single-Machine & Multiblock Inspector (`MachineDetailScreen`)**: Right-click any AE2 or modded machine to inspect live performance ratings and full NBT data. Multiblocks automatically report dimensions, formation status, and folded component summaries.
   - **Autocrafting Stuck Doctor (11 Built-in Rules + Extensible API)**: Detects stalled crafting CPUs and pinpoints root causes (`CHUNK_UNLOADED`, `PROVIDER_OFFLINE`, `PATTERN_INVALID`, `NO_TARGET`, `TARGET_FULL`, `BLOCKING_LOCKED`, `SEND_BUFFER_STUCK`, `MISSING_INGREDIENT`, `NO_RETURN`, `MACHINE_IDLE`, `UNKNOWN`) with one-click 3D world highlights and BFS cable path guides.
   - **P2P Tunnel Logical Manager**: Groups P2P tunnels by frequency and type, supports persistent custom names (synced to Jade), flags missing inputs/outputs/channels/cross-dimension links, and renders 3D Bezier link previews in world.
   - **Pattern Auditor & Transactional Batch Replace**: Audits invalid/broken patterns, builds millisecond-grade dependency trees and cycle detection across 1,000+ patterns, and performs safe bulk ingredient replacement (including `#tag` sources) with **Dry-Run diff preview**, automatic persistent backup, and atomic rollback via `/ae2toolkit pattern undo <batchId>`.
   - **Report Export & Jade Integration**: Export Markdown + JSON diagnostic reports via `/ae2toolkit report`; Jade HUD tooltips show 5-tier lag ratings, multiblock info, and P2P names.

2. **ME Multiblock Builder (`ae2toolkit:multiblock_builder`)**:
   - **Zero-Code Multiblock Auto-Discovery**: Automatically discovers multiblocks across the AE2 ecosystem and major tech/magic mods, plus data-driven JSON and Java API blueprints.
   - **Interactive 3D Preview**: Switch between `Pre-Build`, `Formed`, and `Powered` visual states; slice layers in `All`, `Single`, or `Stack` mode; orbit, pan, zoom up to `8.0×`; hover any voxel for an info card; and **right-click any block in Pre-Build 3D preview to swap it** using a per-multiblock legal whitelist (`All Same` or `Single Pos`), synced live to world projection, stock checks, and server placement.
   - **Parametric Configurable Blueprints**: Customize dimensions, storage/tier upgrades, co-processors, and hatches live for AE2 Crafting CPUs, ME Controller frames, NeoEcoAE, AdvancedAE, ExtendedAE, AE2LT, OmniSequence, Mekanism, Extreme Reactors, PneumaticCraft, and third-party API blueprints.
   - **Real-Texture GPU VBO World Projection**: Uses full `ModelBlockRenderer` + neighbor-aware `BlueprintVirtualLevel` for standard/large structures, preserving **Sodium + Iris + Continuity / Athena CTM** textures. Mega-structures (e.g., `235×121×235`) compile through a fast 6-face real-atlas VBO path instead of flat boxes. Includes `10%–100%` opacity control, `Alt + Scroll` nudging (`Shift×5`), `R` 90° rotation, `X` clear, and optional auto-clear on completion.
   - **Strict AE Linking, 18-Slot Tool Vault & Wireless Auto-Connect**: Links exclusively via ME Wireless Access Points, enforces strict survival material deduction, houses mod-specific tools/hammers/chalks/wireless linkers in an 18-slot Vault, and auto-connects placed AE machines wirelessly after construction.
   - **Safe One-Click Dismantle**: Right-click any built multiblock (with or without a controller) or trigger dismantle from the Builder UI. Safely extracts all container/pattern contents before removing blocks and recycles everything to your **ME Network** or **Player Inventory** with zero item loss.
   - **6 Live UI Themes & Drag-Anywhere HUD**: Open `⚙ Settings` from any screen to pick from 6 themes (Obsidian, Frost Light, Fluix Deep, Emerald CRT, Amber Forge, Crimson Core) and drag the Projection Info HUD anywhere on screen.

---

### 2. Crafting Recipes & Controls

| Item | Item ID | Recipe | Primary Usage |
| :--- | :--- | :--- | :--- |
| **ME Diagnostic Tool** | `ae2toolkit:diagnostic_tool` | `AE2 Network Tool` + `Certus Quartz Crystal` + `Logic Processor` | Right-click block: machine/multiblock detail; `Shift + Right-click`: ME network list; Right-click air / `X`: clear guides |
| **ME Multiblock Builder** | `ae2toolkit:multiblock_builder` | `1× #minecraft:logs` + `4× minecraft:stick` | Right-click air/terrain: open Builder UI; Right-click multiblock: One-Click Dismantle; `Shift + Right-click` ME Wireless Access Point (or use link slot): link ME network |

#### Key Controls
- `X` (configurable): Clear active guide lines and world multiblock projection
- `R` (configurable): Rotate active world projection 90° clockwise
- `Alt + Mouse Wheel` (holding Builder while projection is active): Nudge projection anchor along look direction (`Shift` = 5 blocks)
- Builder 3D Preview: Left-drag orbit · Middle-drag / `Shift+Left-drag` pan · Scroll zoom · `Shift+Scroll` slice layer · Right-click block in Pre-Build mode to swap via whitelist · `E` closes any screen

---

### 3. Commands (`/ae2toolkit`)

| Command | Permission | Description |
| :--- | :---: | :--- |
| `/ae2toolkit grids` | Player / OP | List all accessible active ME networks |
| `/ae2toolkit top <tick\|max\|freq\|osc\|io\|power> [gridId\|all] [limit]` | Player / OP | Top-N nodes by selected metric with clickable coordinates & `[Locate]` |
| `/ae2toolkit locate <gridId> <x> <y> <z>` | Player | Highlight node in 3D world with path guide |
| `/ae2toolkit report [gridId\|all] [seconds]` | OP | Sample grids and export Markdown + JSON reports to `ae2toolkit/reports/` |
| `/ae2toolkit self` | OP | Inspect AE2 Toolkit's own tick overhead, budget, and Mixin hook status |
| `/ae2toolkit pattern backups` | Player / OP | List saved batch-replace pattern backups |
| `/ae2toolkit pattern undo <batchId>` | Player / OP | Atomically revert a batch replacement (aborts safely if externally modified) |

---

### 4. Supported Mod Ecosystem

- **AE2 & Addons**: Applied Energistics 2, ExtendedAE, ExtendedAE Plus, AdvancedAE, NeoEcoAE, AE2 Lightning Tech (`ae2lt`), AE2 Gravity Tech (`ae2_gvt`), AE2 Lunyi (`ae2_lunyi`), AE2 More Machines (`ae2mm`), AE2 TimeSpace (`ae2ts`), AE2WTLib, MEGA Cells, BiggerAE2
- **Tech & Magic Multiblocks**: Oritech, Mekanism (+ Generators / Extras), Extreme Reactors (`bigreactors`), PneumaticCraft, Immersive Engineering, Draconic Evolution, Occultism, OmniSequence (`molecularmanipulator`), UFO, Dyson Cube Project
- **Auto-Discovered Frameworks (Zero Code)**: Modular Machinery Reborn (`mmreborn`), CustomMachinery (`custommachinery`), Modern Industrialization (`modern_industrialization`), Multiblocked2 (`mbd2`), AnvilCraft (`anvilcraft`), Patchouli, Modonomicon
- **Rendering & Utility**: Sodium, Iris, Continuity, Athena, Jade, JEI, GuideME

---

### 5. Open Developer & Modpack API

AE2 Toolkit is built for extensibility:

- **Zero-Code Data-Driven JSON Blueprints**: Drop JSON files in `data/<namespace>/ae2toolkit/multiblocks/*.json` (datapacks, KubeJS, or mod JARs) supporting `keys`, `layers`, `blocks`, `#tag`, `alternatives`, `replaceGroups`, `requiredItem`, `previewAfter`, and `previewPowered`. Reloads live with `/reload`.
- **Java Open API (`com.ae2toolkit.api.Ae2ToolkitApi`)**: Exposes **13** thread-safe extension and query points: static & provider blueprints, parametric configurable blueprints, replacement whitelists, 3D preview state transformers, pre-build validators, required tool rules, wireless AE auto-connect handlers, post-build hooks, dismantle hooks, read-only catalog queries, multiblock diagnostic providers, machine detail contributors, and custom crafting stuck rules.

👉 **Full Bilingual Integration Guide & Examples: [docs/INTEGRATION_API.md](docs/INTEGRATION_API.md)**

---

### 6. Building from Source

Requirements: **Java 21**, Minecraft `1.21.1`, NeoForge `21.1.262`.

1. Place required dependency JARs into `libs/` (excluded from Git via `.gitignore`):
   - Required: `appliedenergistics2-19.2.18.jar`, `guideme-21.1.19.jar`
   - Optional compile-only compatibility JARs: `ExtendedAE`, `Glodium`, `extendedae_plus`, `neoecoae`, `Jade`, `ae2wtlib` (see [`build.gradle`](build.gradle) for exact filenames)
2. Run JUnit tests, NeoForge GameTests, and build artifacts:
   ```bash
   ./gradlew test runGameTestServer build --no-daemon
   ```
3. Release Artifacts & Which File to Download:

| File | Audience | Description |
| :--- | :--- | :--- |
| **`ae2toolkit-<version>.jar`** | **Players / Modpacks / Servers** | Standard playable mod JAR — drop into your `mods/` folder. |
| **`ae2toolkit-<version>-sources.jar`** | **Mod Developers Only (not for `mods/`)** | Java source archive (contains no compiled `.class` files and is not loaded by Minecraft); attach it in IntelliJ IDEA / Eclipse when integrating with `Ae2ToolkitApi` to browse source code, parameter names, and Javadoc directly. |

---

### 7. License

Released under the **[MIT + No Capture License (MITNC-1.1)](LICENSE)** (`SPDX-License-Identifier: LicenseRef-MITNC-1.1`).
