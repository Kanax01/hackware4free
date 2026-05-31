package me.hackware.client.systems.modules.categories.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.PacketManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Placements;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Automatically places blocks beneath you as you walk off edges.
 * Places in batches using the BlockPlacementManager, matching the Printer
 * placement and rendering pattern.
 */
public class Scaffold extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    enum BlockMode {
        WHITELIST, BLACKLIST, HAND
    }

    // ═══════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════

    private final NumberSetting<Double> radius = addSettings(new NumberSetting<>("Radius", "Radius around the player to place blocks.", 1.0).min(1.0).max(5.0).step(0.5));
    private final NumberSetting<Integer> depth = addSettings(new NumberSetting<>("Depth", "How many layers deep to scaffold below your feet.", 1).min(1).max(5));
    private final EnumSetting<BlockMode> blockMode = addSettings(new EnumSetting<>("Blocks", "Filter mode for which blocks to place.", BlockMode.HAND));
    private final ListSetting<Block> blockList = addSettings(new ListSetting<Block>("BlockList", "Blocks to include or exclude based on mode.")
        .options(new ArrayList<>(BuiltInRegistries.BLOCK.stream().toList()))
        .defaultValue(Set.of(Blocks.OBSIDIAN))
        .nameMapper(block -> block.getName().getString())
        .idMapper(block -> BuiltInRegistries.BLOCK.getKey(block).toString())
        .visible(() -> blockMode.get() == BlockMode.WHITELIST || blockMode.get() == BlockMode.BLACKLIST));

    private final SettingGroup sgRender = addSettings(new SettingGroup("Render", "Render boxes for pending placements").toggleable().defaultValue(true));
    public final NumberSetting<Integer> fillOpacity = sgRender.addSettings(new NumberSetting<>("FillOpacity", "Alpha for filled box render", 25).min(0).max(255));
    public final NumberSetting<Integer> outlineOpacity = sgRender.addSettings(new NumberSetting<>("OutlineOpacity", "Alpha for outline render", 180).min(0).max(255));
    public final ColorSetting colorRange = sgRender.addSettings(new ColorSetting("Range Color", "Color for blocks in scan range", 0x00AAFF).toggleable().defaultEnabled(true));
    public final ColorSetting colorBatch = sgRender.addSettings(new ColorSetting("Batch Color", "Color for blocks queued in the next batch", 0x55FF55).toggleable().defaultEnabled(true));
    public final ColorSetting colorActive = sgRender.addSettings(new ColorSetting("Active Color", "Color for blocks being actively placed", 0xFFAA00).toggleable().defaultEnabled(true));

    // ═══════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════

    private final List<BlockPos> targets = new ArrayList<>();
    private final Map<BlockPos, Long> lastPlacementAttemptMs = new HashMap<>();
    private final List<BlockPos> nextBatchPreview = new ArrayList<>();
    private final List<BlockPos> activeBatch = new ArrayList<>();

    // ═══════════════════════════════════════════════════════════
    //  Constructor / Lifecycle
    // ═══════════════════════════════════════════════════════════

    public Scaffold() {
        super("Scaffold", "Automatically places blocks beneath you as you walk off edges.", Category.WORLD);
    }

    @Override
    protected void onDisable() {
        targets.clear();
        nextBatchPreview.clear();
        activeBatch.clear();
        lastPlacementAttemptMs.clear();
    }

    // ═══════════════════════════════════════════════════════════
    //  Tick handler
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        nextBatchPreview.clear();
        activeBatch.clear();

        collectTargets();
        if (targets.isEmpty()) return;

        // Resolve the item to place
        Item placeItem = resolvePlaceItem();
        if (placeItem == null || !(placeItem instanceof BlockItem)) return;

        // Clean stale cooldown entries
        if (!lastPlacementAttemptMs.isEmpty()) {
            Set<BlockPos> targetSet = new HashSet<>(targets);
            lastPlacementAttemptMs.keySet().removeIf(pos -> !targetSet.contains(pos));
        }

        // Read placement limits from the Limiter API
        PacketManager lim = PacketLimits.get().interactionLimiter;
        int burstSize = lim.getLimit();
        int blockRetryDelay = Placements.get().blockPlacePerBlockCooldown.get();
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

            if (!BlockPlacementManager.get().checkPlacement(placeItem, pos, current)) continue;

            batchPositions.add(pos);
            previewBudget--;

            if (canPlace && placeBudget > 0) {
                if (isOnRetryCooldown(pos, nowMs, blockRetryDelay)) continue;

                placeBatch.add(new BlockPlacementManager.PlacementRequest(pos, null));
                recordPlacementAttempt(pos, nowMs, blockRetryDelay);
                placeBudget--;
            }
        }

        if (!batchPositions.isEmpty()) {
            nextBatchPreview.addAll(batchPositions);

            if (!placeBatch.isEmpty()) {
                List<BlockPos> placed = BlockPlacementManager.get().placeBlocksBatchWithState(placeBatch, placeItem);
                activeBatch.addAll(placed);
                placedThisTick += placed.size();
            }
        }

        if (placedThisTick == 0) {
            activeBatch.clear();
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Target collection
    // ═══════════════════════════════════════════════════════════

    private void collectTargets() {
        targets.clear();
        BlockPos playerPos = mc.player.blockPosition();
        Vec3 eyePos = mc.player.getEyePosition();
        double r = radius.get() - 1;
        int scanR = (int) Math.ceil(r);

        // Scan layers below the player's feet
        int d = depth.get();
        double rSq = r * r;

        for (int x = -scanR; x <= scanR; x++) {
            for (int z = -scanR; z <= scanR; z++) {
                if (x * x + z * z > rSq) continue;
                for (int dy = 1; dy <= d; dy++) {
                    int floorY = playerPos.getY() - dy;
                    BlockPos pos = new BlockPos(playerPos.getX() + x, floorY, playerPos.getZ() + z);
                    BlockState state = mc.level.getBlockState(pos);
                    if (!state.canBeReplaced()) continue;

                    targets.add(pos);
                }
            }
        }

        // Sort by distance (closest first)
        targets.sort(Comparator.comparingDouble(pos -> eyePos.distanceToSqr(Vec3.atCenterOf(pos))));
    }

    // ═══════════════════════════════════════════════════════════
    //  Item resolution
    // ═══════════════════════════════════════════════════════════

    private Item resolvePlaceItem() {
        BlockMode mode = blockMode.get();

        if (mode == BlockMode.HAND) {
            Item mainHand = mc.player.getMainHandItem().getItem();
            if (mainHand instanceof BlockItem) return mainHand;
            Item offHand = mc.player.getOffhandItem().getItem();
            if (offHand instanceof BlockItem) return offHand;
            return null;
        }

        // WHITELIST / BLACKLIST — find the first matching block item in hotbar, then inventory
        Set<Block> blocks = blockList.get();
        if (blocks == null) blocks = Set.of();
        boolean whitelist = mode == BlockMode.WHITELIST;
        Set<Block> finalBlocks = blocks;

        FindItemResult result = InventoryUtil.findInHotbar(stack -> {
            if (!(stack.getItem() instanceof BlockItem bi)) return false;
            boolean contains = finalBlocks.contains(bi.getBlock());
            return whitelist ? contains : !contains;
        });

        if (!result.found()) {
            result = InventoryUtil.find(stack -> {
                if (!(stack.getItem() instanceof BlockItem bi)) return false;
                boolean contains = finalBlocks.contains(bi.getBlock());
                return whitelist ? contains : !contains;
            });
        }

        if (result.found()) {
            return mc.player.getInventory().getItem(result.slot()).getItem();
        }

        return null;
    }

    // ═══════════════════════════════════════════════════════════
    //  Rendering
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender(Render3DEvent event) {
        if (!sgRender.get()) return;

        int fillAlpha = fillOpacity.get();
        int outlineAlpha = outlineOpacity.get();

        Set<BlockPos> batchSet = nextBatchPreview.isEmpty() ? Collections.emptySet() : new HashSet<>(nextBatchPreview);
        Set<BlockPos> activeSet = activeBatch.isEmpty() ? Collections.emptySet() : new HashSet<>(activeBatch);

        if (colorActive.isEnabled()) {
            int activeRgb = colorActive.get();
            for (BlockPos pos : activeSet) {
                AABB box = new AABB(pos);
                if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(activeRgb, fillAlpha));
                if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(activeRgb, outlineAlpha), 1.5f);
            }
        }

        if (colorBatch.isEnabled()) {
            int batchRgb = colorBatch.get();
            for (BlockPos pos : batchSet) {
                if (activeSet.contains(pos)) continue;
                AABB box = new AABB(pos);
                if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(batchRgb, fillAlpha));
                if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(batchRgb, outlineAlpha), 1.5f);
            }
        }

        if (colorRange.isEnabled()) {
            int rangeRgb = colorRange.get();
            for (BlockPos pos : targets) {
                if (batchSet.contains(pos)) continue;
                if (activeSet.contains(pos)) continue;
                AABB box = new AABB(pos);
                if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(rangeRgb, fillAlpha));
                if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(rangeRgb, outlineAlpha), 1.5f);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Retry cooldowns
    // ═══════════════════════════════════════════════════════════

    private boolean isOnRetryCooldown(BlockPos pos, long nowMs, int delay) {
        if (delay <= 0) return false;
        Long last = lastPlacementAttemptMs.get(pos);
        return last != null && nowMs - last < delay;
    }

    private void recordPlacementAttempt(BlockPos pos, long nowMs, int delay) {
        if (delay <= 0) return;
        lastPlacementAttemptMs.put(pos, nowMs);
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers
    // ═══════════════════════════════════════════════════════════

    private static int colorWithAlpha(int rgb, int alpha) {
        return RenderUtils.argb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha);
    }
}
