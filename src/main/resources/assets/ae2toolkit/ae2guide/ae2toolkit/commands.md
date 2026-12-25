---
navigation:
  parent: ae2toolkit/ae2toolkit-index.md
  title: Commands & Permissions
  icon: ae2toolkit:diagnostic_tool
  position: 40
categories:
  - ae2toolkit
---

# Commands & Permissions

AE2 Toolkit provides a full `/ae2toolkit` server command suite for both players and server administrators.

## Command Reference

### `/ae2toolkit self`
Displays AE2 Toolkit's own runtime health:
- Average, peak, and latest tick overhead in `ms/t` compared against `tickBudgetMicros` (default `200 µs/t`).
- Tracked grid count, tracked node count, active UI subscribers, queued tasks, and deferred ticks.
- Loaded optional Mixin hook count (`loaded/total`).

### `/ae2toolkit grids [all]`
Lists active ME networks with their numeric `gridId`, type (`C` for Controller or `AdHoc`), active/total nodes, primary dimension and anchor coordinates, owners, and idle power (`AE/t`).
- Without `all`: lists grids accessible to you (server console sees all grids).
- With `all`: lists every active grid on the server (requires `viewOpLevel`).

### `/ae2toolkit top <metric> [gridId|all] [n]`
Ranks the top `n` nodes (`1`–`50`, default `10`) across your accessible grids, a specific numeric `gridId`, or `all` (requires `viewOpLevel`).
- Valid `<metric>` values:
  - `tick` — Average tick time (`µs`)
  - `max` — Peak tick time (`µs`)
  - `freq` — Tick frequency (`/s`)
  - `osc` — Oscillation score
  - `io` — IO rate (`/s`)
  - `power` — Idle power (`AE/t`)
- Each chat entry includes clickable coordinates to copy to clipboard and, for in-game players, a clickable `[Locate]` button.

### `/ae2toolkit report [gridId|all] [seconds]`
Starts an asynchronous diagnostic sampling session over `seconds` (`5`–`600`, default `60`). Omitting arguments defaults to `all` for `60` seconds.
- Exports both **Markdown** (`.md`) and **JSON** (`.json`) reports to `ae2toolkit/reports/` inside the server directory.
- Sends a completion notification with file paths and a Top-N average tick summary in chat.
- Global `all` scope requires `viewOpLevel` (or server console).

### `/ae2toolkit locate <gridId> <x> <y> <z>`
Player-only command that highlights the node at `(x, y, z)` in network `#<gridId>`, starting the same glowing outline, BFS path particles, and offscreen/cross-dimension HUD indicator used by the [ME Diagnostic Tool](diagnostic-tool.md).

### `/ae2toolkit pattern undo <batchId>`
Reverts a completed **Pattern Batch Replace** transaction (`batchId` is printed in chat when replacement finishes), restoring every modified pattern byte-for-byte.
- Aborts cleanly with `0` writes if any slot is unloaded, out of modify distance for non-OP players, or was modified externally after replacement.

### `/ae2toolkit pattern backups`
Lists all saved pattern batch-replace backup records in the current world save (batch ID, actor, grid ID, slot count, and `Undoable`/`Undone` status) with clickable `[Undo Batch]` buttons. Requires `viewOpLevel`.

## Permissions & Security Summary

All C2S packets and commands are re-validated on the server:

| Capability | Default Requirement | Server Config Key |
| :--- | :--- | :--- |
| View own or unowned grid | Grid owner or unowned grid | — |
| View all grids / global reports / backups | OP level `2` (or console) | `permissions.viewOpLevel` |
| Modify grid (P2P rename, pattern replace/undo) | Grid owner or OP level `2` | `permissions.modifyOpLevel` |
| Non-OP modify range limit | Same dimension, max `128` blocks (`0` = unlimited) | `permissions.modifyMaxDistance` |

- **Audit Log**: Every modification operation (P2P renames, pattern batch replacements, and undos) is appended to `logs/ae2toolkit-ops.log`.
- **Zero Item Duplication or Loss**: AE2 Toolkit never adds or removes items from players or ME storage; pattern replacement strictly rewrites pattern encoding data with mandatory pre-write backups.
