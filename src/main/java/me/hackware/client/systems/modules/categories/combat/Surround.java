package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.RotationUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.categories.render.BreakIndicators;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Surrounds the player in obsidian to prevent crystal damage.
 * Ported from Meteor's Surround, adapted to Hackware APIs and Mojang mappings.
 */
public class Surround extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "surround";
    private static final double PROTECT_CRYSTAL_RANGE = 3.0;
    private static final double PROTECT_ROTATION_PRIORITY = 2.0;

    // ─── Singleton ───────────────────────────────────────────────

    private static Surround INSTANCE;
    public static Surround get() { return INSTANCE; }

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    // ─── General ─────────────────────────────────────────────────

    private final BooleanSetting pauseEat = addSettings(
            new BooleanSetting("Pause Eat", "Pauses while eating.", true));

    private final BooleanSetting disableOnStasis = addSettings(
            new BooleanSetting("Stasis Disable", "Disables on pearl into bubble column.", true));

    private final BooleanSetting avoidHelpingOpponents = addSettings(
            new BooleanSetting("Avoid Helping", "Skip blocks that help opponents surround.", true));

    // ─── Self Trap ───────────────────────────────────────────────

    private final SettingGroup selfTrapGroup = addSettings(
            new SettingGroup("Self Trap", "Places blocks above your surround."));

    private final EnumSetting<SelfTrapMode> autoSelfTrapMode = selfTrapGroup.addSettings(
            new EnumSetting<>("Mode", "When to build double high.", SelfTrapMode.SMART));

    private final BooleanSetting selfTrapHead = selfTrapGroup.addSettings(
            new BooleanSetting("Head", "Block above head to prevent upward velocity.", true));

    // ─── Extend ──────────────────────────────────────────────────

    private final SettingGroup extendGroup = addSettings(
            new SettingGroup("Extend", "Extra blocks toward crystals or mining."));

    private final BooleanSetting crawlExtend = extendGroup.addSettings(
            new BooleanSetting("Crawl", "Extra protection layer when crawling.", true));

    private final BooleanSetting extendDouble = extendGroup.addSettings(
            new BooleanSetting("Double", "Extend^2", false));

    // ─── Render ──────────────────────────────────────────────────

    private final SettingGroup renderGroup = addSettings(new SettingGroup("Render", "Placement visuals").toggleable().defaultValue(true));

    // ═══════════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════════

    private List<BlockPos> placePoses = new ArrayList<>();
    private final Map<BlockPos, Long> renderLastPlacedBlock = new HashMap<>();
    private final Map<BlockPos, Long> renderLastSkippedBlock = new HashMap<>();
    private final Set<BlockPos> opponentPerimeter = new HashSet<>();

    private long lastTimeOfCrystalNearHead = 0L;
    private long lastTimeOfCrystalNearFeet = 0L;
    private long lastTimeOfExtendThreat = 0L;
    private long lastTimeOfCrawlExtendCrystal = 0L;
    private long lastAttackTime = 0L;
    private BlockPos lastExtendThreatOffset = null;
    private BlockPos lastCrawlExtendCrystalOffset = null;
    private boolean lastExtendThreatIsMine = false;
    private boolean lastTeleportInBubbleColumn = false;


    // ═══════════════════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═══════════════════════════════════════════════════════════════

    public Surround() {
        super("Surround", "Surrounds you in blocks to prevent crystal damage.", Category.COMBAT);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        placePoses.clear();
        renderLastPlacedBlock.clear();
        renderLastSkippedBlock.clear();
        opponentPerimeter.clear();
        lastExtendThreatOffset = null;
        lastCrawlExtendCrystalOffset = null;
        lastExtendThreatIsMine = false;
        lastTeleportInBubbleColumn = false;
    }

    /** Returns the current list of surround positions (for NCP sequential handling). */
    public List<BlockPos> getPlacePositions() {
        return placePoses;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Placement helper
    // ═══════════════════════════════════════════════════════════════

    private void placeFilteredBlocks(List<BlockPos> filteredPlacePoses, long currentTime) {
        if (filteredPlacePoses.isEmpty()) return;

        // Cancel any SilentMine rebreak at positions we need to surround
        SilentMine sm = SilentMine.get();
        if (sm != null && sm.isEnabled()) {
            for (BlockPos pos : filteredPlacePoses) {
                if (SilentMine.isRebreakTarget(pos)) {
                    sm.cancelRebreak(pos);
                }
            }
        }

        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (!bpm.beginPlacement(filteredPlacePoses, Items.OBSIDIAN)) return;

        try {
            for (BlockPos blockPos : filteredPlacePoses) {
                if (bpm.placeBlock(Items.OBSIDIAN, blockPos)) {
                    renderLastPlacedBlock.put(blockPos, currentTime);
                }
            }
        } finally {
            bpm.endPlacement();
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Stasis detection
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive()) return;
        if (!disableOnStasis.get()) return;
        if (!(event.getPacket() instanceof ClientboundPlayerPositionPacket packet)) return;
        if (mc.player == null || mc.level == null) return;

        Vec3 change = packet.change().position();
        double x = change.x;
        double y = change.y;
        double z = change.z;

        Set<Relative> flags = packet.relatives();
        if (flags.contains(Relative.X)) x += mc.player.getX();
        if (flags.contains(Relative.Y)) y += mc.player.getY();
        if (flags.contains(Relative.Z)) z += mc.player.getZ();

        BlockPos targetPos = BlockPos.containing(x, y, z);
        lastTeleportInBubbleColumn = isBubbleColumnOrWaterloggedTrapdoor(targetPos);
    }

    private boolean isBubbleColumnOrWaterloggedTrapdoor(BlockPos pos) {
        if (mc.level == null) return false;

        BlockPos below = pos.below();

        if (mc.level.getBlockState(pos).is(Blocks.BUBBLE_COLUMN)) return true;
        if (mc.level.getBlockState(below).is(Blocks.BUBBLE_COLUMN)) return true;

        if (isWaterloggedTrapdoor(mc.level.getBlockState(pos))
                && mc.level.getBlockState(below).is(Blocks.BUBBLE_COLUMN)) return true;
        if (isWaterloggedTrapdoor(mc.level.getBlockState(below))
                && mc.level.getBlockState(below.below()).is(Blocks.BUBBLE_COLUMN)) return true;

        return false;
    }

    private boolean isWaterloggedTrapdoor(BlockState state) {
        return state.getBlock() instanceof TrapDoorBlock && state.getFluidState().is(FluidTags.WATER);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Main tick — compute positions & place
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        placePoses.clear();
        List<BlockPos> feetBlocks = new ArrayList<>();
        List<BlockPos> selfTrapBlocks = new ArrayList<>();
        List<BlockPos> extendBlocks = new ArrayList<>();
        long currentTime = System.currentTimeMillis();

        // Purge expired render entries
        Colors c = Colors.get();
        long fadeMs = c != null ? (long) (c.placementFadeTime.get() * 1000.0) : 300L;
        renderLastPlacedBlock.values().removeIf(t -> currentTime - t > fadeMs);
        renderLastSkippedBlock.values().removeIf(t -> currentTime - t > fadeMs);

        if (mc.player == null || mc.level == null) return;

        // Auto-disable on stasis pearl
        if (disableOnStasis.get() && lastTeleportInBubbleColumn) {
            lastTeleportInBubbleColumn = false;
            if (isEnabled()) toggle();
            return;
        }

        if (mc.player.isVisuallyCrawling() || mc.player.isFallFlying()) {
            tickCrawling(feetBlocks, extendBlocks, currentTime);
        } else {
            tickStanding(feetBlocks, selfTrapBlocks, extendBlocks, currentTime);
        }

        placePoses.addAll(feetBlocks);
        placePoses.addAll(selfTrapBlocks);
        placePoses.addAll(extendBlocks);

        if (!pauseEat.get() || !isCurrentlyEating()) {
            rebuildOpponentPerimeter();

            // Protect: break crystals near surround positions
            protectSurround(currentTime);

            // Filter out positions that would help opponents
            List<BlockPos> filteredPlacePoses = new ArrayList<>();
            Set<BlockPos> skippedThisTick = new HashSet<>();

            if (!avoidHelpingOpponents.get()) {
                filteredPlacePoses.addAll(placePoses);
            } else {
                AABB bb = mc.player.getBoundingBox().deflate(0.01, 0.1, 0.01);
                int playerFeetY = mc.player.blockPosition().getY();
                int minX = (int) Math.floor(bb.minX);
                int maxX = (int) Math.floor(bb.maxX);
                int minZ = (int) Math.floor(bb.minZ);
                int maxZ = (int) Math.floor(bb.maxZ);
                boolean amIn1x1 = (minX == maxX && minZ == maxZ);

                Set<BlockPos> playerFootBlocks = new HashSet<>();
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        playerFootBlocks.add(new BlockPos(x, playerFeetY, z));
                    }
                }

                boolean lowHealth = mc.player.getHealth() < 10.0f;
                boolean phased = isPlayerPhased();

                for (BlockPos pos : placePoses) {
                    if (!wouldHelpOpponent(pos)) {
                        filteredPlacePoses.add(pos);
                        continue;
                    }
                    if (amIn1x1 || lowHealth) {
                        filteredPlacePoses.add(pos);
                        continue;
                    }
                    if (phased) {
                        skippedThisTick.add(pos);
                        continue;
                    }
                    if (isNearMyPerimeter(pos, playerFootBlocks)) {
                        filteredPlacePoses.add(pos);
                        continue;
                    }
                    skippedThisTick.add(pos);
                }
            }

            long now = System.currentTimeMillis();
            for (BlockPos p : skippedThisTick) renderLastSkippedBlock.put(p, now);

            placeFilteredBlocks(filteredPlacePoses, currentTime);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Crawling / flying tick
    // ═══════════════════════════════════════════════════════════════

    private void tickCrawling(List<BlockPos> feetBlocks, List<BlockPos> extendBlocks, long currentTime) {
        AABB boundingBox = mc.player.getBoundingBox().deflate(0.01, 0.0, 0.01);
        int currentY = mc.player.blockPosition().getY();
        int minX = (int) Math.floor(boundingBox.minX);
        int maxX = (int) Math.floor(boundingBox.maxX);
        int minZ = (int) Math.floor(boundingBox.minZ);
        int maxZ = (int) Math.floor(boundingBox.maxZ);

        List<BlockPos> feetPositions = getFeetPositions(boundingBox, currentY);

        boolean extendThreatDetected = false;

        // Extend detection (crystal-based)
        if (extendGroup.get()) {
            AABB detectionBox = mc.player.getBoundingBox().inflate(2, 1, 2);
            EndCrystal closestCrystal = findClosestCrystal(detectionBox);

            if (closestCrystal != null) {
                lastExtendThreatOffset = closestCrystal.blockPosition().subtract(mc.player.blockPosition());
                lastTimeOfExtendThreat = currentTime;
                lastExtendThreatIsMine = false;
                extendThreatDetected = true;
            }

            // Mine-based extend detection
            if (!extendThreatDetected) {
                BlockPos breakingOffset = findBreakingOffset(feetPositions);
                if (breakingOffset != null) {
                    lastExtendThreatOffset = breakingOffset;
                    lastTimeOfExtendThreat = currentTime;
                    lastExtendThreatIsMine = true;
                    extendThreatDetected = true;
                }
            }
        } else if (crawlExtend.get()) {
            AABB detectionBox = mc.player.getBoundingBox().inflate(2, 1, 2);
            EndCrystal closestCrystal = findClosestCrystal(detectionBox);

            if (closestCrystal != null) {
                lastCrawlExtendCrystalOffset = closestCrystal.blockPosition().subtract(mc.player.blockPosition());
                lastTimeOfCrawlExtendCrystal = currentTime;
                extendThreatDetected = true;
            }
        }

        // Surround blocks around crawl hitbox
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                BlockPos playerPos = new BlockPos(x, currentY, z);
                BlockPos[] criticalOffsets = {
                        new BlockPos(0, 1, 0), new BlockPos(0, -1, 0),
                        new BlockPos(1, 0, 0), new BlockPos(-1, 0, 0),
                        new BlockPos(0, 0, 1), new BlockPos(0, 0, -1)
                };
                for (BlockPos offset : criticalOffsets) {
                    BlockPos targetPos = playerPos.offset(offset);
                    if (BlockPlacementManager.canPlaceOver(targetPos)) {
                        feetBlocks.add(targetPos);
                    }
                }
            }
        }

        // Place extend blocks
        boolean shouldExtend = extendGroup.get()
                && extendThreatDetected
                && (currentTime - lastTimeOfExtendThreat) / 1000.0 < 1.0;

        if (shouldExtend && lastExtendThreatOffset != null) {
            for (BlockPos basePos : feetPositions) {
                placeExtendBlocks(extendBlocks, basePos, lastExtendThreatOffset);
                if (lastExtendThreatIsMine && extendDouble.get()) {
                    placeDoubleBlocks(extendBlocks, basePos, lastExtendThreatOffset);
                }
            }
        } else if (crawlExtend.get()
                && extendThreatDetected
                && (currentTime - lastTimeOfCrawlExtendCrystal) / 1000.0 < 1.0) {
            for (BlockPos basePos : feetPositions) {
                placeExtendBlocks(extendBlocks, basePos, lastCrawlExtendCrystalOffset);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Standing tick
    // ═══════════════════════════════════════════════════════════════

    private void tickStanding(List<BlockPos> feetBlocks, List<BlockPos> selfTrapBlocks,
                              List<BlockPos> extendBlocks, long currentTime) {
        AABB boundingBox = mc.player.getBoundingBox().deflate(0.01, 0.1, 0.01);
        int feetY = mc.player.blockPosition().getY();
        int minX = (int) Math.floor(boundingBox.minX);
        int maxX = (int) Math.floor(boundingBox.maxX);
        int minZ = (int) Math.floor(boundingBox.minZ);
        int maxZ = (int) Math.floor(boundingBox.maxZ);

        List<BlockPos> feetPositions = getFeetPositions(boundingBox, feetY);

        boolean extendThreatDetected = false;
        boolean threatFromAbove = false;
        boolean threatFromBelow = false;

        // Detect crystal threats near head/feet
        if (selfTrapGroup.get() || extendGroup.get()) {
            AABB headBox = mc.player.getBoundingBox().inflate(1.5, 0.5, 1.5).move(0, 1, 0);
            if (intersectsWithCrystal(headBox)) {
                threatFromAbove = true;
                lastTimeOfCrystalNearHead = currentTime;
            }

            AABB feetBox = mc.player.getBoundingBox().inflate(1.5, 0, 1.5).move(0, -1, 0);
            if (intersectsWithCrystal(feetBox)) {
                threatFromBelow = true;
                lastTimeOfCrystalNearFeet = currentTime;
            }
        }

        // Extend threat detection (crystal-based)
        if (extendGroup.get()) {
            AABB headCheckBox = mc.player.getBoundingBox().inflate(1.5, 0.5, 1.5).move(0, 1, 0);
            EndCrystal closestCrystal = findClosestCrystalFromEye(headCheckBox);

            if (closestCrystal != null) {
                lastExtendThreatOffset = closestCrystal.blockPosition().subtract(mc.player.blockPosition());
                lastTimeOfExtendThreat = currentTime;
                lastExtendThreatIsMine = false;
                extendThreatDetected = true;
            }

            // Mine-based extend detection
            if (!extendThreatDetected) {
                BlockPos breakingOffset = findBreakingOffset(feetPositions);
                if (breakingOffset != null) {
                    lastExtendThreatOffset = breakingOffset;
                    lastTimeOfExtendThreat = currentTime;
                    lastExtendThreatIsMine = true;
                    extendThreatDetected = true;
                }
            }
        }

        // Surround blocks around feet
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                BlockPos feetPos = new BlockPos(x, feetY, z);

                for (int offsetX = -1; offsetX <= 1; offsetX++) {
                    for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                        if (Math.abs(offsetX) + Math.abs(offsetZ) == 1) {
                            BlockPos adjacentPos = feetPos.offset(offsetX, 0, offsetZ);
                            if (BlockPlacementManager.canPlaceOver(adjacentPos)) {
                                feetBlocks.add(adjacentPos);
                            }

                            if (autoSelfTrapMode.get() != SelfTrapMode.NONE && selfTrapGroup.get()) {
                                checkSmartDefenses(selfTrapBlocks, adjacentPos, threatFromAbove, threatFromBelow, currentTime);
                            }
                        }
                    }
                }

                // Floor below feet
                BlockPos belowFeetPos = new BlockPos(x, feetY - 1, z);
                if (BlockPlacementManager.canPlaceOver(belowFeetPos)) {
                    feetBlocks.add(belowFeetPos);
                }
            }
        }

        // Extend blocks
        if (extendGroup.get()) {
            boolean shouldExtend = extendThreatDetected
                    && (currentTime - lastTimeOfExtendThreat) / 1000.0 < 1.0;

            if (shouldExtend && lastExtendThreatOffset != null) {
                for (BlockPos basePos : feetPositions) {
                    placeExtendBlocks(extendBlocks, basePos, lastExtendThreatOffset);
                    if (lastExtendThreatIsMine && extendDouble.get()) {
                        placeDoubleBlocks(extendBlocks, basePos, lastExtendThreatOffset);
                    }
                }
            }
        }

        // Self trap head block
        if (selfTrapGroup.get() && selfTrapHead.get() && !mc.player.isVisuallyCrawling()) {
            selfTrapBlocks.add(mc.player.blockPosition().relative(Direction.UP, 2));
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Crystal protection
    // ═══════════════════════════════════════════════════════════════

    private void protectSurround(long currentTime) {
        if (mc.level == null || mc.player == null) return;
        if (System.currentTimeMillis() - lastAttackTime < 50L) return;

        // Break ALL crystals in the local surround danger bubble, not only
        // crystals whose hitbox intersects a pending placement. This covers
        // face, perpendicular, corner, and AntiSurround OUTER placements.
        Vec3 eye = mc.player.getEyePosition();
        final double rangeSq = PROTECT_CRYSTAL_RANGE * PROTECT_CRYSTAL_RANGE;
        AABB scanBox = AABB.ofSize(eye, PROTECT_CRYSTAL_RANGE * 2.0 + 1.0,
                PROTECT_CRYSTAL_RANGE * 2.0 + 1.0, PROTECT_CRYSTAL_RANGE * 2.0 + 1.0);

        EndCrystal best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, scanBox)) {
            if (!crystal.isAlive() || crystal.isRemoved()) continue;
            double dSq = eye.distanceToSqr(RotationUtils.getClampClosestPoint(eye, crystal.getBoundingBox()));
            if (dSq > rangeSq) continue;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = crystal;
            }
        }

        if (best == null) return;
        if (!rotateForCrystalBreak(best)) return;

        mc.getConnection().send(
                ServerboundInteractPacket.createAttackPacket(best, mc.player.isShiftKeyDown()));
        mc.getConnection().send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
        best.discard();
        lastAttackTime = System.currentTimeMillis();

        // Reset placement cooldown on any surround slot the crystal was sitting on,
        // so we can replace the block immediately after breaking the crystal.
        BlockPos crystalPos = best.blockPosition();
        for (BlockPos blockPos : placePoses) {
            if (Math.abs(blockPos.getX() - crystalPos.getX()) <= 1
                && Math.abs(blockPos.getZ() - crystalPos.getZ()) <= 1
                && Math.abs(blockPos.getY() - crystalPos.getY()) <= 2) {
                BlockPlacementManager.get().forceResetPlaceCooldown(blockPos);
            }
        }
    }

    private boolean rotateForCrystalBreak(EndCrystal crystal) {
        if (mc.player == null || crystal == null || !crystal.isAlive()) return false;

        Vec3 eye = mc.player.getEyePosition();
        Vec3 hit = PacketLimits.isNcp()
                ? crystal.position()
                : RotationUtils.getClosestPointToEye(eye, crystal.getBoundingBox());

        float yaw = RotationUtils.getYRotToVec(eye, hit);
        float pitch = RotationUtils.getXRotToVec(eye, hit);
        return RotationManager.get().requestRotation(ROTATION_ID, PROTECT_ROTATION_PRIORITY, yaw, pitch);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Self trap defense logic
    // ═══════════════════════════════════════════════════════════════

    private void checkSmartDefenses(List<BlockPos> selfTrapList, BlockPos adjacentPos,
                                    boolean threatFromAbove, boolean threatFromBelow, long currentTime) {
        if (mc.level == null || mc.player == null) return;

        boolean shouldBuildUp = autoSelfTrapMode.get() == SelfTrapMode.ALWAYS
                || (autoSelfTrapMode.get() == SelfTrapMode.SMART
                && threatFromAbove && (currentTime - lastTimeOfCrystalNearHead) / 1000.0 < 1.0);
        if (shouldBuildUp) {
            BlockPos facePlacePos = adjacentPos.above();
            if (BlockPlacementManager.canPlaceOver(facePlacePos)) {
                selfTrapList.add(facePlacePos);
            }
        }

        boolean shouldBuildDown = autoSelfTrapMode.get() == SelfTrapMode.ALWAYS
                || (autoSelfTrapMode.get() == SelfTrapMode.SMART
                && threatFromBelow && (currentTime - lastTimeOfCrystalNearFeet) / 1000.0 < 1.0);
        if (shouldBuildDown) {
            BlockPos belowPos = adjacentPos.below();
            if (BlockPlacementManager.canPlaceOver(belowPos)) {
                selfTrapList.add(belowPos);
            }
            BlockPos feetFloor = mc.player.blockPosition().below(2);
            if (BlockPlacementManager.canPlaceOver(feetFloor)) {
                selfTrapList.add(feetFloor);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Extend blocks
    // ═══════════════════════════════════════════════════════════════

    private void placeExtendBlocks(List<BlockPos> out, BlockPos feetPos, BlockPos crystalOffset) {
        if (crystalOffset == null || mc.level == null) return;

        int normDx = Integer.signum(crystalOffset.getX());
        int normDz = Integer.signum(crystalOffset.getZ());

        boolean isDiagonal = normDx != 0 && normDz != 0;
        boolean isCardinal = normDx != 0 ^ normDz != 0;

        if (isDiagonal) {
            addIfReplaceable(out, feetPos.offset(normDx, 0, normDz));
            addIfReplaceable(out, feetPos.offset(normDx * 2, 0, 0));
            addIfReplaceable(out, feetPos.offset(0, 0, normDz * 2));
        } else if (isCardinal) {
            BlockPos diagonal1, diagonal2, straightBlock;
            if (normDx != 0) {
                diagonal1 = feetPos.offset(normDx, 0, 1);
                diagonal2 = feetPos.offset(normDx, 0, -1);
                straightBlock = feetPos.offset(normDx * 2, 0, 0);
            } else {
                diagonal1 = feetPos.offset(1, 0, normDz);
                diagonal2 = feetPos.offset(-1, 0, normDz);
                straightBlock = feetPos.offset(0, 0, normDz * 2);
            }
            addIfReplaceable(out, diagonal1);
            addIfReplaceable(out, diagonal2);
            addIfReplaceable(out, straightBlock);
        }
    }

    private void addIfReplaceable(List<BlockPos> out, BlockPos pos) {
        if (BlockPlacementManager.canPlaceOver(pos) && isCrystalBlock(pos.below())) {
            out.add(pos);
        }
    }

    /**
     * "Double" placement: wraps the block currently being mined on all six faces
     * (above, below, and four horizontal neighbors). Skips faces that would land on
     * the player or on non-replaceable blocks. Does not itself act as a new extend
     * threat — callers must invoke this only as a one-shot supplement.
     */
    private void placeDoubleBlocks(List<BlockPos> out, BlockPos feetPos, BlockPos mineOffset) {
        if (mineOffset == null || mc.level == null) return;

        BlockPos breakingPos = feetPos.offset(mineOffset);
        addIfReplaceableNoFloor(out, breakingPos.above());
        addIfReplaceable(out, breakingPos.north());
        addIfReplaceable(out, breakingPos.south());
        addIfReplaceable(out, breakingPos.east());
        addIfReplaceable(out, breakingPos.west());
    }

    private void addIfReplaceableNoFloor(List<BlockPos> out, BlockPos pos) {
        if (BlockPlacementManager.canPlaceOver(pos)) {
            out.add(pos);
        }
    }

    private boolean isCrystalBlock(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Opponent avoidance
    // ═══════════════════════════════════════════════════════════════

    private void rebuildOpponentPerimeter() {
        opponentPerimeter.clear();
        if (!avoidHelpingOpponents.get()) return;
        if (mc.level == null || mc.player == null) return;

        BlockPos myFeet = mc.player.blockPosition();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player) continue;
            if (!(e instanceof Player p)) continue;
            if (RelationsConfig.get().isFriend(p)) continue;

            BlockPos oppFeet = p.blockPosition();
            int dx = oppFeet.getX() - myFeet.getX();
            int dz = oppFeet.getZ() - myFeet.getZ();
            if (dx * dx + dz * dz > 25) continue;

            if (isEntityPhased(p)) continue;

            AABB pbb = p.getBoundingBox().deflate(0.01, 0.1, 0.01);
            int pMinX = (int) Math.floor(pbb.minX);
            int pMaxX = (int) Math.floor(pbb.maxX);
            int pMinZ = (int) Math.floor(pbb.minZ);
            int pMaxZ = (int) Math.floor(pbb.maxZ);
            int sizeX = pMaxX - pMinX + 1;
            int sizeZ = pMaxZ - pMinZ + 1;
            int y = oppFeet.getY();

            for (int x = pMinX; x <= pMaxX; x++) {
                opponentPerimeter.add(new BlockPos(x, y, pMinZ - 1));
                opponentPerimeter.add(new BlockPos(x, y, pMaxZ + 1));
            }
            for (int z = pMinZ; z <= pMaxZ; z++) {
                opponentPerimeter.add(new BlockPos(pMinX - 1, y, z));
                opponentPerimeter.add(new BlockPos(pMaxX + 1, y, z));
            }

            if (sizeX == 1 && sizeZ == 1) {
                opponentPerimeter.add(oppFeet.below());
                opponentPerimeter.add(oppFeet);
            }
        }
    }

    private boolean wouldHelpOpponent(BlockPos pos) {
        return avoidHelpingOpponents.get() && opponentPerimeter.contains(pos);
    }

    private boolean isNearMyPerimeter(BlockPos candidatePos, Set<BlockPos> playerBlocks) {
        for (BlockPos pb : playerBlocks) {
            if (candidatePos.equals(pb) || candidatePos.equals(pb.above())
                    || candidatePos.equals(pb.below()) || candidatePos.equals(pb.north())
                    || candidatePos.equals(pb.south()) || candidatePos.equals(pb.east())
                    || candidatePos.equals(pb.west())) {
                return true;
            }
        }
        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Entity helpers
    // ═══════════════════════════════════════════════════════════════

    private EndCrystal findClosestCrystal(AABB box) {
        EndCrystal closest = null;
        double closestDistSq = Double.MAX_VALUE;
        for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, box)) {
            double distSq = crystal.distanceToSqr(mc.player.position());
            if (distSq < closestDistSq) {
                closestDistSq = distSq;
                closest = crystal;
            }
        }
        return closest;
    }

    private EndCrystal findClosestCrystalFromEye(AABB box) {
        EndCrystal closest = null;
        double closestDistSq = Double.MAX_VALUE;
        for (EndCrystal crystal : mc.level.getEntitiesOfClass(EndCrystal.class, box)) {
            double distSq = crystal.distanceToSqr(mc.player.getEyePosition());
            if (distSq < closestDistSq) {
                closestDistSq = distSq;
                closest = crystal;
            }
        }
        return closest;
    }

    private boolean intersectsWithCrystal(AABB box) {
        return !mc.level.getEntitiesOfClass(EndCrystal.class, box).isEmpty();
    }

    private boolean isEntityPhased(Entity e) {
        if (e == null || mc.level == null) return false;
        return !mc.level.getBlockState(e.blockPosition()).canBeReplaced();
    }

    private boolean isPlayerPhased() {
        if (mc.player == null || mc.level == null) return false;

        int playerFeetY = mc.player.blockPosition().getY();
        AABB bb = mc.player.getBoundingBox().deflate(0.01, 0.1, 0.01);
        int minX = (int) Math.floor(bb.minX);
        int maxX = (int) Math.floor(bb.maxX);
        int minZ = (int) Math.floor(bb.minZ);
        int maxZ = (int) Math.floor(bb.maxZ);

        int solidBlocks = 0;
        int totalBlocks = 0;

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                BlockPos footBlock = new BlockPos(x, playerFeetY, z);
                if (!mc.level.getBlockState(footBlock).canBeReplaced()) {
                    solidBlocks++;
                }
                totalBlocks++;
            }
        }

        if (totalBlocks == 1) return solidBlocks == 1;
        if (totalBlocks == 2) return solidBlocks >= 1;
        if (totalBlocks == 4) return solidBlocks >= 2;
        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Break detection (stub for future use)
    // ═══════════════════════════════════════════════════════════════

    private BlockPos getBreakingBlockOffset(BlockPos playerFeetPos) {
        BreakIndicators bi = BreakIndicators.get();
        if (bi == null || !bi.isEnabled()) return null;

        // Scan the 4 cardinal neighbors of the feet (the surround ring) for blocks being broken
        // by an enemy. Friend / self breaks are ignored.
        BlockPos[] cardinals = {
                new BlockPos(1, 0, 0), new BlockPos(-1, 0, 0),
                new BlockPos(0, 0, 1), new BlockPos(0, 0, -1)
        };
        for (BlockPos offset : cardinals) {
            BlockPos worldPos = playerFeetPos.offset(offset);
            if (!bi.isBlockBeingBroken(worldPos)) continue;
            if (bi.isBlockBeingBrokenByFriend(worldPos)) continue;
            if (bi.isBlockBeingBrokenBySelf(worldPos)) continue;
            return offset;
        }
        return null;
    }

    private BlockPos findBreakingOffset(List<BlockPos> feetPositions) {
        if (feetPositions == null || feetPositions.isEmpty()) return null;

        BlockPos bestOffset = null;
        double bestDistSq = Double.MAX_VALUE;
        for (BlockPos feetPos : feetPositions) {
            BlockPos offset = getBreakingBlockOffset(feetPos);
            if (offset == null) continue;
            double distSq = offset.getX() * offset.getX() + offset.getZ() * offset.getZ();
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestOffset = offset;
            }
        }
        return bestOffset;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Utility
    // ═══════════════════════════════════════════════════════════════

    private List<BlockPos> getFeetPositions(AABB boundingBox, int feetY) {
        List<BlockPos> positions = new ArrayList<>();
        int minX = (int) Math.floor(boundingBox.minX);
        int maxX = (int) Math.floor(boundingBox.maxX);
        int minZ = (int) Math.floor(boundingBox.minZ);
        int maxZ = (int) Math.floor(boundingBox.maxZ);

        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                positions.add(new BlockPos(x, feetY, z));
            }
        }
        return positions;
    }

    private boolean isCurrentlyEating() {
        if (mc.player == null) return false;
        if (mc.player.isUsingItem()) {
            return isConsumable(mc.player.getUseItem());
        }
        // Also detect when the use key is held with food in hand — a prior swap
        // may have interrupted eating, but the player still intends to eat.
        if (mc.options.keyUse.isDown()) {
            return isConsumable(mc.player.getMainHandItem()) || isConsumable(mc.player.getOffhandItem());
        }
        return false;
    }

    private boolean isConsumable(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        if (stack.get(DataComponents.FOOD) != null) return true;
        ItemUseAnimation action = stack.getUseAnimation();
        return action == ItemUseAnimation.EAT || action == ItemUseAnimation.DRINK;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Render
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get()) return;

        Colors colors = Colors.get();
        if (colors == null) return;

        long currentTime = System.currentTimeMillis();
        float fadeSec = colors.placementFadeTime.get();
        if (fadeSec <= 0) return;
        float fadeMs = fadeSec * 1000f;

        int fillColor = colors.placementFillColor.toARGB();
        int lineColor = colors.placementLineColor.toARGB();
        int fillAlpha = (fillColor >> 24) & 0xFF;
        int lineAlpha = (lineColor >> 24) & 0xFF;
        float lw = colors.placementLineWidth.get();

        // Placed blocks
        for (Map.Entry<BlockPos, Long> entry : renderLastPlacedBlock.entrySet()) {
            long elapsed = currentTime - entry.getValue();
            if (elapsed > fadeMs) continue;

            float alpha = 1.0f - (elapsed / fadeMs);
            BlockPos pos = entry.getKey();
            AABB box = new AABB(pos);

            int fa = (int) (fillAlpha * alpha);
            if (fa > 0) {
                RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(fillColor, fa));
            }
            int la = (int) (lineAlpha * alpha);
            if (la > 0) {
                RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(lineColor, la), lw);
            }
        }

        // Skipped blocks
        for (Map.Entry<BlockPos, Long> entry : renderLastSkippedBlock.entrySet()) {
            long elapsed = currentTime - entry.getValue();
            if (elapsed > fadeMs) continue;

            float alpha = 1.0f - (elapsed / fadeMs);
            BlockPos pos = entry.getKey();
            AABB box = new AABB(pos);

            int fa = (int) (fillAlpha * alpha);
            if (fa > 0) {
                RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(fillColor, fa));
            }
            int la = (int) (lineAlpha * alpha);
            if (la > 0) {
                RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(lineColor, la), lw);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Enums
    // ═══════════════════════════════════════════════════════════════

    public enum SelfTrapMode {
        NONE,
        SMART,
        ALWAYS
    }
}
