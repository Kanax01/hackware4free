# Paper / Folia 1.21.4 — Readthrough

Source tree cloned at: `C:\Users\Shadow\Documents\GitHub\paper-folia-readthrough\Folia` (branch `ver/1.21.4`).
Pinned Paper commit: `12d8fe0beb21c1a1d9b093fb411884367cce9e7e` ("Fix infinite loop in RegionFile IO").

Patches are reachable as readable unified-diffs:
- `Folia\.gradle\caches\paperweight\upstreams\paper\paper-server\patches\sources\**\*.java.patch` (851 patches over vanilla)
- `Folia\.gradle\caches\paperweight\upstreams\paper\paper-server\patches\features\NNNN-*.patch` (31 squash patches)
- `Folia\folia-server\paper-patches\features\NNNN-*.patch` (7 patches over Paper)
- `Folia\folia-server\minecraft-patches\features\NNNN-*.patch` (8 patches over vanilla)

Note: `applyAllPatches` itself failed at `applyPaperMinecraftResourcePatches` (paperweight 2.0-beta.14 issue: working tree missing `upstream/main` ref). Java sources were never assembled into a flat tree, but every Paper/Folia code change is in the patch files above and is fully readable.

---

## Paper layer — items relevant to crystal PvP

### `EndCrystalItem.java` (place flow)
- Adds `CraftEventFactory.callEntityPlaceEvent(context, endCrystal)`. If cancelled: re-sync inventory to client (`sendAllDataToRemote`) and `return FAIL`. Item count is restored client-side because the place flow already debited.
- Tracks `aboveBlockPosition` for `dragonFight.tryRespawn(aboveBlockPosition)` — perf optimization (skip dragon-portal proximity scan unless near).
- Otherwise: same vanilla flow — only places on `OBSIDIAN`/`BEDROCK`, requires `level.isEmptyBlock(blockPos.above())`, `level.noCollision(EntityType.END_CRYSTAL.spawn(...))`, then spawns crystal at `(d+0.5, d1, d2+0.5)` with `setShowBottom(false)`.

### `EndCrystal.java` (entity)
- New field `public boolean generatedByDragonFight = false` (NBT-persisted as `Paper.GeneratedByDragonFight`).
- `tick()` adds:
  ```java
  if (paperConfig.unsupportedSettings.fixInvulnerableEndCrystalExploit
        && this.generatedByDragonFight && this.isInvulnerable()) {
      // unset invulnerable+beam if not in original world OR not in summoning stage
  }
  ```
  This is the public 1.20-era anvil/iron-golem invulnerability exploit fix; you must opt in (`unsupportedSettings`) for it to be active. **Default is off.** 2b2t enables it.
- `BlockIgniteEvent` now fires before the air→fire transition when crystal sits at `getBlockPosition()` and dragon fight is active.
- Damage path:
  - `handleNonLivingEntityDamageEvent` → can return false to short-circuit (for Bukkit damage-event cancellation).
  - `ExplosionPrimeEvent` fired with default radius `6.0F`, fire `false`. Plugin can change radius/fire.
  - `remove(...)` is given a Bukkit `EntityRemoveEvent.Cause` (`EXPLODE` or `DEATH`).
- Result: the explosion call uses `event.getRadius()` and `event.getFire()` — plugins can boost/disable crystal explosions per crystal, **including making them not explode**. Anti-cheat / protection plugins that hook `ExplosionPrimeEvent` can effectively neuter your placement.

### `ItemEntity.java` (drop physics — important corrections)
- **Constructor change (thread safety):** `new ItemEntity(level, x, y, z, stack)` no longer calls `level.random.nextDouble()`; instead it constructs with zero motion, then sets motion using `this.random.nextDouble()*0.2 - 0.1` (entity-local random). Same `±0.1 horizontal, +0.2 vertical` spread; numerically identical distribution but uses entity RNG.
- **Friction API:** new `frictionState` (TriState NBT `Paper.FrictionState`). When `FALSE`, `f = 1F` (no horizontal friction). Default NOT_SET → vanilla behavior.
- **Despawn:** the hardcoded 6000 is replaced by a per-item `despawnRate` (Spigot itemDespawnRate, default 6000 ticks = 5 min, per-item override via Paper alt-item-despawn-rate). `ItemDespawnEvent` is fired; cancellation resets `age=0`. `EntityRemoveEvent.Cause.DESPAWN` is supplied.
- **Merge winner — CRITICAL:**
  ```java
  if (true || item1.getCount() < item.getCount()) {  // Spigot: condition forced true
      merge(this, item, itemEntity, item1);          // `this` always wins
  } else {
      merge(itemEntity, item1, this, item);
  }
  ```
  On Paper/Spigot, the merge winner is **always `this` — the item whose tick triggered `mergeWithNeighbours()`**. The vanilla "smaller stack absorbs into larger" rule is gone. A long-lived 1-count item that successfully ticks `mergeWithNeighbours()` first will eat fresh stacks dropped near it, inheriting the neighbor's items and the *minimum* of the two ages (`destinationEntity.age = Math.min(destinationEntity.age, originEntity.age)`). The destination's pickup delay also gets `max(...)`.
  > **Implication:** any prior worldgen "drop survives merge by count" reasoning needs to be inverted for Paper/2b2t — survivor is the older, already-ticking item; absorbed (originEntity) is removed with `EntityRemoveEvent.Cause.MERGE`.
- **`mergeWithNeighbours()` AABB:** `inflate(spigotConfig.itemMerge, paperConfig.entities.behavior.onlyMergeItemsHorizontally ? 0 : itemMerge - 0.5, itemMerge)`. Default `itemMerge = 2.5`. With `onlyMergeItemsHorizontally`, the Y axis is zeroed → items only merge with same-Y neighbors (no vertical merging through floors).
- **`fixItemsMergingThroughWalls`** (Paper config, default false): when on, calls `level.clipDirect(this.position(), itemEntity.position(), CollisionContext.of(this))` and skips merge if a block is in the line. Affects whether items in adjacent cells separated by obsidian merge — usually they don't anyway (AABB doesn't extend through), but exact obsidian/edge cases can.
- **Pickup pipeline (much richer than vanilla):**
  1. `PlayerAttemptPickupItemEvent` (Paper) — fires before any pickup logic. Plugin can cancel and optionally still trigger the fly-to-player visual.
  2. `PlayerPickupItemEvent` (legacy Bukkit) — cancellable; restores count if cancelled.
  3. `EntityPickupItemEvent` (Bukkit modern) — cancellable.
  4. After all pass: `entity.getInventory().add(item)` → if successful, `entity.take(this, count)` only when `flyAtPlayer == true`.
  5. `pickupDelay` is normalized to 0 or -1 (sentinel for "can't pick up").
  - The new sentinel `pickupDelay = -1` (set when `canHold == 0` but pickupDelay was 0) means "this tick refused pickup but events ran once." Repeated attempts in same tick won't refire events.

### `Block.java` (drop pop helpers)
- `popResource` honors `level.captureDrops != null`: items are appended to that list instead of being added to the level. Used by Bukkit when capturing drops for `BlockBreakEvent#getDrops`. **Drops can be modified or wiped by plugins before they ever spawn.**
- `dropResources` (entity-aware overload) gains a `dropExperience` boolean — Paper fix for stats/food-exhaustion timing.
- `popExperience(level, pos, amount, entity)` — passes entity through to `ExperienceOrb.award(...)` so plugins know who broke the block (e.g., AutoSilkSpawners-style).
- `isDestroyable()` — central guard against destroying bedrock / portal frames / command blocks / structure block / barrier / jigsaw, unless `unsupportedSettings.allowPermanentBlockBreakExploits` is on. **2b2t has this on.**
- `BlockBreakBlockEvent` — fires when *block breaks block* (e.g., piston). Drops list is mutable; modified drops are then `popResource`’d.

### `ServerGamePacketListenerImpl.java` (input gating)
Critical pieces (line refs are the patch's):

**Spam / rate limit (lines 1190-1208) — hits `handleUseItemOn` and `handleUseItem`:**
```java
private int limitedPackets;
private long lastLimitedPacket = -1;
private static int getSpamThreshold() {
    return GlobalConfiguration.get().spamLimiter.incomingPacketThreshold; // default 300 ms
}

private boolean checkLimit(long timestamp) {
    if (lastLimitedPacket != -1
        && timestamp - lastLimitedPacket < getSpamThreshold()
        && limitedPackets++ >= 8) {                 // > 8 packets in window → drop
        return false;
    }
    if (lastLimitedPacket == -1
        || timestamp - lastLimitedPacket >= getSpamThreshold()) {
        lastLimitedPacket = timestamp;
        limitedPackets = 0;                         // window reset
        return true;
    }
    return true;                                     // within window, under threshold
}
```
- Default: 8 use-actions allowed per 300 ms ≈ **26.6 use-actions/sec** sustained (peaking higher since the counter resets per window). Right-click crystal placement, bucket use, fishing, food eating, projectile use are all gated.
- Anvil/lectern/sign edit etc. are NOT gated by `checkLimit` (only place/use packets).
- Blocks even on lag: based on packet `timestamp` (server-assigned receive timestamp), not real-time, so it doesn't "soft" during a lag spike — packets queued during a freeze still consume window upon dispatch.
- **`isImmobile()` early return** — sleeping, dead, removed, freeze-immobilized players can't right-click. Useful to know when bed-bombing: a placed-then-broken bed where the player is dragged into "in bed" state for one tick can drop their place packets.

**Non-finite hit position guard:**
```java
if (!Double.isFinite(location.x()) ...) return;
```
Stops NaN/Infinity-based hit-location exploits.

**`awaitingPositionFromClient` gate:**
- If server has just teleported the player and is awaiting client ack, `handleUseItemOn` short-circuits and only sends `containerMenu.sendAllDataToRemote()` (inventory desync fix MC-99075). Place packets sent during teleport ack window are **silently dropped** (server reverts the inventory).
- Implication: forcing a teleport (e.g. via `/tp` plugin or vehicle dismount) into the same spot can cancel a pending crystal place that arrives in the same tick.

**Spawn protection bypass:** `serverLevel.paperConfig().spawn.allowUsingSignsInsideSpawnProtection && block instanceof SignBlock` allows sign edits inside spawn protection.

**`stopUsingItem()`** is called before `useItemOn` (SPIGOT-4706 — bow/crossbow drawing items should not pass through right-click on a block).

**Force inventory resend:** lines like `} else { this.player.containerMenu.sendAllDataToRemote(); }` — anywhere place is rejected (range, mayInteract fail, build height), the client's predicted inventory is corrected.

**Rogue armswing detection (handleUseItem):** raytrace from eye position re-computes the actual interaction hit; if the client's swing target doesn't match, the use is replaced with a regular interact. Defensive against custom clients that send `useItem` (offhand/airswing) but pretend to interact.

**Per-tick throttlers:**
- `tabSpamThrottler` (`TickThrottler`, configurable increment + cap) — gates tab-completion requests per tick.
- `recipeSpamPackets` — gates recipe-book auto-fill spam.
- Both ticked from `tick()` path, not packet path.

### Paper feature patches of note (selected from 31)
- `0001-Optimize-Network-Manager-and-add-advanced-packet-sup.patch`
- `0003-Entity-Activation-Range-2.0.patch` — entities outside ranges have heavily reduced ticking; ItemEntity has the special carve-out `(tickCount + getId()) % 4 == 0` to still merge.
- `0004-Anti-Xray.patch`
- `0005-Use-Velocity-compression-and-cipher-natives.patch`

---

## Folia layer — region threading

Folia is *thin* on top of Paper for 1.21.4: only **15 patches total**.

### Architecture (`0001-Region-Threading-Base.patch`, ~1.4 MB across two files)
- Built on Spottedleaf's **Moonrise** chunk system (already merged into Paper via paperweight). Folia repurposes Moonrise's chunk-data structures into per-region ownership.
- Adds `ca.spottedleaf.moonrise.common.util.TickThread.isTickThreadFor(level, blockPos, padding)` as the *one* gate everywhere. Returns true only if the calling thread owns the region containing `blockPos` (with N-block padding to allow neighbor lookup).
- Major subsystems rewritten:
  - **NearbyPlayers**: per-chunk player tracking moved out of chunk holders so chunks can change region ownership without losing player adjacency state.
  - **Chunk holder data**: `nearbyPlayers` reference is no longer stored on the chunk holder (it would be the wrong region's data on transfer).
  - **Player tick / entity tick / block-event scheduler / explosion handling / mob AI / experience orbs / vehicle handling**: all run on the region thread that owns the entity/block at tick start.

### Cross-region update suppression (`0004-Prevent-block-updates-in-non-loaded-or-non-owned-chu.patch`) — most relevant exploit-vector patch
- Padding parameter is **16 blocks** (one chunk) — updates to positions `> 16 blocks` outside owned region are **silently dropped, not deferred**.
- Affected paths:
  - `Level.updateNeighbourForOutputSignal` — comparator output propagation
  - `DetectorRailBlock.checkPressed` — minecart cart detection
  - `PoweredRailBlock.isSameRailWithPower` — rail power propagation
  - `RedStoneWireBlock.connectionsInDirection` — redstone fanout
  - `CollectingNeighborUpdater.runNext` (all three update-record types: Multi/Shape/Simple) — the unified neighbor-update queue Paper introduced. Both block-state and shape updates are suppressed.
- Comment from Spottedleaf:
  > "This is to prevent block physics from tripping thread checks by far exceeding the bounds of the current region. While this does add explicit block update suppression techniques, it's better than the server crashing."
- **Practical implications:**
  - A redstone signal that crosses a region boundary is dropped at the boundary; signals do not propagate cross-region in the same tick (and are not retried).
  - Falling-sand/water-flow neighbor updates do not cross region boundaries.
  - For PvP at a region edge: client-server desync risk if your local prediction includes a neighbor update that the server discards. GrimAC/single-thread-simulating anticheats can mispredict here.
  - **Not a crystal place exploit per se** (place is gated to the player's own region), but exploitable for some redstone-dependent contraptions and possibly for AC-bypass via boundary motion that triggers cross-region world reads.

### Other Folia minecraft patches (small/targeted)
- `0002-Max-pending-logins.patch` — caps pending-login queue depth.
- `0003-Add-chunk-system-throughput-counters-to-tps.patch` — TPS reporting includes chunk-system throughput.
- `0005-Block-reading-in-world-tile-entities-on-worldgen-thr.patch` — worldgen threads can't read tile entities (they're a region-owned resource).
- `0006-Sync-vehicle-position-to-player-position-on-player-d.patch` — at login, if a saved root vehicle is > 5 blocks from the player, snap it to the player's position. Avoids tripping thread checks during the `loadAndSpawnParentVehicle` flow.
- `0007-Region-profiler.patch` — per-region profiling.
- `0008-Add-watchdog-thread.patch` — watchdog timer per-region.

### Folia paper-patches (over Paper)
- `0001-Region-Threading-Base.patch` (288 KB) — Paper-API-side region scheduler additions, Bukkit task scheduler shims, `RegionScheduler` / `EntityScheduler` / `GlobalRegionScheduler` exposure to plugins.
- `0002-Update-Logo.patch`, `0003-Build-changes.patch`, `0004-Fix-tests-by-removing-them.patch` — non-functional.
- `0005-Region-profiler.patch`, `0006-Add-watchdog-thread.patch`, `0007-Add-TPS-From-Region.patch` — companion API for the minecraft-patches above.

---

## Take-aways for Hackware

1. **Item-merge winner inversion** — your crystal-drop / loot-merge model on Paper/Spigot must use "first-ticked wins," not "smaller-count survives." On 2b2t (Paper), the older surviving item absorbs fresh drops; merge inherits `min(age)` and `max(pickupDelay)`. Visual count is the absorber's count, not "smaller stack remains."
2. **Place rate limit is 8 per 300 ms** (Paper default). Auto-crystal logic that exceeds ~26 cps will get dropped — and dropped place packets DO NOT trigger inventory resync, the client just shows ghost crystals until the next inventory sync.
3. **`awaitingPositionFromClient` window** — any pending teleport ack causes place packets to be dropped + inventory resync. If you're forced into a teleport (knockback into air?) in the same tick as a place attempt, the place silently fails.
4. **Crystal `ExplosionPrimeEvent`** — pug servers with anti-grief plugins can null radius/fire — your damage model can't assume vanilla 6.0F radius. On 2b2t there's no plugin doing this for player crystals.
5. **Folia desync vector** — running on Folia: cross-region neighbor updates are dropped, not deferred. AC simulating single-thread world will mispredict if play happens at a region edge.
6. **`isImmobile()` use-packet drop** — sleeping/dead/freeze-immobilized players' use packets are discarded. Sleeping in a bed for 1 tick can eat your queued place.
7. **`Double.isFinite()` hit-pos guard** — NaN-position place exploits (historical) are dead.
8. **`fixInvulnerableEndCrystalExploit`** is OFF by default and must be enabled in `paper-global.yml` `unsupportedSettings`. 2b2t enables it; private servers might not.

