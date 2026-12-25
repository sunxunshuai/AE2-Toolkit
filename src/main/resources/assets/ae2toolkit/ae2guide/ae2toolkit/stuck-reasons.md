---
navigation:
  parent: ae2toolkit/ae2toolkit-index.md
  title: Crafting Stuck Reasons
  icon: ae2toolkit:diagnostic_tool
  position: 30
categories:
  - ae2toolkit
---

# Crafting Stuck Reasons

When a crafting CPU stalls for longer than `stuckThresholdSeconds` (default `60` seconds) — or when you click **Re-diagnose** in the **Crafting** tab — AE2 Toolkit runs its rule engine and reports one or more of the **11** standardized stuck reason codes below, ordered by severity (`CRITICAL` → `HIGH` → `MEDIUM` → `INFO`).

## Summary Table

| Code | Severity | In-Game Title | Quick Cause |
| :--- | :--- | :--- | :--- |
| `CHUNK_UNLOADED` | `CRITICAL` | Provider or Target Chunk Unloaded | Provider or machine chunk is unloaded |
| `PROVIDER_OFFLINE` | `CRITICAL` | Pattern Provider Offline | Provider lost ME channel or network power |
| `PATTERN_INVALID` | `CRITICAL` | Invalid Encoded Pattern | Encoded pattern cannot be decoded |
| `NO_TARGET` | `HIGH` | No Valid Push Target | No valid inventory/machine on active faces |
| `TARGET_FULL` | `HIGH` | Target Inventory Full or Rejecting Inputs | Simulated insertion failed |
| `BLOCKING_LOCKED` | `HIGH` | Blocked by Blocking Mode or Crafting Lock | Blocking leftovers or lock condition active |
| `SEND_BUFFER_STUCK` | `HIGH` | Provider Send Buffer Backlogged | Provider internal send buffer is not draining |
| `MISSING_INGREDIENT` | `HIGH` | Missing Ingredient in Network | Waiting item has `0` stock and no pattern |
| `NO_RETURN` | `MEDIUM` | Inputs Pushed but Output Not Returning | Inputs consumed but output never returned |
| `MACHINE_IDLE` | `MEDIUM` | Target Machine Out of Power | Target machine reports `0 FE` stored |
| `UNKNOWN` | `INFO` | No Specific Rule Matched (Fallback) | Fallback raw summary for custom setups |

## Detailed Explanations

### `CHUNK_UNLOADED` — Provider or Target Chunk Unloaded (`CRITICAL`)
- **Cause**: Either the pattern provider handling the stalled step or the adjacent target machine/inventory sits in an unloaded chunk.
- **Fix**: Add a chunk loader covering both the provider and target machine, or move closer to load the chunk.

### `PROVIDER_OFFLINE` — Pattern Provider Offline (`CRITICAL`)
- **Cause**: The pattern provider's ME grid node is currently inactive (offline).
- **Fix**: Check ME channel availability along its cable line and verify the ME network has sufficient power.

### `PATTERN_INVALID` — Invalid Encoded Pattern (`CRITICAL`)
- **Cause**: The encoded pattern required for this step failed to decode — commonly caused by modpack updates removing or changing a recipe.
- **Fix**: Open the **Patterns → Audit** tab, locate the invalid pattern, and re-encode it against the current recipe.

### `NO_TARGET` — No Valid Push Target (`HIGH`)
- **Cause**: No compatible item/fluid inventory or molecular assembler was detected on any of the pattern provider's active push faces.
- **Fix**: Check the provider's directional orientation (if using a directional provider) and make sure the target machine or buffer chest is placed directly adjacent.

### `TARGET_FULL` — Target Inventory Full or Rejecting Inputs (`HIGH`)
- **Cause**: AE2 Toolkit simulated inserting the pending ingredients into the adjacent target and insertion was rejected.
- **Fix**: Clear or expand the target inventory, verify slot filters, or check the target machine's side-input configuration.

### `BLOCKING_LOCKED` — Blocked by Blocking Mode or Crafting Lock (`HIGH`)
- **Cause**: Blocking mode detected leftover ingredients still inside the target inventory, or the provider's crafting lock is waiting on a redstone signal or primary result return.
- **Fix**: Remove leftover items from the machine/buffer or adjust the provider's Blocking Mode / Lock Crafting setting.

### `SEND_BUFFER_STUCK` — Provider Send Buffer Backlogged (`HIGH`)
- **Cause**: The pattern provider's internal send buffer still holds undelivered items or fluids that are failing to drain into the target.
- **Fix**: Inspect target inventory capacity and verify the machine accepts all ingredient types (items/fluids) from the face touching the provider.

### `MISSING_INGREDIENT` — Missing Ingredient in Network (`HIGH`)
- **Cause**: An ingredient the crafting CPU is waiting on currently has `0` stored in the ME network and no valid crafting pattern can produce it.
- **Fix**: Restock the missing raw material or add a producing pattern for it.

### `NO_RETURN` — Inputs Pushed but Output Not Returning (`MEDIUM`)
- **Cause**: Ingredients were pushed and consumed by the machine, but the expected outputs have not returned to the ME network before the stuck timeout.
- **Fix**: Verify the machine actually started processing and check the return path (import bus, ME interface, or auto-eject back into the pattern provider).

### `MACHINE_IDLE` — Target Machine Out of Power (`MEDIUM`)
- **Cause**: The adjacent target machine exposes an energy capability reporting `0 FE` stored.
- **Fix**: Check energy cables, conduits, P2P energy tunnels, and power generation feeding that machine.

### `UNKNOWN` — No Specific Rule Matched (Fallback) (`INFO`)
- **Cause**: None of the 10 specific stuck rules matched this stall.
- **Fix**: Inspect the raw status summary included in the finding card and check for mod-specific machine rules (such as catalyst requirements, multiblock structure issues, or custom fluid/gas tanks).
