package me.hackware.api.manager;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.RotationUtils;
import me.hackware.client.BuildConstants;
import me.hackware.dev.ManagerDebugFeed;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Placements;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVinesBlock;
import net.minecraft.world.level.block.CaveVinesPlantBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.RodBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Centralized block-placement manager.
 * Handles placement rate-limiting, per-block cooldowns, air-place, rotation,
 * offhand swap tricks, and placement sounds.
 * <p>
 * Configuration is read from the {@link Placements} module settings.
 * Ported from Meteor's BlockPlacementManager, adapted to Hackware APIs and Mojang mappings.
 */
public class BlockPlacementManager {

    private static final BlockPlacementManager INSTANCE = new BlockPlacementManager();
    private static final Minecraft mc = Minecraft.getInstance();

    public static BlockPlacementManager get() { return INSTANCE; }

    private BlockPlacementManager() {}

    /** Register event handlers. Call once during mod init. */
    public void init() {
        EventBus.get().register(this);
    }

    // ─── State ───────────────────────────────────────────────────

    private final Map<BlockPos, Long> placeCooldowns = new ConcurrentHashMap<>();
    private final Map<BlockPos, Block> pendingSounds = new ConcurrentHashMap<>();
    private final ArrayDeque<Long> recentPlacementTimestamps = new ArrayDeque<>();

    private boolean locked = false;
    private long lastCleanupTimestamp = 0;
    /** True while BPM itself is sending a placement packet (to avoid double-counting). */
    private boolean selfSending = false;

    // ─── BPT (Blocks Per Tick) tracking ──────────────────────────
    private int tickPlacementCount = 0;

    // ─── Snap lock (matches master's lockSnapRotation) ───────────
    private static final float SNAP_TOLERANCE = 5.0f;
    private boolean snapLockActive = false;
    private float snapLockedYaw = 0f;
    private float snapLockedPitch = 0f;
    private float lastSentSnapYaw = Float.NaN;
    private float lastSentSnapPitch = Float.NaN;

    // ─── Render-time replay ─────────────────────────────────────
    // Recent placement batches are remembered briefly so unplaced positions can
    // be re-attempted on the render thread, giving an extra attempt between ticks.
    // Each entry is a single hotbar swap when replayed.
    private static final long REPLAY_EXPIRY_MS = 350L;
    private static final int REPLAY_MAX_ENTRIES = 8;
    private final ArrayDeque<ReplayEntry> replayQueue = new ArrayDeque<>();
    /** Positions accumulated during the currently open begin/end transaction. */
    private List<BlockPos> transactionPositions = null;
    private Item transactionItem = null;
    /** True while the render handler is replaying queued entries (don't re-capture). */
    private boolean replaying = false;

    private record ReplayEntry(List<BlockPos> positions, Item item, long expireAt) {}

    // ═══════════════════════════════════════════════════════════════
    //  Tick reset — BPT counter + snap lock
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onPreTick(PreTickEvent event) {
        tickPlacementCount = 0;
        snapLockActive = false;
        lastSentSnapYaw = Float.NaN;
        lastSentSnapPitch = Float.NaN;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Public API — single placement
    // ═══════════════════════════════════════════════════════════════

    /**
     * Begins a placement transaction. Swaps the item into the main hand.
     * Must be followed by {@link #placeBlock} calls and then {@link #endPlacement}.
     */
    public boolean beginPlacement(BlockPos position, BlockState state, Item item) {
        if (!PacketLimits.isNcp() && !checkLimit(System.currentTimeMillis(), false)) return false;
        if (locked) return false;
        if (!checkPlacement(item, position, state)) return false;
        if (!SwapManager.get().beginSwap(item, true)) return false;

        locked = true;
        transactionItem = item;
        transactionPositions = new ArrayList<>(1);
        transactionPositions.add(position.immutable());
        return true;
    }

    /**
     * Begins a placement transaction with a list of positions.
     * Succeeds if at least one position is valid for placement.
     */
    public boolean beginPlacement(List<BlockPos> positions, Item item) {
        if (!PacketLimits.isNcp() && !checkLimit(System.currentTimeMillis(), false)) return false;
        if (locked) return false;

        boolean anyValid = false;
        for (BlockPos pos : positions) {
            if (checkPlacement(item, pos)) { anyValid = true; break; }
        }
        if (!anyValid) return false;

        if (!SwapManager.get().beginSwap(item, true)) return false;

        locked = true;
        transactionItem = item;
        transactionPositions = new ArrayList<>(positions.size());
        for (BlockPos pos : positions) {
            if (pos != null) transactionPositions.add(pos.immutable());
        }
        return true;
    }

    /**
     * Places a single block. Must be called between {@link #beginPlacement} and {@link #endPlacement},
     * or standalone (will use SwapManager internally).
     */
    public boolean placeBlock(Item item, BlockPos blockPos) {
        return placeBlock(item, blockPos, mc.level.getBlockState(blockPos));
    }

    public boolean placeBlock(Item item, BlockPos blockPos, BlockState state) {
        Placements cfg = Placements.get();
        if (cfg == null) return false;

        long currentTime = System.currentTimeMillis();
        if (isOverBpsCap(currentTime)) return false;
        if (isOverBptCap()) return false;
        if (!checkPlacement(item, blockPos, state)) return false;

        // Per-block cooldown
        Long lastPlace = placeCooldowns.get(blockPos);
        if (lastPlace != null && currentTime - lastPlace < cfg.blockPlacePerBlockCooldown.get()) {
            return false;
        }

        if (!PacketLimits.isNcp() && !checkLimit(currentTime, true)) return false;

        PlaceTarget target = createPlaceTarget(blockPos, state, null);

        placeCooldowns.put(blockPos, currentTime);
        recordPlacement(currentTime);
        consumeBpt();

        boolean grimAirPlaceSwap = target.grimAirPlaceSwap;
        InteractionHand placeHand = InteractionHand.MAIN_HAND;

        if (grimAirPlaceSwap) {
            PacketLimits limits = PacketLimits.get();
            if (limits == null || !limits.offhandLimiter.canConsume()) return false;
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
            placeHand = InteractionHand.OFF_HAND;
        }

        maybeBreakInstaBreakable(target);
        sendPlacePacket(placeHand, target);

        if (grimAirPlaceSwap) {
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
        }

        pendingSounds.put(target.pos.immutable(), Block.byItem(item));
        purgeStaleEntries(currentTime);
        return true;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Public API — batch placement
    // ═══════════════════════════════════════════════════════════════

    /**
     * Batch placement — keeps the swap open and sends multiple placement packets.
     * Returns the positions that were actually placed.
     */
    public List<BlockPos> placeBlocksBatch(List<BlockPos> blocks, Item item) {
        List<BlockPos> placed = new ArrayList<>();
        if (mc.level == null || mc.player == null) return placed;
        if (blocks == null || blocks.isEmpty()) return placed;
        if (!PacketLimits.isNcp() && !checkLimit(System.currentTimeMillis(), false)) return placed;
        if (locked) return placed;

        List<PlaceTarget> targets = new ArrayList<>(blocks.size());
        for (BlockPos pos : blocks) {
            if (pos == null) continue;
            BlockState state = mc.level.getBlockState(pos);
            if (!checkPlacement(item, pos, state)) continue;
            targets.add(createPlaceTarget(pos, state, null));
        }
        if (targets.isEmpty()) return placed;

        if (!SwapManager.get().beginSwap(item, true)) return placed;
        locked = true;

        boolean useOffhand = false;
        for (PlaceTarget t : targets) {
            if (t.grimAirPlaceSwap) { useOffhand = true; break; }
        }
        InteractionHand hand = useOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

        if (useOffhand) {
            PacketLimits limits = PacketLimits.get();
            if (limits == null || limits.offhandLimiter.getRemaining() < 2) {
                locked = false;
                SwapManager.get().endSwap(true);
                return placed;
            }
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
        }

        try {
            for (PlaceTarget target : targets) {
                if (placeBlockInternal(item, target, hand) > 0) placed.add(target.pos);
            }
        } finally {
            if (useOffhand) {
                mc.getConnection().send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
            }
            boolean wasContainerSwap = SwapManager.get().isInstantSwapContainerBased();
            locked = false;
            SwapManager.get().endSwap(true);
            if (wasContainerSwap && !placed.isEmpty() && mc.player != null) {
                mc.player.inventoryMenu.incrementStateId();
            }
        }
        // Remember the full intent set (not just what landed) so the render thread can
        // retry positions that failed packet-level checks (rate limit, range, etc.).
        List<BlockPos> intent = new ArrayList<>(targets.size());
        for (PlaceTarget t : targets) intent.add(t.pos.immutable());
        pushReplay(intent, item);

        if (BuildConstants.DEV_BUILD && !placed.isEmpty()) {
            ManagerDebugFeed.get().logPlacementBatch(inferCaller(),
                    item.toString(), blocks.size(), placed.size());
        }

        return placed;
    }

    /**
     * Batch placement with desired block states (for oriented slabs, stairs, etc.).
     */
    public List<BlockPos> placeBlocksBatchWithState(List<PlacementRequest> blocks, Item item) {
        List<BlockPos> placed = new ArrayList<>();
        if (mc.level == null || mc.player == null) return placed;
        if (blocks == null || blocks.isEmpty()) return placed;
        if (!PacketLimits.isNcp() && !checkLimit(System.currentTimeMillis(), false)) return placed;
        if (locked) return placed;

        List<PlaceTarget> targets = new ArrayList<>(blocks.size());
        for (PlacementRequest req : blocks) {
            if (req == null || req.pos() == null) continue;
            BlockState state = mc.level.getBlockState(req.pos());
            if (!checkPlacement(item, req.pos(), state, req.desiredState())) continue;
            targets.add(createPlaceTarget(req.pos(), state, req.desiredState()));
        }
        if (targets.isEmpty()) return placed;

        if (!SwapManager.get().beginSwap(item, true)) return placed;
        locked = true;

        boolean useOffhand = false;
        for (PlaceTarget t : targets) {
            if (t.grimAirPlaceSwap) { useOffhand = true; break; }
        }
        InteractionHand hand = useOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

        if (useOffhand) {
            PacketLimits limits = PacketLimits.get();
            if (limits == null || limits.offhandLimiter.getRemaining() < 2) {
                locked = false;
                SwapManager.get().endSwap(true);
                return placed;
            }
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
        }

        try {
            for (PlaceTarget target : targets) {
                if (placeBlockInternal(item, target, hand) > 0) placed.add(target.pos);
            }
        } finally {
            if (useOffhand) {
                mc.getConnection().send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
            }
            boolean wasContainerSwap = SwapManager.get().isInstantSwapContainerBased();
            locked = false;
            SwapManager.get().endSwap(true);
            if (wasContainerSwap && !placed.isEmpty() && mc.player != null) {
                mc.player.inventoryMenu.incrementStateId();
            }
        }        List<BlockPos> intent = new ArrayList<>(targets.size());
        for (PlaceTarget t : targets) intent.add(t.pos.immutable());
        pushReplay(intent, item);        return placed;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Public API — end placement transaction
    // ═══════════════════════════════════════════════════════════════

    public void endPlacement() {
        if (!locked) return;
        boolean wasContainerSwap = SwapManager.get().isInstantSwapContainerBased();
        locked = false;
        SwapManager.get().endSwap(true);
        if (wasContainerSwap && mc.player != null) {
            mc.player.inventoryMenu.incrementStateId();
        }
        // Capture this transaction so the render thread can re-attempt unplaced positions.
        if (transactionPositions != null && transactionItem != null && !transactionPositions.isEmpty()) {
            pushReplay(transactionPositions, transactionItem);
        }
        transactionPositions = null;
        transactionItem = null;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Render-time replay
    // ═══════════════════════════════════════════════════════════════

    private void pushReplay(List<BlockPos> positions, Item item) {
        // Render-time replay disabled — causes phantom placements from stale batches.
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (mc.level == null || mc.player == null) return;
        if (locked) return;
        Placements cfg = Placements.get();
        if (cfg == null || !cfg.renderPlace.get()) return;
        if (replayQueue.isEmpty()) return;

        long now = System.currentTimeMillis();
        List<ReplayEntry> snapshot;
        synchronized (replayQueue) {
            // Drop expired entries up front.
            Iterator<ReplayEntry> it = replayQueue.iterator();
            while (it.hasNext()) {
                if (it.next().expireAt < now) it.remove();
            }
            if (replayQueue.isEmpty()) return;
            snapshot = new ArrayList<>(replayQueue);
        }

        for (ReplayEntry entry : snapshot) {
            if (locked) return;
            List<BlockPos> pending = new ArrayList<>(entry.positions.size());
            for (BlockPos pos : entry.positions) {
                if (mc.level.getBlockState(pos).isAir() && !isOnPlaceCooldown(pos)) {
                    pending.add(pos);
                }
            }
            if (pending.isEmpty()) continue;

            // Single begin/end swap cycle per entry — mirrors the tick path.
            replaying = true;
            try {
                if (!beginPlacement(pending, entry.item)) continue;
                try {
                    for (BlockPos pos : pending) placeBlock(entry.item, pos);
                } finally {
                    endPlacement();
                }
            } finally {
                replaying = false;
            }
        }

        synchronized (replayQueue) {
            // Prune entries whose positions are now all non-air (fully placed).
            Iterator<ReplayEntry> it = replayQueue.iterator();
            while (it.hasNext()) {
                ReplayEntry e = it.next();
                boolean anyOpen = false;
                for (BlockPos pos : e.positions) {
                    if (mc.level.getBlockState(pos).isAir()) { anyOpen = true; break; }
                }
                if (!anyOpen) it.remove();
            }
        }
    }

    public void forceResetPlaceCooldown(BlockPos blockPos) {
        placeCooldowns.remove(blockPos);
    }

    /** Returns true if the position is still on per-block retry cooldown. */
    public boolean isOnPlaceCooldown(BlockPos blockPos) {
        Placements cfg = Placements.get();
        if (cfg == null) return false;
        Long lastPlace = placeCooldowns.get(blockPos);
        return lastPlace != null && System.currentTimeMillis() - lastPlace < cfg.blockPlacePerBlockCooldown.get();
    }

    /** Returns how many placement packets can still be sent in the current rate-limit window. */
    public int getRemainingBudget() {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return Integer.MAX_VALUE;
        return limits.interactionLimiter.getRemaining();
    }

    /** Returns packets sent in the current rate-limit window (0 when idle/reset). */
    public int getPacketsSent() {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return 0;
        return limits.interactionLimiter.getPacketsSent();
    }

    /** Returns the timestamp the current rate-limit window started, or -1 if idle. */
    public long getWindowStartTimestamp() {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return -1;
        return limits.interactionLimiter.getWindowStart();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Placement validation
    // ═══════════════════════════════════════════════════════════════

    public boolean checkPlacement(Item item, BlockPos blockPos) {
        return checkPlacement(item, blockPos, mc.level.getBlockState(blockPos));
    }

    public boolean checkPlacement(Item item, BlockPos blockPos, BlockState state) {
        return checkPlacement(item, blockPos, state, null);
    }

    /**
     * Returns true if the given non-replaceable block can be insta-broken (zero hardness)
     * and therefore should be cleared with a break packet immediately before placement.
     * Used to allow placing onto things like tnt, scaffolding, torches, redstone, etc.
     * without performing an extra inventory swap.
     */
    public static boolean isInstaBreakAndShouldClear(BlockState state, BlockPos blockPos) {
        if (mc.level == null || state == null || state.isAir()) return false;
        if (state.canBeReplaced()) return false;
        float hardness = state.getDestroySpeed(mc.level, blockPos);
        return hardness == 0f;
    }

    /**
     * Returns true if a block can be placed at this position (either the block is replaceable,
     * or it's an insta-breakable block that BPM will clear with a break packet before placing).
     * Use this from modules (Surround, AutoTrap, etc.) instead of a raw {@code canBeReplaced()}
     * check so insta-breakable blocks like tnt/scaffolding/torches are not skipped.
     */
    public static boolean canPlaceOver(BlockPos pos) {
        if (mc.level == null || pos == null) return false;
        BlockState state = mc.level.getBlockState(pos);
        return state.canBeReplaced() || isInstaBreakAndShouldClear(state, pos);
    }

    public boolean checkPlacement(Item item, BlockPos blockPos, BlockState state, BlockState desiredState) {
        if (mc.level == null || mc.player == null) return false;
        Placements cfg = Placements.get();
        if (cfg == null) return false;

        if (canMergeIntoDoubleSlab(item, state, desiredState)) return true;

        if (!cfg.blockAirPlace.get() && !cfg.blockAirPlaceGrimV2.get() && getPlaceOnDirection(blockPos) == null) {
            return false;
        }

        // Allow placing on non-replaceable blocks if they are insta-breakable (e.g. tnt,
        // scaffolding, torches). These will be cleared with a break packet right before
        // the placement packet is sent. Replaceable blocks (snow layers, grass, fluids,
        // etc.) auto-clear server-side on placement and don't need this.
        if (!state.canBeReplaced() && !isInstaBreakAndShouldClear(state, blockPos)) return false;

        if (!net.minecraft.world.level.Level.isInSpawnableBounds(blockPos)) return false;

        // Reject positions outside the world border or build height limits
        if (mc.level.isOutsideBuildHeight(blockPos)) return false;
        if (!mc.level.getWorldBorder().isWithinBounds(blockPos)) return false;

        Block block = Block.byItem(item);
        BlockState defaultState = block.defaultBlockState();
        if (!mc.level.isUnobstructed(defaultState, blockPos, CollisionContext.empty())) return false;

        return true;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Packet receive — sounds & cooldown reset
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        // Count vanilla outgoing interactions (trapdoors, item frames, normal placing, etc.)
        if (event.isSend() && !selfSending && event.getPacket() instanceof ServerboundUseItemOnPacket useOn) {
            // End crystal "placement" is actually an item-use that spawns an entity —
            // the server doesn't treat it as a block placement, so it shouldn't burn
            // a slot in our block-placement interaction limiter.
            if (!isCrystalInteraction(useOn)) {
                checkLimit(System.currentTimeMillis(), true);
            }
        }

        if (!event.isReceive()) return;
        if (!(event.getPacket() instanceof ClientboundBlockUpdatePacket packet)) return;

        if (!packet.getBlockState().isAir()) {
            placeCooldowns.remove(packet.getPos());

            Block placedBlock = pendingSounds.remove(packet.getPos());
            Placements cfg = Placements.get();
            if (placedBlock != null && packet.getBlockState().is(placedBlock) && cfg != null && cfg.blockAirPlacePlaySounds.get()) {
                mc.execute(() -> playPlacementSound(placedBlock, packet.getPos()));
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Place-on direction (find a solid neighbour)
    // ═══════════════════════════════════════════════════════════════

    public static Direction getPlaceOnDirection(BlockPos pos) {
        if (pos == null || mc.level == null || mc.player == null) return null;

        Direction best = null;
        double bestDist = Double.MAX_VALUE;
        for (Direction dir : Direction.values()) {
            if (mc.level.getBlockState(pos.relative(dir)).isAir()) continue;

            Vec3 faceCenter = Vec3.atCenterOf(pos).relative(dir, 0.5);
            double dist = mc.player.getEyePosition().distanceToSqr(faceCenter);
            if (dist < bestDist) {
                best = dir;
                bestDist = dist;
            }
        }
        return best;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Internal placement
    // ═══════════════════════════════════════════════════════════════

    private int placeBlockInternal(Item item, PlaceTarget target, InteractionHand hand) {
        Placements cfg = Placements.get();
        if (cfg == null) return 0;

        long currentTime = System.currentTimeMillis();
        if (isOverBpsCap(currentTime)) return 0;
        if (isOverBptCap()) return 0;

        BlockState currentState = mc.level.getBlockState(target.pos);
        if (!checkPlacement(item, target.pos, currentState, target.desiredState)) return 0;

        Long lastPlace = placeCooldowns.get(target.pos);
        if (lastPlace != null && currentTime - lastPlace < cfg.blockPlacePerBlockCooldown.get()) {
            return 0;
        }

        if (!PacketLimits.isNcp() && !checkLimit(currentTime, true)) return 0;

        placeCooldowns.put(target.pos, currentTime);
        recordPlacement(currentTime);
        consumeBpt();

        maybeBreakInstaBreakable(target);
        sendPlacePacket(hand, target);
        pendingSounds.put(target.pos.immutable(), Block.byItem(item));
        return 1;
    }

    /**
     * If the target position currently holds a non-replaceable insta-breakable block
     * (tnt, scaffolding, torches, etc.), send a START/STOP destroy pair so the server
     * clears the block immediately before processing the upcoming place packet. The
     * server processes packets in order, so the place packet sees an empty position.
     * No inventory swap is performed — hardness-0 blocks break with any item in hand.
     */
    private void maybeBreakInstaBreakable(PlaceTarget target) {
        if (mc.level == null) return;
        BlockState live = mc.level.getBlockState(target.pos);
        if (!isInstaBreakAndShouldClear(live, target.pos)) return;

        Direction breakFace = target.hitSide != null ? target.hitSide : Direction.UP;

        // Instabreak sequence: STOP, START, STOP. The server's instabreak path
        // (hardness == 0) destroys the block on START and does not touch the
        // destroyPos / hasDelayedDestroy slot, so this won't conflict with
        // SilentMine. Each packet is sequenced so client prediction stays balanced.
        sendBreakAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,  target.pos, breakFace);
        sendBreakAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, target.pos, breakFace);
        sendBreakAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,  target.pos, breakFace);

        // Set the block to air locally so the immediately-following place packet's
        // hit-result and prediction-state see an empty target (matches what the server
        // will see after processing our break, since packets are processed in order).
        mc.level.setBlock(target.pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void sendBreakAction(ServerboundPlayerActionPacket.Action action, BlockPos pos, Direction face) {
        var handler = mc.level.getBlockStatePredictionHandler();
        int seq = handler.startPredicting().currentSequence();
        handler.close();
        mc.getConnection().send(new ServerboundPlayerActionPacket(action, pos, face, seq));
    }

    private void sendPlacePacket(InteractionHand hand, PlaceTarget target) {
        BlockHitResult hitResult = new BlockHitResult(target.hitPos, target.hitSide, target.neighbour, target.insideBlock);

        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logPlacement("place", inferCaller(),
                    transactionItem != null ? transactionItem.toString() : "?",
                    target.pos.toShortString(),
                    String.format(Locale.US, "%.2f, %.2f, %.2f", target.hitPos.x, target.hitPos.y, target.hitPos.z),
                    target.hitSide.name(),
                    target.neighbour.toShortString(),
                    target.insideBlock);
        }

        Placements cfg = Placements.get();
        boolean simulate = cfg != null && cfg.simulatePlace.get();

        selfSending = true;
        try {
            if (simulate) {
                // Simulate placement — goes through the vanilla gameMode code path
                // which handles client-side prediction properly and avoids Grim AC
                // flags that raw packets can cause.
                mc.gameMode.useItemOn(mc.player, hand, hitResult);
            } else {
                // Raw packet send — we only need the sequence number for the packet.
                // Close immediately so isPredicting doesn't stay permanently true,
                // which would cause every subsequent ClientLevel.setBlock call
                // (including from mixins like noEndCrystalFire) to store prediction
                // entries that trigger syncBlockState → absSnapTo on ACK flush.
                var handler = mc.level.getBlockStatePredictionHandler();
                int seq = handler.startPredicting().currentSequence();
                handler.close();
                mc.getConnection().send(new ServerboundUseItemOnPacket(hand, hitResult, seq));
            }
        } finally {
            selfSending = false;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Rate limiting
    // ═══════════════════════════════════════════════════════════════

    private boolean checkLimit(long timestamp, boolean incrementLimit) {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return true;
        return limits.interactionLimiter.checkLimit(timestamp, incrementLimit);
    }

    /**
     * True if this outgoing UseItemOn is using an end crystal — those are item-use
     * interactions that spawn an entity, not block placements, so they shouldn't
     * be counted against the block placement interaction limiter.
     */
    private boolean isCrystalInteraction(ServerboundUseItemOnPacket pkt) {
        if (mc.player == null) return false;
        Item item = mc.player.getItemInHand(pkt.getHand()).getItem();
        return item == Items.END_CRYSTAL;
    }

    private boolean isOverBpsCap(long currentTime) {
        Placements cfg = Placements.get();
        if (cfg == null) return false;

        while (!recentPlacementTimestamps.isEmpty() && currentTime - recentPlacementTimestamps.peekFirst() > 1000) {
            recentPlacementTimestamps.pollFirst();
        }
        return false;//recentPlacementTimestamps.size() >= cfg.blocksPerSecondCap.get();
    }

    /** Returns true if the per-tick BPT cap (NCP only) has been reached. */
    private boolean isOverBptCap() {
        if (!PacketLimits.isNcp()) return false;
        Placements cfg = Placements.get();
        if (cfg == null) return false;
        return tickPlacementCount >= cfg.blocksPerTick.get();
    }

    /** Increments the per-tick BPT counter. Call after a successful placement. */
    private void consumeBpt() {
        if (!PacketLimits.isNcp()) return;
        tickPlacementCount++;
    }

    private void recordPlacement(long currentTime) {
        recentPlacementTimestamps.addLast(currentTime);
    }

    private void purgeStaleEntries(long currentTime) {
        if (currentTime - lastCleanupTimestamp < 5000) return;
        lastCleanupTimestamp = currentTime;
        placeCooldowns.values().removeIf(t -> currentTime - t > 10_000);
        pendingSounds.entrySet().removeIf(e -> {
            Long cd = placeCooldowns.get(e.getKey());
            return cd == null || currentTime - cd > 5000;
        });
    }

    // ═══════════════════════════════════════════════════════════════
    //  Slab merging
    // ═══════════════════════════════════════════════════════════════

    private boolean canMergeIntoDoubleSlab(Item item, BlockState currentState, BlockState desiredState) {
        if (item == null || currentState == null || desiredState == null) return false;
        if (!(item instanceof BlockItem blockItem)) return false;

        if (!desiredState.hasProperty(BlockStateProperties.SLAB_TYPE)
                || desiredState.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE) {
            return false;
        }

        if (!currentState.hasProperty(BlockStateProperties.SLAB_TYPE)) return false;
        SlabType currentType = currentState.getValue(BlockStateProperties.SLAB_TYPE);
        if (currentType == SlabType.DOUBLE) return false;

        Block slabBlock = desiredState.getBlock();
        return currentState.is(slabBlock) && blockItem.getBlock() == slabBlock;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Place target creation
    // ═══════════════════════════════════════════════════════════════

    private boolean shouldRotate(Direction dir) {
        Placements cfg = Placements.get();
        if (cfg == null) return false;
        if (dir != null) return true;
        return cfg.blockAirPlace.get() && cfg.blockAirPlaceForce.get();
    }

    private PlaceTarget createPlaceTarget(BlockPos pos, BlockState state, BlockState desiredState) {
        Placements cfg = Placements.get();

        // Handle slab merging
        if (desiredState != null && canMergeIntoDoubleSlab(
                desiredState.getBlock().asItem(), state, desiredState)
                && state.hasProperty(BlockStateProperties.SLAB_TYPE)) {
            SlabType currentType = state.getValue(BlockStateProperties.SLAB_TYPE);
            Direction mergeSide = currentType == SlabType.TOP ? Direction.DOWN : Direction.UP;
            double y = pos.getY() + (currentType == SlabType.TOP ? 0.499 : 0.501);
            Vec3 hitPos = new Vec3(pos.getX() + 0.5, y, pos.getZ() + 0.5);

            return new PlaceTarget(pos.immutable(), state, mergeSide, hitPos,
                    pos.immutable(), mergeSide, false, false, desiredState, true);
        }

        // Special case: HopperBlock orientation is determined by the clicked face
        // (server uses context.getClickedFace().getOpposite() as the facing direction),
        // so we must click the block in the desired facing direction rather than the
        // closest solid neighbor.
        if (desiredState != null && desiredState.getBlock() instanceof HopperBlock) {
            Direction hopperFacing = desiredState.getValue(HopperBlock.FACING);
            Direction correctHitSide = hopperFacing.getOpposite();
            BlockPos facingNeighbour = pos.relative(hopperFacing);
            BlockState facingBlockState = mc.level.getBlockState(facingNeighbour);
            boolean facingIsSolid = !facingBlockState.isAir() && !facingBlockState.canBeReplaced();
            if (facingIsSolid) {
                // Click the back face of the block in the facing direction.
                Vec3 hopperHitPos = Vec3.atCenterOf(pos).relative(hopperFacing, 0.5);
                return new PlaceTarget(pos.immutable(), state, hopperFacing, hopperHitPos,
                        facingNeighbour, correctHitSide, false, false, desiredState, false);
            } else if (cfg != null && cfg.blockAirPlace.get()) {
                // Air-place fallback: click inside the target block with the correct face.
                Vec3 hopperHitPos = getAirPlaceHitPos(pos, correctHitSide);
                boolean hopperGrimSwap = !cfg.blockAirPlaceGrimV2.get();
                return new PlaceTarget(pos.immutable(), state, correctHitSide, hopperHitPos,
                        pos.immutable(), correctHitSide, true, hopperGrimSwap, desiredState, false);
            }
            // No usable neighbor and no air-place — fall through to normal logic.
        }

        // Special case: cave vines (glow berries) must be placed by clicking the BOTTOM face
        // of the block directly above — the server derives vine direction from the clicked face.
        if (desiredState != null && (desiredState.getBlock() instanceof CaveVinesBlock
                || desiredState.getBlock() instanceof CaveVinesPlantBlock)) {
            BlockPos above = pos.above();
            BlockState aboveState = mc.level.getBlockState(above);
            boolean aboveAttachable = !aboveState.isAir() && !aboveState.canBeReplaced();
            if (aboveAttachable) {
                Vec3 vineHitPos = Vec3.atCenterOf(pos).relative(Direction.UP, 0.5);
                return new PlaceTarget(pos.immutable(), state, Direction.UP, vineHitPos,
                        above, Direction.DOWN, false, false, desiredState, false);
            } else if (cfg != null && cfg.blockAirPlace.get()) {
                Vec3 vineHitPos = getAirPlaceHitPos(pos, Direction.DOWN);
                boolean vineGrimSwap = !cfg.blockAirPlaceGrimV2.get();
                return new PlaceTarget(pos.immutable(), state, Direction.DOWN, vineHitPos,
                        pos.immutable(), Direction.DOWN, true, vineGrimSwap, desiredState, false);
            }
            // No attachable block above and no air-place — fall through to normal logic.
        }

        Direction placeSide = getPlaceOnDirection(pos);
        boolean forceAir = cfg != null && cfg.blockAirPlace.get() && cfg.blockAirPlaceForce.get();
        boolean airPlace = placeSide == null || forceAir;

        Direction dir;
        Vec3 hitPos;
        BlockPos neighbour;
        Direction hitSide;
        boolean insideBlock;

        if (airPlace) {
            PreferredAirPlace preferred = desiredState != null ? getPreferredAirPlace(pos, desiredState) : null;
            dir = preferred != null ? preferred.dir : getAirPlaceDirection(pos);
            hitPos = preferred != null ? preferred.hitPos : getAirPlaceHitPos(pos, dir);
            neighbour = pos;
            hitSide = dir;
            insideBlock = true;
        } else {
            dir = placeSide;
            hitPos = Vec3.atCenterOf(pos).relative(dir, 0.5);
            neighbour = pos.relative(dir);
            hitSide = dir.getOpposite();
            insideBlock = false;
        }

        if (desiredState != null) {
            AdjustedHit adjusted = adjustHitForHalfBlock(pos, desiredState, hitPos, hitSide);
            if (adjusted == null) adjusted = adjustHitForAxisBlock(pos, desiredState, hitPos, hitSide);
            if (adjusted == null) adjusted = adjustHitForFacingBlock(pos, desiredState, hitPos, hitSide);
            if (adjusted != null) {
                hitPos = adjusted.hitPos;
                hitSide = adjusted.hitSide;
            }
        }

        boolean grimAirPlaceSwap = cfg != null
                && cfg.blockAirPlace.get()
                && !cfg.blockAirPlaceGrimV2.get()
                && airPlace;

        return new PlaceTarget(pos.immutable(), state, dir, hitPos, neighbour, hitSide, insideBlock,
                grimAirPlaceSwap, desiredState, false);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Air-place helpers
    // ═══════════════════════════════════════════════════════════════

    private PreferredAirPlace getPreferredAirPlace(BlockPos pos, BlockState desiredState) {
        if (desiredState == null) return null;

        Direction dir = null;
        if (desiredState.hasProperty(BlockStateProperties.SLAB_TYPE)) {
            SlabType type = desiredState.getValue(BlockStateProperties.SLAB_TYPE);
            if (type == SlabType.TOP) dir = Direction.UP;
            else if (type == SlabType.BOTTOM) dir = Direction.DOWN;
        }

        if (dir == null && desiredState.hasProperty(BlockStateProperties.HALF)) {
            Half half = desiredState.getValue(BlockStateProperties.HALF);
            dir = half == Half.TOP ? Direction.UP : Direction.DOWN;
        }

        if (dir == null && desiredState.hasProperty(BlockStateProperties.FACING)
                && desiredState.getBlock() instanceof RodBlock) {
            dir = desiredState.getValue(BlockStateProperties.FACING);
        }

        if (dir == null) return null;
        return new PreferredAirPlace(dir, getAirPlaceHitPos(pos, dir));
    }

    private AdjustedHit adjustHitForFacingBlock(BlockPos pos, BlockState desiredState, Vec3 hitPos, Direction hitSide) {
        if (desiredState == null || !desiredState.hasProperty(BlockStateProperties.FACING)) return null;
        if (!(desiredState.getBlock() instanceof RodBlock)) return null;
        Direction facing = desiredState.getValue(BlockStateProperties.FACING);
        if (facing == hitSide) return null;
        return new AdjustedHit(hitPos, facing);
    }

    private AdjustedHit adjustHitForHalfBlock(BlockPos pos, BlockState desiredState, Vec3 hitPos, Direction hitSide) {
        if (desiredState == null || pos == null || hitPos == null || hitSide == null) return null;

        boolean top = false;
        boolean shouldAdjust = false;

        if (desiredState.hasProperty(BlockStateProperties.SLAB_TYPE)) {
            SlabType type = desiredState.getValue(BlockStateProperties.SLAB_TYPE);
            if (type == SlabType.DOUBLE) return null;
            top = type == SlabType.TOP;
            shouldAdjust = true;
        }

        if (!shouldAdjust && desiredState.hasProperty(BlockStateProperties.HALF)) {
            Half half = desiredState.getValue(BlockStateProperties.HALF);
            top = half == Half.TOP;
            shouldAdjust = true;
        }

        if (!shouldAdjust) return null;

        double y = pos.getY() + (top ? 0.9 : 0.1);
        Vec3 adjustedPos = new Vec3(hitPos.x, y, hitPos.z);
        Direction adjustedSide = top ? Direction.DOWN : Direction.UP;
        return new AdjustedHit(adjustedPos, adjustedSide);
    }

    private AdjustedHit adjustHitForAxisBlock(BlockPos pos, BlockState desiredState, Vec3 hitPos, Direction hitSide) {
        if (desiredState == null || pos == null || hitPos == null || hitSide == null) return null;
        if (!desiredState.hasProperty(BlockStateProperties.AXIS)) return null;

        Direction.Axis axis = desiredState.getValue(BlockStateProperties.AXIS);
        Direction adjustedSide = switch (axis) {
            case X -> Direction.EAST;
            case Z -> Direction.SOUTH;
            case Y -> Direction.UP;
        };

        Vec3 adjustedPos = getAirPlaceHitPos(pos, adjustedSide);
        return new AdjustedHit(adjustedPos, adjustedSide);
    }

    private Direction getAirPlaceDirection(BlockPos pos) {
        if (mc.player == null) return Direction.UP;

        Vec3 eyePos = mc.player.getEyePosition();
        Direction bestDir = Direction.UP;
        double bestDist = Double.MAX_VALUE;

        for (Direction dir : Direction.values()) {
            Vec3 face = getAirPlaceHitPos(pos, dir);
            double dist = eyePos.distanceToSqr(face);
            if (dist < bestDist) {
                bestDist = dist;
                bestDir = dir;
            }
        }
        return bestDir;
    }

    private Vec3 getAirPlaceHitPos(BlockPos pos, Direction dir) {
        Vec3 hitPos = Vec3.atCenterOf(pos);
        if (dir != null) {
            hitPos = hitPos.relative(dir, 0.5);
        }
        return hitPos;
    }

    /**
     * Remove a pending sound entry so the client-side sound is not played
     * when the server confirms the block update (avoids double sounds).
     */
    public void removePendingSound(BlockPos pos) {
        pendingSounds.remove(pos);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Sound helper
    // ═══════════════════════════════════════════════════════════════

    private void playPlacementSound(Block block, BlockPos pos) {
        if (mc.level == null || mc.player == null) return;

        SoundType soundType = block.defaultBlockState().getSoundType();
        float volume = (soundType.getVolume() + 1f) / 2f;
        float pitch = soundType.getPitch() * 0.8f;
        mc.level.playSound(mc.player, pos, soundType.getPlaceSound(), SoundSource.BLOCKS, volume, pitch);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Debug caller inference
    // ═══════════════════════════════════════════════════════════════

    private static String inferCaller() {
        return StackWalker.getInstance().walk(frames -> frames
                .map(StackWalker.StackFrame::getClassName)
                .filter(name -> name.startsWith("me.hackware.client.systems.modules.")
                        || name.startsWith("me.hackware.api.manager."))
                .filter(name -> !name.equals(BlockPlacementManager.class.getName()))
                .findFirst()
                .map(name -> {
                    int last = name.lastIndexOf('.');
                    return last >= 0 ? name.substring(last + 1) : name;
                })
                .orElse("unknown"));
    }

    // ═══════════════════════════════════════════════════════════════
    //  Internal types
    // ═══════════════════════════════════════════════════════════════

    private static class PlaceTarget {
        final BlockPos pos;
        final Direction dir;
        final Vec3 hitPos;
        final BlockPos neighbour;
        final Direction hitSide;
        final boolean insideBlock;
        final boolean grimAirPlaceSwap;
        final BlockState desiredState;
        final boolean forceSilentLook;

        PlaceTarget(BlockPos pos, BlockState state, Direction dir, Vec3 hitPos,
                    BlockPos neighbour, Direction hitSide, boolean insideBlock,
                    boolean grimAirPlaceSwap, BlockState desiredState, boolean forceSilentLook) {
            this.pos = pos;
            this.dir = dir;
            this.hitPos = hitPos;
            this.neighbour = neighbour;
            this.hitSide = hitSide;
            this.insideBlock = insideBlock;
            this.grimAirPlaceSwap = grimAirPlaceSwap;
            this.desiredState = desiredState;
            this.forceSilentLook = forceSilentLook;
        }
    }

    public record PlacementRequest(BlockPos pos, BlockState desiredState) {}

    private record PreferredAirPlace(Direction dir, Vec3 hitPos) {}

    private record AdjustedHit(Vec3 hitPos, Direction hitSide) {}
}
