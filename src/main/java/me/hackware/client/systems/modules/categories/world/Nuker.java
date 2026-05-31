package me.hackware.client.systems.modules.categories.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.StartBreakingBlockEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.BlockUtils;
import me.hackware.api.util.LitematicaSchematics;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Automatically breaks blocks around the player within a configurable radius.
 * Delegates mining operations through SilentMine when that module is enabled,
 * otherwise breaks blocks directly using vanilla packet sequences.
 */
public class Nuker extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Enums ───────────────────────────────────────────────────

    enum Shape {
        ALL, FLAT
    }

    enum BlockMode {
        ALL, WHITELIST, BLACKLIST, SELECT, LITEMATICA
    }

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Double> range = addSettings(new NumberSetting<Double>("Range", "The radius around the player to break blocks.", 5.14).min(0.0).max(7.0).step(0.01));
    private final BooleanSetting rotate = addSettings(new BooleanSetting("Rotate", "Whether to rotate toward the block being broken.", false).visible(() -> { SilentMine sm = SilentMine.get(); return sm == null || !sm.isEnabled(); }));

    private final EnumSetting<Shape> shape = addSettings(new EnumSetting<>("Shape", "Which blocks to target around the player.", Shape.ALL));
    private final EnumSetting<BlockMode> blockMode = addSettings(new EnumSetting<>("Blocks", "Filter mode for which blocks to break.", BlockMode.SELECT));
    private final ListSetting<Block> blockList = addSettings(new ListSetting<Block>("BlockList", "Blocks to include or exclude based on mode.")
        .options(new ArrayList<>(BuiltInRegistries.BLOCK.stream().toList()))
        .defaultValue(Set.of())
        .nameMapper(block -> block.getName().getString())
        .idMapper(block -> BuiltInRegistries.BLOCK.getKey(block).toString())
        .visible(() -> blockMode.get() == BlockMode.WHITELIST || blockMode.get() == BlockMode.BLACKLIST));
    private final BooleanSetting litematicaAllLayers = addSettings(new BooleanSetting("All Layers", "Target blocks on all layers, not just layers visible in Litematica.", false).visible(() -> blockMode.get() == BlockMode.LITEMATICA));
    private final BooleanSetting litematicaExtraBlocks = addSettings(new BooleanSetting("Extra Blocks", "Also break blocks that exist in the world where air should be in the schematic.", false).visible(() -> blockMode.get() == BlockMode.LITEMATICA));
    private final BooleanSetting litematicaIncorrectState = addSettings(new BooleanSetting("Incorrect State", "Also break blocks that have the correct type but incorrect block state (e.g. open vs closed trapdoor).", false).visible(() -> blockMode.get() == BlockMode.LITEMATICA));

    private final SettingGroup render = addSettings(new SettingGroup("Render", "Render options for blocks being mined").toggleable().defaultValue(true));
    private final NumberSetting<Integer> renderFillAlpha = render.addSettings(new NumberSetting<Integer>("Fill Opacity", "The transparency of the box fill", 0).min(0).max(255));
    private final NumberSetting<Integer> renderLineAlpha = render.addSettings(new NumberSetting<Integer>("Line Opacity", "The transparency of the box outline", 255).min(0).max(255));
    private final NumberSetting<Float> renderLineWidth = render.addSettings(new NumberSetting<Float>("Line Width", "The width of the box outline", 1.5f).min(0.5f).max(5.0f).step(0.5f));
    private final ColorSetting renderColor = render.addSettings(new ColorSetting("Box Color", "The color of the box outline", 0xFF0000));

    // ─── State ───────────────────────────────────────────────────

    /** Blocks currently being targeted this tick (for rendering). */
    private final List<BlockPos> targetedBlocks = new ArrayList<>();

    /** The block type selected by clicking in SELECT mode (null = none yet). */
    private Block selectedBlock = null;

    // ─── Lifecycle ───────────────────────────────────────────────

    public Nuker() {
        super("Nuker", "Automatically breaks blocks around you.", Category.WORLD);
    }

    @Override
    protected void onDisable() {
        targetedBlocks.clear();
        selectedBlock = null;
    }

    // ─── Events ─────────────────────────────────────────────────

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        if (mc.level == null) return;
        if (blockMode.get() != BlockMode.SELECT) return;

        BlockPos pos = event.getBlockPos();
        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir()) return;

        selectedBlock = state.getBlock();
        info("Selected: " + selectedBlock.getName().getString());
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        targetedBlocks.clear();

        SilentMine silentMine = SilentMine.get();
        boolean useSilentMine = silentMine != null && silentMine.isEnabled();

        Vec3 eyePos = mc.player.getEyePosition();
        double r = range.get();
        BlockPos playerPos = mc.player.blockPosition();

        int rangeInt = (int) Math.ceil(r);
        List<BlockPos> candidates = new ArrayList<>();

        for (int x = -rangeInt; x <= rangeInt; x++) {
            for (int y = -rangeInt; y <= rangeInt; y++) {
                for (int z = -rangeInt; z <= rangeInt; z++) {
                    // Flat mode: only break blocks at or above the player's foot Y level
                    if (shape.get() == Shape.FLAT && y < 0) continue;

                    BlockPos pos = playerPos.offset(x, y, z);

                    // Range check (distance from eye to nearest point of block AABB)
                    double distSq = new AABB(pos).distanceToSqr(eyePos);
                    if (distSq > r * r) continue;

                    BlockState state = mc.level.getBlockState(pos);
                    if (state.isAir()) continue;
                    if (!BlockUtils.canBreak(pos, state)) continue;
                    if (!passesFilter(state)) continue;
                    if (blockMode.get() == BlockMode.LITEMATICA && !passesLitematicaFilter(pos, state)) continue;

                    candidates.add(pos.immutable());
                }
            }
        }

        // Sort by distance (closest first)
        candidates.sort(Comparator.comparingDouble(pos -> new AABB(pos).distanceToSqr(eyePos)));

        if (useSilentMine) {
            // Only feed blocks when SilentMine has free slots (max 2 with double-mine)
            int maxSlots = silentMine.getDoubleMineThreshold() > 0 ? 2 : 1;
            int activeSlots = (silentMine.getDelayedDestroyPos() != null ? 1 : 0)
                            + (silentMine.getDoubleMinePos() != null || silentMine.getRebreakPos() != null ? 1 : 0);

            // Track blocks already being mined for rendering
            for (BlockPos pos : candidates) {
                if (silentMine.isMining(pos) || silentMine.isQueued(pos)) {
                    targetedBlocks.add(pos);
                }
            }

            // Feed new blocks only into free slots
            for (BlockPos pos : candidates) {
                if (activeSlots >= maxSlots) break;
                if (silentMine.isMining(pos) || silentMine.isQueued(pos)) continue;

                silentMine.silentBreakBlock(pos, Direction.UP, 50);

                // Check if SilentMine actually accepted it
                if (silentMine.isMining(pos)) {
                    targetedBlocks.add(pos);
                    activeSlots++;
                }
            }
        } else {
            // Direct breaking — break one block per tick using vanilla actions
            if (!candidates.isEmpty()) {
                BlockPos target = candidates.get(0);
                mc.gameMode.startDestroyBlock(target, Direction.UP);
                mc.gameMode.stopDestroyBlock();
                targetedBlocks.add(target);
            }
        }
    }

    // ─── Render ──────────────────────────────────────────────────

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (mc.level == null || !render.get()) return;

        int color = renderColor.get();
        int fillAlpha = renderFillAlpha.get();
        int lineAlpha = renderLineAlpha.get();
        float lineWidth = renderLineWidth.get();

        for (BlockPos pos : targetedBlocks) {
            BlockState state = mc.level.getBlockState(pos);
            if (state.isAir()) continue;

            VoxelShape voxelShape = state.getShape(mc.level, pos);
            AABB box = (voxelShape == null || voxelShape.isEmpty())
                    ? new AABB(pos)
                    : voxelShape.bounds().move(pos);

            if (fillAlpha > 0) {
                RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(color, fillAlpha));
            }
            if (lineAlpha > 0) {
                RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(color, lineAlpha), lineWidth);
            }
        }
    }

    // ─── Filtering ───────────────────────────────────────────────

    /**
     * Checks whether a block state passes the current block-mode filter.
     * <ul>
     *   <li><b>SELECT</b> — all breakable blocks pass.</li>
     *   <li><b>WHITELIST</b> — only blocks in the list pass.</li>
     *   <li><b>BLACKLIST</b> — all blocks except those in the list pass.</li>
     * </ul>
     */
    private boolean passesFilter(BlockState state) {
        if (state == null || state.isAir()) return false;
        BlockMode mode = blockMode.get();
        if (mode == BlockMode.ALL) {
            return true;
        }
        if (mode == BlockMode.SELECT) {
            return selectedBlock != null && state.getBlock() == selectedBlock;
        }
        if (mode == BlockMode.LITEMATICA) {
            return true; // Litematica filtering is done per-position in passesLitematicaFilter
        }

        Set<Block> blocks = blockList.get();
        if (blocks == null || blocks.isEmpty()) {
            return mode != BlockMode.WHITELIST;
        }

        boolean contains = blocks.contains(state.getBlock());
        return mode == BlockMode.WHITELIST ? contains : !contains;
    }

    /**
     * Litematica-specific filter that checks the schematic state at the given position.
     * Returns true if the world block at this position should be broken.
     * <ul>
     *   <li><b>Incorrect Block:</b> schematic has a different non-air block — always targeted.</li>
     *   <li><b>Incorrect State:</b> same block type but different state — only if setting enabled.</li>
     *   <li><b>Extra Block:</b> schematic is air but world has a block — only if setting enabled.</li>
     * </ul>
     */
    private boolean passesLitematicaFilter(BlockPos pos, BlockState worldState) {
        if (!LitematicaSchematics.isAvailable()) return false;

        BlockState schematicState = LitematicaSchematics.getSchematicBlockState(pos, !litematicaAllLayers.get());
        if (schematicState == null) return false; // Position not covered by any schematic

        if (schematicState.isAir()) {
            // Schematic expects air here but world has a block — this is an \"extra block\".
            // Two independent checks:
            // 1. Is the extra blocks setting enabled?
            if (!litematicaExtraBlocks.get()) return false;
            // 2. Is this position actually inside a schematic placement's sub-region box?
            //    (The schematic world loads whole chunks, so positions outside the actual
            //     sub-region boxes will also return air — we must not nuke those.)
            if (!LitematicaSchematics.isInsideLoadedSchematicBox(pos)) return false;
            return true;
        }

        // Schematic wants a non-air block here
        if (worldState.getBlock() != schematicState.getBlock()) {
            // Incorrect block: completely wrong block type — always target
            return true;
        }

        // Same block type — check if state differs
        if (!worldState.equals(schematicState)) {
            // Incorrect state: right block, wrong properties
            return litematicaIncorrectState.get();
        }

        // Block matches schematic perfectly — don't break
        return false;
    }
}
