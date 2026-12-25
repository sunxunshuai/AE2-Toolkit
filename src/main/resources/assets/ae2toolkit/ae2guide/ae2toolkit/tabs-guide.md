---
navigation:
  parent: ae2toolkit/ae2toolkit-index.md
  title: Diagnostic Tabs Guide
  icon: ae2toolkit:diagnostic_tool
  position: 20
categories:
  - ae2toolkit
---

# Diagnostic Tabs Guide

The [ME Diagnostic Tool](diagnostic-tool.md) screen is organized into four specialized tabs. All analysis runs on the server within a strict per-tick budget so inspecting even large bases stays lag-free.

## Tab 1: Health (Network Health)

Monitors every node in the selected ME network and ranks performance hotspots.

- **Key Metrics**:
  - **Avg µs / Max µs**: Rolling average and peak server tick duration per node.
  - **Freq**: Execution frequency in ticks per second (`/s`).
  - **Osc**: Oscillation score combining tick-rate direction reversals and sleep/wake state transitions — high values pinpoint thrashing import/export buses or feedback loops.
  - **IO/s**: Network item and fluid transfer rate per second.
  - **Power**: Node idle power draw in `AE/t`.
  - **Status & Chunk State**: Shows whether each node is **Active** or **Inactive**, and whether its chunk is **Chunk Loaded** or **Chunk Unloaded**.
- **Filtering & Sorting**:
  - Click any column header to sort by that metric (click again to toggle ascending/descending).
  - Use the search box to filter by node name, block/part ID, or coordinates.
  - Toggle **Problems Only** to focus strictly on abnormal, offline, or high-load nodes.
- **Data-Source Badges**:
  - **Exact** (`Exact (AE2)` / `Exact (Hook)`): Full tick timing and IO telemetry hooks are active.
  - **Partial Hooks** / **Estimated Only**: If an optional L2 Mixin hook is unavailable or disabled via `enableIoCounters`, affected metrics degrade cleanly to **Estimated** or **Unavailable** without crashing. Hover the badge for per-hook details.
- **Locate**: Left-click any row to highlight the node in the world and start the BFS path guide.

## Tab 2: Crafting (Crafting Stuck Doctor)

Continuously watches active crafting CPUs and diagnoses why autocrafting jobs stall.

- **Crafting CPU List**: Displays all CPUs in the grid with status badges — **IDLE**, **BUSY**, or a red **STUCK Xs** badge once a job makes no progress for `stuckThresholdSeconds` (default `60` seconds).
- **Diagnostic Cards**: Selecting a CPU displays ranked findings with severity (`CRITICAL`, `HIGH`, `MEDIUM`, `LOW`, `INFO`), structured evidence, affected world coordinates, and actionable fix tips. See [Crafting Stuck Reasons](stuck-reasons.md) for all 11 reason codes.
- **Locate with Link Line**: Click **Locate** on any finding card to highlight the relevant pattern provider and target machine in the world with a direct provider-to-target link line.
- **Re-diagnose**: Click **Re-diagnose** at any time to run an immediate on-demand check without waiting for the stuck timer.
- **Automatic Chat Alerts**: When a job stalls, AE2 Toolkit notifies the player who started the craft in chat with a clickable message that opens the screen straight to that CPU. Repeated alerts for the same CPU and root cause respect `stuckNotifyCooldownSeconds` (default `300` seconds).
- **Degraded Badge**: If some AE2 internal crafting queues are unavailable in the current environment, a **Degraded** badge appears to indicate partial diagnostics.

## Tab 3: P2P (P2P Manager)

Centralizes all P2P tunnels across the network, grouped by frequency and tunnel type (`ME`, `Item`, `Fluid`, `Energy (FE)`, `Redstone`, `Light`, `Other`).

- **Filtering**: Search by frequency hex, custom name, or coordinates; cycle the **Type** filter; or enable **Issues Only** to surface broken links immediately.
- **Issue Badges**:
  - `Missing Input` (`NO_INPUT`): Frequency has outputs but no input tunnel.
  - `Missing Output` (`NO_OUTPUT`): Frequency has an input but no bound outputs.
  - `Input Chunk Unloaded` (`INPUT_UNLOADED`): The input tunnel's chunk is not loaded.
  - `Output Chunk Unloaded` (`OUTPUT_UNLOADED`): One or more output chunks are unloaded.
  - `ME P2P Missing Channel` (`ME_P2P_NO_CHANNEL`): An ME P2P tunnel lacks a channel on the carrier network.
  - `Cross-Dimension` (`CROSS_DIMENSION`): Input and outputs span multiple dimensions.
- **3D Bezier Link Preview**: Click **Preview Links** to render glowing 3D Bezier curves in the world from the input tunnel to every output tunnel. Links to unloaded endpoints are drawn with **dashed lines**.
- **Persistent Inline Rename**: Click **Rename** on a frequency (renames its input tunnel) or on any individual endpoint to update its in-world custom name directly. Press `Enter` to confirm, `Esc` to cancel, or submit blank text to clear the name.

## Tab 4: Patterns (Pattern Audit)

Audits all encoded patterns across pattern providers in the network via three sub-tabs:

### 1. Audit
- Displays total **Valid** vs. **Invalid** patterns across the network, with **Invalid Only** filtering, text search, and a **Refresh** button.
- Flags broken patterns with exact failure reasons: `Missing Content`, `Recipe Not Found`, `Recipe Mismatch`, `Empty Result`, `Missing Pattern Component`, `Decode Error`, or `Unparseable Pattern`.
- Click **Locate** to highlight the pattern provider in the world, **Deps** to open its dependency graph, or tick checkboxes to build a custom **Selected Slots** list (patterns inside read-only providers cannot be batch-edited).

### 2. Dependencies
- Enter any item/fluid ID (for example `minecraft:iron_ingot`) or pattern key, choose a traversal depth (`2`, `3`, or `5`), and click **Query**.
- Inspect four structured panels:
  - **Upstream**: Patterns that consume this item/fluid (expandable tree).
  - **Downstream**: Ingredient tree required to produce it (expandable tree with stock counts).
  - **Missing**: Required ingredients with `0` stored in the network and no valid producing pattern.
  - **Cycles**: Circular pattern dependencies detected in the crafting graph.
- Click **Use Results for Replace** to send all pattern slots from the current dependency query directly into Batch Replace.

### 3. Batch Replace
- Safely replaces ingredients across encoded patterns without ever creating or removing items — only pattern encoding data is updated.
- **Source (`Src`)**: Supports an exact item ID (`minecraft:iron_ingot`) or an item tag (`#c:ingots/iron`).
- **Target (`Dst`)**: Exact replacement item ID (`minecraft:gold_ingot`).
- **Scope**: Cycle between **All Grid**, **Dependency Result**, and **Selected Slots**.
- **Dry-Run & Transactional Execute**:
  1. Click **Dry-Run** to run a read-only server preview showing exact before/after diffs and counts for **Replace**, **Skip**, **Unloaded**, and **Same**.
  2. Review the preview, then click **Execute** to apply transactionally. If any targeted slot is unloaded, out of modify range, or changed since Dry-Run, the entire transaction aborts cleanly with `0` partial writes.
  3. Before writing, AE2 Toolkit automatically creates a backup batch and outputs its `batchId` plus a clickable `[Undo Batch]` button in chat. Run `/ae2toolkit pattern undo <batchId>` at any time to restore every pattern byte-for-byte.
