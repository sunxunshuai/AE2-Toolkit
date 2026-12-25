---
navigation:
  title: AE2 Toolkit
  icon: ae2toolkit:diagnostic_tool
  position: 70
---

# AE2 Toolkit

<ItemImage id="ae2toolkit:diagnostic_tool" scale="4" />

**AE2 Toolkit** is a diagnostics and operations suite for Applied Energistics 2: inspect ME network health and tick hotspots, pinpoint why autocrafting jobs are stuck, audit and visualize P2P tunnels, and safely manage encoded patterns at scale.

## Quickstart for Players

1. Craft the [ME Diagnostic Tool](diagnostic-tool.md) using an <ItemLink id="ae2:network_tool" />, a Certus Quartz Crystal, and a Logic Processor.
2. **Right-click** any AE2 network block to open its **Network Health** diagnostics directly.
3. **Shift + Right-click** in the air to view all ME networks you have permission to inspect.
4. Click **Locate** on any hotspot, stuck crafting finding, P2P endpoint, or broken pattern to highlight it in the world with a path guide and HUD arrow.

## Quickstart for Server Admins & Modpack Authors

- Run `/ae2toolkit report all 60` to sample all active ME networks for 60 seconds and export both Markdown and JSON reports to `ae2toolkit/reports/`.
- Run `/ae2toolkit top tick all 10` to immediately see the 10 slowest ME nodes across the server with clickable coordinates and `[Locate]` buttons.
- Run `/ae2toolkit self` to verify AE2 Toolkit's own tick overhead against its configured tick budget (default `200 µs/t`) and check Mixin hook status.

## Guide Contents

<CategoryIndex category="ae2toolkit"></CategoryIndex>

- [ME Diagnostic Tool](diagnostic-tool.md) — Crafting, controls, world highlighting, BFS path guide, and permissions.
- [Diagnostic Tabs Guide](tabs-guide.md) — Walkthrough of Health, Crafting, P2P, and Patterns tabs.
- [Crafting Stuck Reasons](stuck-reasons.md) — Complete reference for all 11 crafting stuck reason codes.
- [Commands & Permissions](commands.md) — Full `/ae2toolkit` command syntax, OP levels, and audit logs.
