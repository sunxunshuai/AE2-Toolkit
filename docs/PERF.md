# AE2 Toolkit 性能自检、内存泄漏审计与压测报告

> 记录 AE2 Toolkit（`ae2toolkit` 1.0.0）在基准测试、GC 泄漏验证、实机 NeoForge GameTest 与可选兼容组合下的性能与稳定性结果。

---

## 1. 测试环境

| 项目 | 版本 / 规格 |
| :--- | :--- |
| 操作系统 | Windows 10 (amd64) |
| JVM | Oracle Java HotSpot 64-Bit Server VM `21.0.9+7-LTS-338` |
| Minecraft / NeoForge | Minecraft `1.21.1` / NeoForge `21.1.262` (ModDevGradle `2.0.80`) |
| 必需依赖 | Applied Energistics 2 `19.2.18`、GuideME `21.1.19` |
| 可选兼容实测组合 | ExtendedAE `1.21-2.2.41-neoforge` (+ Glodium `2.2`)、Jade `15.10.6+neoforge`（另已完成 NeoEcoAE `21.2.9` 与 ae2wtlib `19.5.1` 编译及无依赖隔离测试） |
| 默认预算配置 | `tickBudgetMicros = 200`（0.2 ms/tick）、`sampleIntervalTicks = 20`、`pageSize = 200` |

---

## 2. 性能基准测试结果（JUnit 5）

测试类：[MemoryLeakAndBudgetBenchmarkTest.java](../src/test/java/com/ae2toolkit/perf/MemoryLeakAndBudgetBenchmarkTest.java)、[DependencyGraphTest.java](../src/test/java/com/ae2toolkit/module/pattern/DependencyGraphTest.java)

| 指标项 | 目标阈值 | 实测结果 | 判定 |
| :--- | :--- | :--- | :---: |
| 500 节点 / 100 tick 分片采集（`TickBudget` 200 µs 预算 + 震荡分计算）平均每 tick 耗时 | `≤ 0.3000 ms/tick` | **0.0132 ms/tick** | ✅ 远低于阈值（约 1/22） |
| 同上 100 tick 内单 tick 峰值耗时 | 受预算控制且可延后分片 | **0.2278 ms/tick**（`deferred = 5` 次跨 tick 续跑） | ✅ 正常触发分片让出 |
| 3 路并发 500 节点健康排行（`HealthRanking.filterAndSort`，模拟 3 玩家同时打开体检页） | 亚帧级无主线程卡顿 | **3.180 ms**（全 3 路合计，每 40 tick 推送一次） | ✅ 达标 |
| 1000 张样板依赖图构建 + 缺失生产者扫描 + 环检测 + 3 层上下游查询 | `< 200 ms` | **2.643 ms**（`DependencyGraphTest` 单项 18 ms 含类加载与预热） | ✅ 远低于阈值（约 1/75） |
| 弱引用 GC 回收测试（3 个合成网络 × 10 节点拆毁后回收） | 全部追踪计数归零 | **50 ms** 内 `GridRegistry` / `IoCounters` / `PatternIndex` / `TickCollector` 全部归 `0` | ✅ 无泄漏 |

---

## 3. 内存泄漏专项审计

对 `core/` 与 `module/` 全量数据结构执行强引用审查（禁止强引用 `IGrid` / `IGridNode` / `BlockEntity` / `Level` / `ServerPlayer`）：

| 模块 | 数据结构与生命周期机制 | 审计结论 |
| :--- | :--- | :---: |
| `GridRegistry` | `WeakHashMap<IGrid, Integer>` + `ReferenceQueue`（`IdGridRef`）+ `purgeStale()` + `clearOnServerStop()` | ✅ 通过 |
| `TickCollector` | `pendingNodes` 仅持有 `WeakReference<IGrid>` / `WeakReference<IGridNode>`，停服清空 | ✅ 通过 |
| `IoCounters` | `WeakHashMap<IGridNode, NodeMetrics>`（仅原始数组）；`WeakHashMap<MEInventoryHandler, WeakReference<IGridNode>>` 打破存储总线环引用；`ThreadLocal<long[16]>` 无对象持有 | ✅ 通过 |
| `SnapshotSubscriptionManager` | `ConcurrentHashMap<UUID, Subscription>`（仅 UUID 与不可变 `RequestPayload`），断线/关窗/停服清理并置空 `serverRef` | ✅ 通过 |
| `ReportSessionManager` | 仅保存 UUID/字符串/原始统计，异步写盘仅读不可变 `CapturedReport`，完成与停服清理 | ✅ 通过 |
| `CraftWatcher` | `WeakHashMap<ICraftingCPU, CpuTrackState>`（仅存不可变诊断快照）；`sendBufferStreaks` 上限 2048 且 60 秒定期淘汰过期项 | ✅ 通过 |
| `P2PScanner` / `P2PNameStore` | 扫描器无状态；`P2PNameStore` 为主世界 `SavedData`（仅 `String -> String`） | ✅ 通过 |
| `PatternIndex` | `WeakHashMap<IGrid, CacheEntry>`；**审计修复**：补齐 `Ae2Toolkit.onServerStopping` 调用 `PatternIndex.clearOnServerStop()`，并修复 `pendingFutures` 在任务极快完成或被队列淘汰时的残留清理 | ✅ 已修复并通过 |
| `BatchReplaceOp` / `PatternBackupStore` | 预演缓存 LRU 上限 16、TTL 5 分钟且仅存不可变记录与 NBT（不存 `IGrid`/`ItemStack`）；备份持久化上限 32 批次 FIFO | ✅ 通过 |
| `StressNetworkBuilder` | 仅在 `!FMLEnvironment.production` 可用；仅记录 `ResourceKey<Level>` 与起止 `BlockPos`（每维度最多 16 块），停服清空 | ✅ 通过 |

---

## 4. 实机 NeoForge GameTest 验收

测试类：[Ae2ToolkitGameTests.java](../src/main/java/com/ae2toolkit/gametest/Ae2ToolkitGameTests.java)（模板：`data/ae2toolkit/structure/empty_9x9.nbt`）

### 4.1 仅装 AE2 基线环境（`./gradlew runGameTestServer --no-daemon`）
- Mixin 钩子汇总：`9/9 loaded`（`missing: none`）
- 可选兼容：`Optional compat modules active: none`（无 `ClassNotFoundException`）
- **结果**：**6/6 全部通过**，总耗时 **526.0 ms**

### 4.2 兼容组合环境（`./gradlew runGameTestServer --no-daemon "-PcompatMods=extendedae,jade"`）
- 可选兼容激活：`ExtendedAE compat enabled (AssemblerMatrix inspector=ready, PartSpecialStorageBus mixin registered)`、`Optional compat modules active: extendedae, jade`
- Jade 插件加载：`Loaded plugin from com.ae2toolkit.compat.jade.Ae2ToolkitJadePlugin in 489.6 μs`（专用服端侧零客户端类加载异常）
- Mixin 钩子汇总：`9/9 loaded`（`missing: none`）
- **结果**：**6/6 全部通过**，总耗时 **655.3 ms**

| 场景名称 | 断言验证内容 | 状态 |
| :--- | :--- | :---: |
| `target_full` | 样板供应器面向满箱子 + 处理样板 → 首条诊断原因为 `TARGET_FULL` | ✅ PASS |
| `blocking_locked` | 阻挡模式开启 + 目标含输入残留 → 首条诊断原因为 `BLOCKING_LOCKED` | ✅ PASS |
| `no_return` | 目标已空且 CPU 等待产物超时 → 首条诊断原因为 `NO_RETURN` | ✅ PASS |
| `storage_bus_heavy` | 存储总线面向非空箱子 → `IoCounters` 采样成功且扫描计数 `> 0` | ✅ PASS |
| `p2p_no_input` | 孤立 P2P 输出端 → `P2PScanner` 检出 `NO_INPUT` 标记 | ✅ PASS |
| `pattern_invalid` | 引用已删除配方 `ae2toolkit:deleted_recipe` 的合成样板 → `PatternIndex` 检出 `RECIPE_NOT_FOUND` | ✅ PASS |

---

## 5. 游戏内长时压测与 Spark 对照指南

1. 在开发环境（`runClient` / `runServer`）中以 OP 身份执行 `/ae2toolkit stress 200`（支持 8–1000 节点），生成包含控制器、致密线缆、接口、样板供应器、存储总线+箱子与 P2P 隧道的实时网络；测完用 `/ae2toolkit stress clear` 清理。
2. 同时打开 1–3 名玩家的 ME 诊断仪体检页（或执行 `/ae2toolkit report all 60`），运行 `/ae2toolkit self` 观察平均与最大 `ms/tick`、追踪节点数与活跃订阅数，并与 `/spark profiler start --timeout 60` 对照 `com.ae2toolkit.*` 占比。
3. 反复拆建压测网络、移动远离/重载区块 30 分钟后，确认 `/ae2toolkit self` 中的 `trackedGrids`、`trackedNodes` 与 `subscriptions` 均稳定回落，无持续增长趋势。
