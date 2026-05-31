package me.hackware.client.systems.modules.categories.world;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.PacketManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Placements;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Automatically builds a nether portal frame in front of the player,
 * then lights it with flint and steel.
 * <p>
 * Uses the same placement queuing system as {@link Scaffold} — reads
 * the interaction limiter budget and per-block retry delay from
 * {@link Placements}, builds a batch each tick, and feeds it to
 * {@link BlockPlacementManager#placeBlocksBatchWithState}.
 */
public class AutoPortal extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Singleton ───────────────────────────────────────────────

    private static AutoPortal INSTANCE;
    public static AutoPortal get() { return INSTANCE; }

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    private final NumberSetting<Integer> retryDelay = addSettings(
            new NumberSetting<>("RetryDelay",
                    "Milliseconds to wait before retrying a failed block placement.", 200)
                    .min(0).max(1000).step(25));

    private final SettingGroup renderGroup = addSettings(
            new SettingGroup("Render", "Render the portal frame as it's being placed.")
                    .toggleable().defaultValue(true));

    private final NumberSetting<Integer> fillOpacity = renderGroup.addSettings(
            new NumberSetting<>("FillOpacity", "Alpha for filled box render.", 25)
                    .min(0).max(255));

    private final NumberSetting<Integer> outlineOpacity = renderGroup.addSettings(
            new NumberSetting<>("OutlineOpacity", "Alpha for outline render.", 180)
                    .min(0).max(255));

    private final ColorSetting pendingColor = renderGroup.addSettings(
            new ColorSetting("PendingColor", "Color for blocks not yet placed.", 0x6464FF));

    private final ColorSetting activeColor = renderGroup.addSettings(
            new ColorSetting("ActiveColor", "Color for blocks being actively placed.", 0xFFAA00));

    private final ColorSetting placedColor = renderGroup.addSettings(
            new ColorSetting("PlacedColor", "Color for blocks already placed.", 0x55FF55));

    // ═══════════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════════

    private final List<BlockPos> targets = new ArrayList<>();
    private final Map<BlockPos, Long> lastPlacementAttemptMs = new HashMap<>();
    private final List<BlockPos> nextBatchPreview = new ArrayList<>();
    private final List<BlockPos> activeBatch = new ArrayList<>();

    /** Ticks since the last target was placed — gates the flint & steel. */
    private int confirmTicks = -1;

    // ═══════════════════════════════════════════════════════════════
    //  Constructor / Lifecycle
    // ═══════════════════════════════════════════════════════════════

    public AutoPortal() {
        super("AutoPortal", "Builds and lights a nether portal in front of you.", Category.WORLD);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        targets.clear();
        lastPlacementAttemptMs.clear();
        nextBatchPreview.clear();
        activeBatch.clear();
        confirmTicks = -1;

        if (mc.player == null || mc.level == null) {
            toggle();
            return;
        }

        // Count obsidian in entire inventory
        int obsidianCount = countItem(Items.OBSIDIAN);
        if (obsidianCount < 10) {
            info("&cNot enough obsidian to build a portal (need 10, have " + obsidianCount + ").");
            toggle();
            return;
        }

        // Compute portal frame positions in front of the player
        Direction forward = mc.player.getDirection();
        Direction right = forward.getClockWise();
        BlockPos standingPos = mc.player.blockPosition();

        // Adjust if standing on a partial block (slab, path, etc.)
        BlockPos blockBelow = standingPos.below();
        double blockHeight = mc.level.getBlockState(blockBelow)
                .getCollisionShape(mc.level, blockBelow)
                .max(Direction.Axis.Y);
        if (blockHeight < 1.0) {
            standingPos = standingPos.above();
        }

        // Base corner: 2 blocks forward, shifted 1 left so portal is centered
        BlockPos base = standingPos
                .relative(forward, 2)
                .relative(right, -1);

        // 10-block portal frame (4 wide × 5 tall hollow rectangle)
        List<BlockPos> framePositions = List.of(
                base.relative(right, 1),
                base.relative(right, 2),
                base.relative(right, 0).above(1),
                base.relative(right, 0).above(2),
                base.relative(right, 0).above(3),
                base.relative(right, 3).above(1),
                base.relative(right, 3).above(2),
                base.relative(right, 3).above(3),
                base.relative(right, 1).above(4),
                base.relative(right, 2).above(4)
        );

        // Check for obstruction
        boolean obstructed = framePositions.stream()
                .anyMatch(pos -> !mc.level.getBlockState(pos).canBeReplaced()
                        && !mc.level.getBlockState(pos).is(Blocks.OBSIDIAN));
        if (obstructed) {
            info("&cPortal area obstructed. Move and try again.");
            toggle();
            return;
        }

        // Check if portal already exists here
        long existingCount = framePositions.stream()
                .filter(pos -> mc.level.getBlockState(pos).is(Blocks.OBSIDIAN))
                .count();
        if (existingCount >= framePositions.size()) {
            info("&cA portal already exists here.");
            toggle();
            return;
        }

        // Only queue positions that still need obsidian
        for (BlockPos pos : framePositions) {
            if (!mc.level.getBlockState(pos).is(Blocks.OBSIDIAN)) {
                targets.add(pos);
            }
        }

        if (targets.isEmpty()) {
            info("&cA portal already exists here.");
            toggle();
            return;
        }
    }

    @Override
    protected void onDisable() {
        targets.clear();
        lastPlacementAttemptMs.clear();
        nextBatchPreview.clear();
        activeBatch.clear();
        confirmTicks = -1;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Tick handler — Scaffold-style queuing via Placements limiter
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        nextBatchPreview.clear();
        activeBatch.clear();

        // ── Confirming phase: all targets placed, wait 2 ticks then light ──
        if (confirmTicks >= 0) {
            confirmTicks++;
            if (confirmTicks >= 2) {
                lightPortal();
                info("Portal complete.");
                toggle();
            }
            return;
        }

        // ── Check if all targets are filled ──
        boolean allPlaced = true;
        for (BlockPos pos : targets) {
            BlockState state = mc.level.getBlockState(pos);
            if (state.canBeReplaced()) { allPlaced = false; break; }
        }
        if (allPlaced) {
            confirmTicks = 0;
            return;
        }

        // ── Build placement batch (same pattern as Scaffold) ──

        // Clean stale cooldown entries
        if (!lastPlacementAttemptMs.isEmpty()) {
            Set<BlockPos> targetSet = new HashSet<>(targets);
            lastPlacementAttemptMs.keySet().removeIf(pos -> !targetSet.contains(pos));
        }

        PacketManager lim = PacketLimits.get().interactionLimiter;
        int burstSize = lim.getLimit();
        int blockRetryDelay = Math.max(retryDelay.get(), Placements.get().blockPlacePerBlockCooldown.get());
        long nowMs = System.currentTimeMillis();

        boolean canPlace = lim.canConsume();
        int previewBudget = burstSize;
        int placeBudget = canPlace ? lim.getRemaining() : 0;
        int placedThisTick = 0;

        List<BlockPlacementManager.PlacementRequest> placeBatch = new ArrayList<>();
        List<BlockPos> batchPositions = new ArrayList<>();

        for (BlockPos pos : targets) {
            if (previewBudget <= 0) break;

            BlockState current = mc.level.getBlockState(pos);
            if (!current.canBeReplaced()) continue;

            if (!BlockPlacementManager.get().checkPlacement(Items.OBSIDIAN, pos, current)) continue;

            batchPositions.add(pos);
            previewBudget--;

            if (canPlace && placeBudget > 0) {
                if (isOnRetryCooldown(pos, nowMs, blockRetryDelay)) continue;

                placeBatch.add(new BlockPlacementManager.PlacementRequest(pos, null));
                recordPlacementAttempt(pos, nowMs);
                placeBudget--;
            }
        }

        if (!batchPositions.isEmpty()) {
            nextBatchPreview.addAll(batchPositions);

            if (!placeBatch.isEmpty()) {
                List<BlockPos> placed = BlockPlacementManager.get()
                        .placeBlocksBatchWithState(placeBatch, Items.OBSIDIAN);
                activeBatch.addAll(placed);
                placedThisTick += placed.size();
            }
        }

        if (placedThisTick == 0) {
            activeBatch.clear();
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Retry cooldowns (from Scaffold)
    // ═══════════════════════════════════════════════════════════════

    private boolean isOnRetryCooldown(BlockPos pos, long nowMs, int delay) {
        Long last = lastPlacementAttemptMs.get(pos);
        return last != null && nowMs - last < delay;
    }

    private void recordPlacementAttempt(BlockPos pos, long nowMs) {
        lastPlacementAttemptMs.put(pos, nowMs);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Portal lighting
    // ═══════════════════════════════════════════════════════════════

    private void lightPortal() {
        if (mc.level == null || mc.gameMode == null) return;

        FindItemResult flintResult = InventoryUtil.findInHotbar(Items.FLINT_AND_STEEL);
        if (!flintResult.found()) {
            info("&eNo flint and steel in hotbar — portal built but not lit.");
            return;
        }

        // The fire block is the inside of the portal, one above the bottom edge
        BlockPos firePos = targets.isEmpty()
                ? mc.player.blockPosition().relative(mc.player.getDirection(), 2).above()
                : targets.get(0).above();

        // Silent swap to flint & steel, use, then swap back
        SwapManager swap = SwapManager.get();
        if (swap.beginSwap(Items.FLINT_AND_STEEL, true)) {
            try {
                Vec3 hit = Vec3.atCenterOf(firePos);
                BlockHitResult bhr = new BlockHitResult(hit, Direction.UP, firePos, false);
                mc.gameMode.startPrediction(mc.level, id ->
                        new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, bhr, id));
            } finally {
                swap.endSwap(true);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Render (Scaffold-style: pending / batch / active layers)
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get()) return;

        int fillAlpha = fillOpacity.get();
        int outlineAlpha = outlineOpacity.get();

        Set<BlockPos> batchSet = nextBatchPreview.isEmpty()
                ? Collections.emptySet() : new HashSet<>(nextBatchPreview);
        Set<BlockPos> activeSet = activeBatch.isEmpty()
                ? Collections.emptySet() : new HashSet<>(activeBatch);

        // Active — blocks that were actually placed this tick
        int activeRgb = activeColor.get();
        for (BlockPos pos : activeSet) {
            AABB box = new AABB(pos);
            if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(activeRgb, fillAlpha));
            if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(activeRgb, outlineAlpha), 1.5f);
        }

        // Pending — blocks queued in the batch but not yet placed
        int pendingRgb = pendingColor.get();
        for (BlockPos pos : batchSet) {
            if (activeSet.contains(pos)) continue;
            AABB box = new AABB(pos);
            if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(pendingRgb, fillAlpha));
            if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(pendingRgb, outlineAlpha), 1.5f);
        }

        // Placed — blocks already confirmed as non-replaceable
        int placedRgb = placedColor.get();
        for (BlockPos pos : targets) {
            if (batchSet.contains(pos)) continue;
            if (activeSet.contains(pos)) continue;
            AABB box = new AABB(pos);
            if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(placedRgb, fillAlpha));
            if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(placedRgb, outlineAlpha), 1.5f);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Utility
    // ═══════════════════════════════════════════════════════════════

    private int countItem(Item item) {
        if (mc.player == null) return 0;
        int count = 0;
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).is(item)) {
                count += mc.player.getInventory().getItem(i).getCount();
            }
        }
        return count;
    }

    private static int colorWithAlpha(int rgb, int alpha) {
        return RenderUtils.argb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha);
    }
}
