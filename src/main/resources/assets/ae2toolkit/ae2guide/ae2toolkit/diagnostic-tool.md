---
navigation:
  parent: ae2toolkit/ae2toolkit-index.md
  title: ME Diagnostic Tool
  icon: ae2toolkit:diagnostic_tool
  position: 10
categories:
  - ae2toolkit
item_ids:
  - ae2toolkit:diagnostic_tool
---

# ME Diagnostic Tool

<ItemImage id="ae2toolkit:diagnostic_tool" scale="4" />

The **ME Diagnostic Tool** is your primary interface for inspecting and maintaining Applied Energistics 2 networks.

## How to Use

- **Right-click an AE2 network block**: Opens the diagnostic screen directly on that grid's **Health** tab. If the block is not connected to an active ME network, a chat notice is shown instead.
- **Shift + Right-click in the air** (or on a non-AE2 block): Opens the **Select ME Network** list showing all active ME grids you can access, including Controller vs. AdHoc status, active/total node counts, primary dimension, anchor coordinates, owners, and idle power consumption.
- Inside the diagnostic screen, click **Switch Grid** at any time to jump between accessible networks without closing the UI.

## World Highlighting & BFS Path Guide

Whenever you click **Locate** (or click a node row in Health, a finding in Crafting, an endpoint in P2P, or a pattern in Pattern Audit), AE2 Toolkit helps you find the exact block in the world:

- **Glowing Block Outline**: Highlights the target block in 3D, visible through blocks so you can spot hidden cables, providers, or machines immediately.
- **BFS Network Path Particles**: Computes a shortest path along the ME network toward the target and renders particle guides along the route. Very long paths are truncated safely with a chat notice.
- **Provider-to-Target & P2P Links**: Crafting stuck findings also link the pattern provider to its target machine, and P2P **Preview Links** draws 3D Bezier curves from input to every output.
- **Offscreen & Cross-Dimension HUD Indicator**: If the target is outside your current render distance or located in another dimension, an on-screen HUD direction bar displays the target label, distance or dimension, coordinates, and remaining duration.
- **One-Click Copy Coordinates**: Every locate action also sends a chat message with a clickable `[Copy Coords]` button.

## Permissions & Safety

- **Viewing Grids**: You can inspect any ME network you own, any unowned/public network, or any network on the server if you have OP view permission (`viewOpLevel`, default `2`).
- **Modifying Grids**: Renaming P2P tunnels and executing batch pattern replacements require network ownership or OP modify permission (`modifyOpLevel`, default `2`). Non-OP players must also be in the same dimension and within `modifyMaxDistance` (default `128` blocks) of the modified blocks.
- All modification actions are validated on the server and recorded in `logs/ae2toolkit-ops.log`.

## Recipe

Crafted shapelessly with an <ItemLink id="ae2:network_tool" />, a Certus Quartz Crystal, and a Logic Processor:

<RecipeFor id="ae2toolkit:diagnostic_tool" />
