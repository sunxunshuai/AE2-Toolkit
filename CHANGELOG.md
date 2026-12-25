# Changelog / 更新日志

## [1.0.1] - 2026-12-25

### 中文说明
- **许可协议切换**：切换至 **MIT + No Capture License (MITNC-1.1)**（`SPDX-License-Identifier: LicenseRef-MITNC-1.1`），并同步更新 `LICENSE`、`neoforge.mods.toml` 与 `README.md`。
- **龙之进化 (`draconicevolution`) 全面修复与增强**：
  - **龙之能量核心 (T1–T8)**：自动补齐四周能量核心稳定器（T1–T4 四向各 1 个单格稳定器，T1 现已正常显示；T5–T8 四向各 1 座 3×3 高级稳定器环，共 36 块）；搭建完成后自动成型全部稳定器环、设置目标等级、执行校验并**立即激活能量核心**；
  - **神龙反应堆 (`draconicevolution:draconic_reactor`)**：新增可配置蓝图（支持自定义稳定器距离 `4–7` 格与底部/顶部/上下双注入器位置）；修复 `RenderShape.INVISIBLE` 导致 3D 预览与世界投影不可见的问题，并在预览/投影与搭建后自动校准全部稳定器与能量注入器朝向指向核心并完成初始化。
- **沉浸工程 (`immersiveengineering`) 成型、命名与投影对齐修复**：
  - 修复 `UnionMultiblock`（如「挖掘机-斗轮」`excavator_demo`）搭建后因原生 `isBlockTrigger`/`createStructure` 恒返回 `false` 导致无法成型及子结构方块状态未旋转的问题，同时扩展至全 6 方向触发检测（兼容馈穿绝缘体等全部 24 个多方块）；
  - 统一规范全部 24 个沉浸工程多方块中文名称（如「挖掘机, 斗轮」→「挖掘机-斗轮」，补齐电弧炉/改良高炉/共振侦测器/广播塔/蓝图架/流体储罐/储物筒仓/馈穿绝缘体等）；
  - 修复沉浸工程「构筑后」世界投影整体偏离白色投影外框半个包围盒（以及 `UnionMultiblock` 边界填充偏移）的问题，补齐半透明投影透明度支持；
  - 修复沉浸工程「构筑后」3D 预览拖动绕角点旋转的问题，统一为严格围绕几何中心旋转并补齐统一工作室底色。
- **AE2: 更多机器 (`ae2mm`)「环子量」与原版量子环构筑后展示修复**：
  - 在 `BlueprintMeshCompiler` 中为 `QuantumBaseBlock[formed=true]` 注入精确的 `QnbFormedState(adjacentBridges, isCorner, isPowered)` `ModelData`，修复「环子量」构筑后外圈 8 格量子链接仓错误显示为量子环以及通电灯条与连接线缆缺失的问题。

### English Release Notes
- **License Update**: Switched to **MIT + No Capture License (MITNC-1.1)** (`SPDX-License-Identifier: LicenseRef-MITNC-1.1`) across `LICENSE`, `neoforge.mods.toml`, and `README.md`.
- **Draconic Evolution (`draconicevolution`) Fixes & Additions**:
  - **Energy Core (T1–T8)**: Automatically includes the 4 surrounding Energy Core Stabilizers (single stabilizers for T1–T4, fixing T1 visibility; four 3×3 Advanced Stabilizer rings = 36 blocks for T5–T8). On build completion, automatically forms the 3×3 rings, sets target tier, validates, and **immediately activates the core**.
  - **Draconic Reactor (`draconicevolution:draconic_reactor`)**: Added parametric configurable blueprint (stabilizer distance `4–7`, bottom/top/dual injector). Routed `RenderShape.INVISIBLE` Draconic Evolution BlockEntities through BER preview/projection rendering with auto-oriented components, and added automatic post-build component facing + reactor initialization.
- **Immersive Engineering (`immersiveengineering`) Formation, Naming & Alignment Fixes**:
  - Fixed `UnionMultiblock` structures (such as `excavator_demo`) failing to auto-form after placement by unwrapping and forming all sub-multiblocks across all 6 directions and rotating sub-part blockstates properly.
  - Standardized all 24 Immersive Engineering Chinese display names (`excavator_demo` → `挖掘机-斗轮`, plus `arcfurnace`, `improved_blast_furnace`, `chunk_loader`, `radio_tower`, `shelf`, etc.) and normalized comma-joined `UnionMultiblock` names to hyphenated format.
  - Fixed IE formed world projections being offset by half a bounding box from the wireframe outline (plus `UnionMultiblock` `rawMin` padding) and enabled alpha opacity support for translucent projections.
  - Fixed IE formed 3D GUI previews orbiting around a corner instead of their geometric center, matching Pre-Build preview feel and studio background.
- **AE2 More Machines (`ae2mm`) Reverse Quantum Ring & Vanilla Quantum Bridge Formed Preview Fix**:
  - Supplied exact `QuantumBridgeBlockEntity.FORMED_STATE` (`QnbFormedState`) `ModelData` during `BlueprintMeshCompiler` compilation so both Reverse Quantum Ring (`环子量`) and vanilla Quantum Bridge render glass link chambers, cables, and powered lights accurately in Formed and Powered modes.

---

## [1.0.0] - 2026-04-20

### 中文说明
- **正式发布 AE2 Toolkit（AE2 通用工具箱）v1.0.0**（Minecraft 1.21.1 / NeoForge / Applied Energistics 2 19.2+）。
- **ME 诊断仪 (`ae2toolkit:diagnostic_tool`)**：
  - 全网节点性能排行（平均耗时 / 峰值耗时 / 频率 / 反复启停震荡 / IO 吞吐 / 待机耗电），内置 `200 µs/tick` 服务端预算切片机制，零主线程卡顿；
  - 单方块与多方块右键详情页（`MachineDetailScreen`），支持完整多方块 NBT 读取与同类组件折叠聚合；
  - 11 条 AE2 自动合成卡单因果分析规则 + 一键 3D 高亮定位与 BFS 寻路指引线；
  - P2P 隧道逻辑管理面板（频段聚合、持久化命名、异常检测、3D 贝塞尔连线预览）；
  - 全网样板审计（失效检测、上下游依赖树、死循环检测）与事务性批量换料（Dry-Run 预览、自动备份、一键原子撤销 `/ae2toolkit pattern undo`）；
  - Markdown + JSON 双格式诊断报告导出（`/ae2toolkit report`）；
  - Jade 提示条集成（流畅 / 轻载 / 中载 / 高载 / 过载五级评级与多方块状态）。
- **ME 多方块构筑器 (`ae2toolkit:multiblock_builder`)**：
  - 60 FPS 动态 3D 立体手持模型（BEWLR 全息旋转核心）；
  - 三栏交互式构筑 UI：模组自动分类、搜索、3D 预览（构筑前 / 构筑后 / 通电效果）、分层视图（全部 / 仅单层 / 逐层加）、构筑前 3D 预览右键白名单换方块（同类全部 / 仅此单格）、参数化尺寸与等级配置、AE 库存对比 / 仅缺失 / 一键 JEI 书签；
  - 真实贴图 GPU VBO 世界全息投影（兼容 Sodium + Iris + Continuity / Athena 等 CTM 连接纹理；超大结构自动启用 6 面贴图快速 VBO 编译器，零纯色回退）；
  - 严格无线访问点 AE 链接 + 生存扣材 + 18 格工具库（托管特定模组搭建器、锤子、神秘学粉笔/挎包、AE2 无线连网卡/权柄自动连网）；
  - 多方块一键拆除（支持右键控制器 / 无控制器多方块，自动安全提取容器/样板内物品并回收至 AE 网络或玩家背包，绝不吞物）；
  - 精确修复方块朝向与楼梯/半砖/梯子几何状态放置与旋转（覆盖 `AEBaseBlock` 附属方块与全部主流科技模组）。
- **统一设置与主题系统**：
  - 6 套实时切换 UI 主题（曜石黑 / 雪原白 / 量子蓝 / 翡翠绿 / 琥珀金 / 绯红核）；
  - 投影透明度调节、搭建完成自动关闭投影、全屏自由拖动投影信息 HUD 等完整客户端设置持久化。
- **全面开放开发者与整合包接口 (`com.ae2toolkit.api.Ae2ToolkitApi` + JSON 蓝图)**：
  - 数据驱动 JSON 蓝图（`data/<ns>/ae2toolkit/multiblocks/*.json`，支持 `keys`/`layers`/`blocks`/`#tag`/`alternatives`/`replaceGroups`/`requiredItem`/`previewAfter`/`previewPowered`）；
  - 13 项线程安全 Java 开放 API（静态与可配置多方块注册、合法替换白名单、3D 预览状态变换器、建造前置校验器、必需工具规则、无线 AE 自动连网处理器、建后回调、拆除前置/后置钩子、只读蓝图目录查询、多方块诊断器、单机详情贡献器、自定义合成卡单规则、只读性能与多方块查询）。

---

### English Release Notes
- **Initial public release of AE2 Toolkit v1.0.0** for Minecraft 1.21.1 / NeoForge / Applied Energistics 2 19.2+.
- **ME Diagnostic Tool (`ae2toolkit:diagnostic_tool`)**:
  - Real-time ME network profiler (avg/max tick time, frequency, oscillation/churn score, I/O throughput, idle power) with a strict `200 µs/tick` server-side slice budget;
  - Right-click single-machine and multiblock inspector (`MachineDetailScreen`) with full multiblock NBT reading and folded component aggregation;
  - 11-rule AE2 autocrafting stuck doctor with 3D world highlights and BFS cable path guides;
  - P2P Tunnel logical manager (frequency grouping, persistent custom names, issue flags, 3D Bezier link visualization);
  - Network-wide Pattern Auditor (broken pattern checks, dependency tree, cycle detection) and transactional Batch Replace with Dry-Run diff, auto-backup, and atomic `/ae2toolkit pattern undo`;
  - Markdown + JSON diagnostic report export (`/ae2toolkit report`);
  - Jade HUD integration with 5-tier lag rating and multiblock summaries.
- **ME Multiblock Builder (`ae2toolkit:multiblock_builder`)**:
  - 60 FPS animated 3D handheld BEWLR model with floating holographic core;
  - 3-column interactive UI with auto mod categories, search, 3D preview (`Pre-Build` / `Formed` / `Powered`), layer slicing (`All` / `Single` / `Stack`), right-click voxel block replacement with per-multiblock whitelists (`All Same` / `Single Pos`), parametric size/tier config, AE stock diff, missing-only filter, and JEI bookmarking;
  - Real-texture GPU VBO world projection compatible with Sodium, Iris, Continuity, and Athena CTM (mega-structures automatically use fast 6-face atlas VBO compilation instead of flat colored boxes);
  - Strict Wireless Access Point AE linking, survival material consumption, 18-slot Tool Vault, wireless AE auto-connect, and one-click multiblock dismantling with safe container extraction to AE network or player inventory;
  - Exact blockstate orientation and stair/slab/ladder geometry handling across vanilla and AE2 addon blocks.
- **Unified Settings & Themes**:
  - 6 live-switchable UI themes (Obsidian, Frost Light, Fluix Deep, Emerald CRT, Amber Forge, Crimson Core);
  - Projection opacity slider, auto-clear projection on build completion, and drag-anywhere Projection Info HUD.
- **Comprehensive Open Developer & Modpack API (`com.ae2toolkit.api.Ae2ToolkitApi` + Data-Driven JSON)**:
  - Zero-code JSON blueprints (`data/<ns>/ae2toolkit/multiblocks/*.json`) with `keys`, `layers`, `blocks`, `#tag`, `alternatives`, `replaceGroups`, `requiredItem`, `previewAfter`, and `previewPowered`;
  - 13 thread-safe Java API extension & query points covering multiblock registration, parametric blueprints, preview transformers, pre-build validation, tool requirements, wireless auto-connect, post-build hooks, dismantle hooks, catalog queries, multiblock diagnostics, machine detail contributors, and custom crafting stuck rules.
