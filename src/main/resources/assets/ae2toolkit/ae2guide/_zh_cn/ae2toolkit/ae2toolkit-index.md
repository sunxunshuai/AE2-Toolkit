---
navigation:
  title: AE2 通用工具箱
  icon: ae2toolkit:diagnostic_tool
  position: 70
---

# AE2 通用工具箱

<ItemImage id="ae2toolkit:diagnostic_tool" scale="4" />

**AE2 通用工具箱（AE2 Toolkit）** 是专为 Applied Energistics 2 打造的诊断与运维工具套件：支持网络体检与耗时排行、合成卡单根因定位、P2P 隧道集中管理与连线预览，以及全网样板审计与可撤销批量替换。

## 玩家快速上手

1. 使用 <ItemLink id="ae2:network_tool" />、赛特斯石英水晶与逻辑处理器合成 [ME 诊断仪](diagnostic-tool.md)。
2. **右键** 任意 AE2 网络方块，直接打开该网络的 **网络体检** 标签页。
3. 对空气 **Shift + 右键**，打开你有权限访问的 **选择 ME 网络** 列表。
4. 在任意高开销节点、卡单结论、P2P 端点或失效样板上点击 **定位**，即可在世界中开启高亮轮廓、路径粒子与方向指示器。

## 服主与整合包作者快速上手

- 执行 `/ae2toolkit report all 60`，持续采样全服所有活跃 ME 网络 60 秒，并将 Markdown 与 JSON 双格式报告导出至 `ae2toolkit/reports/`。
- 执行 `/ae2toolkit top tick all 10`，立即查看全服平均耗时最高的 10 个 ME 节点，附带可点击复制的坐标与 `[定位]` 按钮。
- 执行 `/ae2toolkit self`，查看 AE2 通用工具箱自身的每 tick 开销、预算（默认 `200 µs/t`）及 Mixin 监控钩子挂载情况。

## 手册目录

<CategoryIndex category="ae2toolkit"></CategoryIndex>

- [ME 诊断仪](diagnostic-tool.md) — 合成配方、交互方式、世界高亮与 BFS 寻路引导、权限规则。
- [诊断界面标签页指南](tabs-guide.md) — 详解网络体检、卡单诊断、P2P 面板与样板审计四大标签页。
- [卡单原因代码参考](stuck-reasons.md) — 全部 11 条合成卡单原因代码、严重级别与排查建议。
- [命令与权限参考](commands.md) — 完整 `/ae2toolkit` 命令树、权限等级、距离限制与审计日志。
