---
navigation:
  parent: ae2toolkit/ae2toolkit-index.md
  title: 命令与权限参考
  icon: ae2toolkit:diagnostic_tool
  position: 40
categories:
  - ae2toolkit
---

# 命令与权限参考

AE2 通用工具箱提供完整的 `/ae2toolkit` 服务端命令体系，兼顾普通玩家日常排查与服主运维。

## 命令参考

### `/ae2toolkit self`
查看 AE2 通用工具箱自身的性能与运行状态：
- 每 tick 平均、峰值与最近开销（`ms/t`）及预算上限 `tickBudgetMicros`（默认 `200 µs/t`）。
- 当前跟踪的网络数、节点数、活跃订阅数、队列任务数与延后 tick 数。
- 可选 Mixin 监控钩子的已挂载数量（`已挂载/总数`）。

### `/ae2toolkit grids [all]`
列出活跃的 ME 网络及其数字 `gridId`、类型（控制器 `C` 或临时网 `AdHoc`）、活跃/总节点数、主维度与锚点坐标、所有者及空闲功耗（`AE/t`）。
- 不带 `all`：列出当前玩家有权访问的网络（服务器控制台默认列出全部）。
- 带 `all`：列出全服所有活跃网络（需要 `viewOpLevel` 权限）。

### `/ae2toolkit top <metric> [gridId|all] [n]`
按指定指标对前 `n` 名节点（`1`–`50`，默认 `10`）进行排行，可针对你有权访问的网络、指定数字 `gridId` 或全服 `all`（需 `viewOpLevel`）。
- 支持的 `<metric>` 参数：
  - `tick` — 平均耗时（微秒）
  - `max` — 最高耗时（微秒）
  - `freq` — 运行频率（次/秒）
  - `osc` — 反复启停指数
  - `io` — 传输速度（次/秒）
  - `power` — 待机耗电（`AE/t`）
- 聊天输出自带可点击复制的坐标；游戏内玩家还会看到可点击的 `[定位]` 按钮。

### `/ae2toolkit report [gridId|all] [seconds]`
启动一次持续 `seconds` 秒（`5`–`600`，默认 `60`）的异步诊断采样；省略参数时默认采样 `all` 持续 `60` 秒。
- 完成后自动在服务端 `ae2toolkit/reports/` 目录下导出 **Markdown**（`.md`）与 **JSON**（`.json`）两份完整报告，并在聊天栏输出文件路径与平均耗时 Top 摘要。
- 采样全服 `all` 需要 `viewOpLevel` 权限（或服务端控制台）。

### `/ae2toolkit locate <gridId> <x> <y> <z>`
仅限游戏内玩家执行，在 `#<gridId>` 号网络中查找并高亮坐标 `(x, y, z)` 处的节点，触发与 [ME 诊断仪](diagnostic-tool.md) 相同的发光轮廓、BFS 路径粒子与顶部方向提示。

### `/ae2toolkit pattern undo <batchId>`
撤销一次已执行的 **样板批量替换** 事务（`batchId` 会在替换完成时输出至聊天栏），逐字节还原该批次修改过的所有样板。
- 若任意槽位所在区块未加载、超出非 OP 修改距离，或在替换后被外部修改，撤销会安全中止（`0` 写入）以防止物品复制或覆盖。

### `/ae2toolkit pattern backups`
列出当前存档中保存的所有样板批量替换备份记录（批次号、操作者、网络 ID、槽位数与 `可撤销`/`已撤销` 状态），并附带可点击的 `[撤销此批次]` 按钮。需要 `viewOpLevel` 权限。

## 权限与安全机制

所有客户端发往服务端的请求与命令都会在服务端重新校验：

| 权限项 | 默认要求 | 服务端配置键 |
| :--- | :--- | :--- |
| 查看自有或无所有者网络 | 网络所有者或公共网络 | — |
| 查看全服网络 / 全服报告 / 备份列表 | OP 等级 `2`（或控制台） | `permissions.viewOpLevel` |
| 修改网络（P2P 改名、样板批量替换/撤销） | 网络所有者或 OP 等级 `2` | `permissions.modifyOpLevel` |
| 非 OP 修改距离限制 | 需同维度，最大 `128` 格（`0` 为不限） | `permissions.modifyMaxDistance` |

- **操作审计日志**：所有修改类操作（P2P 重命名、样板批量替换与撤销）均会追加记录到 `logs/ae2toolkit-ops.log`。
- **零物品增减保证**：AE2 通用工具箱绝不会凭空增减玩家背包或 ME 网络中的物品；样板替换仅改写样板编码数据，并在写入前强制留存备份。
