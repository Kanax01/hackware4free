package me.hackware.client.systems.modules.categories.combat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.local.PlaySoundEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.dev.Debuggable.DebugEntry;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.categories.render.LogoutSpots;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.MultiSelectSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Traps people in a box to prevent them from moving.
 * Ported from Meteor's AutoTrap, adapted to Hackware APIs and Mojang mappings.
 */
public class AutoTrap extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ── Constants ────────────────────────────────────────────────

    private static final double TERMINAL_VELOCITY = -3.92;
    private static final double DRAG_XZ_FLY = 0.99;
    private static final double DRAG_Y_FLY = 0.98;
    private static final double ALIGN_D = 1.5;
    private static final double ALIGN_E = 0.01;
    private static final double LOOK_PUSH = 0.1;
    private static final int BOOST_DURATION_TICKS = 40;
    private static final double ELYTRA_GRAVITY = -0.04;
    private static final int ELYTRA_MIN_LEAD_TICKS = 1;
    private static final int ELYTRA_MAX_LEAD_TICKS = 9;
    private static final int ELYTRA_MIN_BLOCK_BUDGET = 3;
    private static final int ELYTRA_MAX_BLOCK_BUDGET = 10;
    private static final double PLACE_RANGE = 5.5;
    private static final Direction[] HORIZONTAL_DIRS = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static final double HITBOX_EPSILON = 1.0E-4;
    private static final double MOVE_EPSILON = 1.0E-5;
    private static final double PLAYER_WIDTH = 0.6;
    private static final double STANDING_HEIGHT = 1.8;
    private static final double CROUCHING_HEIGHT = 1.5;
    private static final double LOW_PROFILE_HEIGHT = 0.6;

    // ── State ────────────────────────────────────────────────────

    private boolean buildInterceptNext = true;
    private Set<BlockPos> placePoses;
    private final Map<UUID, Integer> boostingTicks = new HashMap<>();

    private BlockPos lockedCenter = null;
    private Direction.Axis lockedPrimary = null;
    private Direction.Axis lockedSecondary = null;
    private Direction.Axis lockedTertiary = null;
    private int lockedPrimaryDir = 0;
    private int lockedSecondaryDir = 0;
    private int lockedTertiaryDir = 0;
    private int trapClosingTicks = -1;
    private UUID lockedTargetUUID = null;
    private int lastElytraLeadTicks = ELYTRA_MIN_LEAD_TICKS;
    private int lastElytraBlockBudget = ELYTRA_MIN_BLOCK_BUDGET;

    private Player target;

    private final List<BlockPos> posesToRender = new ArrayList<>();
    private final Map<BlockPos, Long> renderLastPlacedBlock = new HashMap<>();
    private final Map<BlockPos, Long> renderLastRemovedBlock = new HashMap<>();
    private final Set<BlockPos> lastRenderPoses = new HashSet<>();
    private final List<Vec3> debugElytraPath = new ArrayList<>();
    private AABB debugElytraBox = null;

    private enum TrapPose {
        STANDING,
        CROUCHING,
        CRAWLING,
        SWIMMING,
        FALL_FLYING
    }

    private record PredictedTargetState(TrapPose pose, Vec3 startPos, Vec3 pos, Vec3 velocity,
                                        AABB box, Vec3 predictedTravel, int leadTicks,
                                        double uncertainty, List<Vec3> path) {}

    private record CollisionMove(Vec3 movement, AABB box, boolean collidedX,
                                 boolean collidedY, boolean collidedZ) {}

    private record ElytraSampleScore(double score, int placeableCount, int frontCount, double bestReachSq) {}

    // ═══════════════════════════════════════════════════════════════
    //  Settings — General
    // ═══════════════════════════════════════════════════════════════

    private final MultiSelectSetting blocks = addSettings(initBlocks());

    private static MultiSelectSetting initBlocks() {
        MultiSelectSetting s = new MultiSelectSetting("Whitelist", MultiSelectSetting.Mode.BLOCKS);
        s.toggle("minecraft:obsidian");
        return s;
    }

    private final BooleanSetting pauseEat = addSettings(
        new BooleanSetting("Pause Eat", "Pauses while eating.", true));

    private final BooleanSetting trapLogs = addSettings(
        new BooleanSetting("Trap Logs", "Traps logout spots. (Requires LogoutSpots module)", false));

    private final BooleanSetting ignoreCrawled = addSettings(
        new BooleanSetting("Ignore Crawled", "Ignore crawling player.", false));

    private final BooleanSetting predictMovement = addSettings(
        new BooleanSetting("Predict Movement", "Use target velocity to predict position and place blocks ahead.", true));

    private final NumberSetting<Integer> predictionTicks = addSettings(
        new NumberSetting<>("Prediction Ticks", "How many ticks ahead to predict for ground targets.", 2)
            .min(0).max(5).step(1)
            .visible(predictMovement::get));

    // ═══════════════════════════════════════════════════════════════
    //  Settings — Render
    // ═══════════════════════════════════════════════════════════════

    private final SettingGroup renderGroup = addSettings(
        new SettingGroup("Render").toggleable().defaultValue(true));

    private final EnumSetting<RenderShape> shapeMode = renderGroup.addSettings(
        new EnumSetting<>("Shape Mode", "How the shapes are rendered.", RenderShape.BOTH));

    private final BooleanSetting debugPrediction = renderGroup.addSettings(
        new BooleanSetting("Debug Prediction", "Render the sampled elytra prediction path and selected intercept box.", false));

    // ═══════════════════════════════════════════════════════════════
    //  Constructor / Lifecycle
    // ═══════════════════════════════════════════════════════════════

    public AutoTrap() {
        super("AutoTrap", "Traps people in a box to prevent them from moving.", Category.COMBAT);
    }

    private void resetElytraTrap() {
        buildInterceptNext = true;
        lockedCenter = null;
        lockedPrimary = null;
        lockedSecondary = null;
        lockedTertiary = null;
        lockedPrimaryDir = 0;
        lockedSecondaryDir = 0;
        lockedTertiaryDir = 0;
        trapClosingTicks = -1;
        lockedTargetUUID = null;
        lastElytraLeadTicks = ELYTRA_MIN_LEAD_TICKS;
        lastElytraBlockBudget = ELYTRA_MIN_BLOCK_BUDGET;
        clearDebugPrediction();
    }

    @Override
    protected void onEnable() {
        target = null;
        posesToRender.clear();
        renderLastPlacedBlock.clear();
        renderLastRemovedBlock.clear();
        lastRenderPoses.clear();
        clearDebugPrediction();
        resetElytraTrap();
    }

    public java.util.List<DebugEntry> getDebugEntries() {
        var entries = new java.util.ArrayList<DebugEntry>();
        entries.add(new DebugEntry("Target", target != null ? target.getName().getString() : "none",
                target != null ? 0xFFFF4444 : 0xFF888888));
        if (target != null) {
            TrapPose pose = detectTrapPose(target);
            entries.add(new DebugEntry("Pose", pose.name(), 0xFF4FC3F7));
            Vec3 vel = target.getDeltaMovement();
            entries.add(new DebugEntry("Velocity", String.format(java.util.Locale.US, "%.2f, %.2f, %.2f", vel.x, vel.y, vel.z)));
            if (pose == TrapPose.FALL_FLYING) {
                entries.add(new DebugEntry("Elytra Lead", lastElytraLeadTicks + "t", 0xFFFFA726));
                entries.add(new DebugEntry("Block Budget", String.valueOf(lastElytraBlockBudget), 0xFFFFA726));
                boolean boosting = boostingTicks.getOrDefault(target.getUUID(), 0) > 0;
                entries.add(new DebugEntry("Boosting", boosting ? "yes" : "no",
                        boosting ? 0xFFFF8800 : 0xFF888888));
            } else if (predictMovement.get()) {
                entries.add(new DebugEntry("Predict Ticks", String.valueOf(predictionTicks.get())));
            }
        }
        entries.add(new DebugEntry("Place Poses", String.valueOf(placePoses != null ? placePoses.size() : 0), 0xFF00FF80));
        if (lockedCenter != null) {
            entries.add(new DebugEntry("Locked Center", lockedCenter.toShortString(), 0xFFFF80FF));
            entries.add(new DebugEntry("Closing Ticks", trapClosingTicks >= 0 ? String.valueOf(trapClosingTicks) : "n/a"));
        }
        return entries;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Event: Sound detection (firework boost tracking)
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onPlaySound(PlaySoundEvent event) {
        if (mc.level == null || mc.level.players().isEmpty()) return;

        if (event.getSound() == SoundEvents.FIREWORK_ROCKET_LAUNCH) {
            Vec3 soundPos = new Vec3(event.getX(), event.getY(), event.getZ());

            for (Player player : mc.level.players()) {
                if (player.position().distanceToSqr(soundPos) < 9.0) {
                    boostingTicks.put(player.getUUID(), BOOST_DURATION_TICKS);
                    break;
                }
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Event: Main tick
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        runAutoTrapTick();
    }

    private void runAutoTrapTick() {
        posesToRender.clear();

        if (trapClosingTicks > 0) {
            trapClosingTicks--;
        }

        if (target == null || isBadTarget(target, 14) || isIgnoredCrawlingTarget(target)) {
            target = findTrapTarget();
            resetElytraTrap();
            if (target == null) {
                if (trapLogs.get()) {
                    target = findLogoutTarget();
                }
                if (target == null) {
                    updateFading(Collections.emptyList());
                    return;
                }
            }
        }


        if (pauseEat.get() && mc.player.isUsingItem()) {
            updateFading(Collections.emptyList());
            return;
        }

        if (lockedTargetUUID != null && !lockedTargetUUID.equals(target.getUUID())) {
            resetElytraTrap();
        }

        if (!target.isFallFlying() && lockedTargetUUID != null) {
            resetElytraTrap();
        }

        PredictedTargetState predictedState = predictTargetState(target);
        placePoses = getPoseTrapPoses(predictedState);

        List<BlockPos> reachablePoses = new ArrayList<>();
        Vec3 eyePos = mc.player.getEyePosition();
        for (BlockPos pos : placePoses) {
            Vec3 closest = clampClosestPoint(eyePos, new AABB(pos));
            if (eyePos.distanceTo(closest) <= PLACE_RANGE) {
                reachablePoses.add(pos);
            }
        }

        if (reachablePoses.isEmpty()) {
            updateFading(Collections.emptyList());
            return;
        }

        List<BlockPos> renderablePoses = reachablePoses.stream()
            .filter(BlockPlacementManager::canPlaceOver)
            .collect(Collectors.toList());

        sortTrapCandidates(renderablePoses, predictedState, eyePos);

        if (predictedState.pose == TrapPose.FALL_FLYING) {
            int maxStopBlocks = Math.min(lastElytraBlockBudget, renderablePoses.size());
            if (maxStopBlocks > 0 && renderablePoses.size() > maxStopBlocks) {
                renderablePoses = new ArrayList<>(renderablePoses.subList(0, maxStopBlocks));
            }
        }

        posesToRender.addAll(renderablePoses);

        List<BlockPos> placedBlocks = placeBlockBatch(renderablePoses);
        if (!placedBlocks.isEmpty()) posesToRender.removeAll(placedBlocks);

        updateFading(posesToRender);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Fading/render tracking
    // ═══════════════════════════════════════════════════════════════

    private void updateFading(List<BlockPos> currentPoses) {
        long now = System.currentTimeMillis();
        double fadeMs = fadeTimeMs();

        Set<BlockPos> currentSet = new HashSet<>(currentPoses);

        for (BlockPos pos : currentSet) {
            renderLastPlacedBlock.put(pos, now);
        }

        for (BlockPos pos : lastRenderPoses) {
            if (!currentSet.contains(pos)) {
                renderLastRemovedBlock.put(pos, now);
            }
        }

        lastRenderPoses.clear();
        lastRenderPoses.addAll(currentSet);

        if (fadeMs > 0) {
            renderLastPlacedBlock.entrySet().removeIf(e -> now - e.getValue() > fadeMs);
            renderLastRemovedBlock.entrySet().removeIf(e -> now - e.getValue() > fadeMs);
        } else {
            renderLastPlacedBlock.entrySet().removeIf(e -> !currentSet.contains(e.getKey()));
            renderLastRemovedBlock.clear();
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Block placement
    // ═══════════════════════════════════════════════════════════════

    private List<BlockPos> placeBlockBatch(List<BlockPos> placeablePoses) {
        placeablePoses.removeIf(SilentMine::isRebreakTarget);
        List<BlockPos> placedBlocks = new ArrayList<>();
        if (placeablePoses.isEmpty()) return placedBlocks;

        Item blockItem = findAvailableBlockItem();
        if (blockItem == null) return placedBlocks;

        BlockPlacementManager bpm = BlockPlacementManager.get();

        // Pre-filter positions on per-block retry cooldown
        placeablePoses.removeIf(bpm::isOnPlaceCooldown);
        if (placeablePoses.isEmpty()) return placedBlocks;

        // Respect the interaction limit — only attempt as many as the remaining budget
        int budget = bpm.getRemainingBudget();
        if (budget <= 0) return placedBlocks;
        if (placeablePoses.size() > budget) {
            placeablePoses = new ArrayList<>(placeablePoses.subList(0, budget));
        }

        if (bpm.beginPlacement(placeablePoses, blockItem)) {
            try {
                for (BlockPos pos : placeablePoses) {
                    if (bpm.placeBlock(blockItem, pos)) {
                        placedBlocks.add(pos);
                    }
                }
            } finally {
                bpm.endPlacement();
            }
        }

        if (!placedBlocks.isEmpty() && target != null && target.isFallFlying()) {
            if (buildInterceptNext) {
                buildInterceptNext = false;
                trapClosingTicks = Math.max(lastElytraLeadTicks - 1, 0);
            }
        }

        return placedBlocks;
    }

    private Item findAvailableBlockItem() {
        // Prefer hotbar
        for (String blockId : blocks.getSelected()) {
            Block block = getBlockFromId(blockId);
            if (block == Blocks.AIR) continue;
            Item item = block.asItem();
            if (item == Items.AIR) continue;
            if (InventoryUtil.findInHotbar(item).found()) return item;
        }
        // Fall back to full inventory
        for (String blockId : blocks.getSelected()) {
            Block block = getBlockFromId(blockId);
            if (block == Blocks.AIR) continue;
            Item item = block.asItem();
            if (item == Items.AIR) continue;
            if (InventoryUtil.find(item).found()) return item;
        }
        return null;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Collision-aware prediction + pose hitbox trapping
    // ═══════════════════════════════════════════════════════════════

    private PredictedTargetState predictTargetState(Player player) {
        TrapPose pose = detectTrapPose(player);
        Vec3 startPos = player.position();
        Vec3 pos = startPos;
        Vec3 velocity = player.getDeltaMovement();
        AABB box = getPoseBoxAt(player, pose, pos);

        if (pose == TrapPose.FALL_FLYING && predictMovement.get()) {
            return predictElytraTargetState(player, pose, startPos, box, velocity);
        }

        clearDebugPrediction();
        boolean onGround = player.onGround();

        int ticks = getPredictionTicksFor(pose);
        for (int i = 0; i < ticks; i++) {
            Vec3 desiredMove = velocity;
            if (desiredMove.lengthSqr() <= MOVE_EPSILON * MOVE_EPSILON) break;

            CollisionMove collisionMove = moveWithCollision(player, box, desiredMove);
            box = collisionMove.box;
            pos = pos.add(collisionMove.movement);

            boolean grounded = (collisionMove.collidedY && desiredMove.y < 0.0) || isBoxOnGround(player, box);
            velocity = nextVelocity(player, pose, desiredMove, collisionMove.movement, grounded);
            onGround = grounded;
        }

        Vec3 predictedTravel = pos.subtract(startPos);
        if (horizontalLengthSqr(predictedTravel) <= MOVE_EPSILON * MOVE_EPSILON) {
            predictedTravel = player.getDeltaMovement();
        }

        return new PredictedTargetState(pose, startPos, pos, velocity, box, predictedTravel, ticks, 0.0, List.of(startPos, pos));
    }

    private TrapPose detectTrapPose(Player player) {
        if (player.isFallFlying()) return TrapPose.FALL_FLYING;
        if (player.isSwimming()) return TrapPose.SWIMMING;
        if (player.isVisuallyCrawling()) return TrapPose.CRAWLING;
        if (player.isCrouching()) return TrapPose.CROUCHING;
        return TrapPose.STANDING;
    }

    private int getPredictionTicksFor(TrapPose pose) {
        if (!predictMovement.get()) return 0;
        return pose == TrapPose.FALL_FLYING ? 0 : predictionTicks.get();
    }

    private PredictedTargetState predictElytraTargetState(Player player, TrapPose pose, Vec3 startPos, AABB startBox, Vec3 startVelocity) {
        List<PredictedTargetState> samples = new ArrayList<>();
        List<Vec3> path = new ArrayList<>();
        path.add(startPos);

        Vec3 pos = startPos;
        Vec3 velocity = startVelocity;
        AABB box = startBox;
        int maxLeadTicks = getAdaptiveElytraMaxLead(player, startVelocity);

        PredictedTargetState bestState = null;
        ElytraSampleScore bestScore = null;

        for (int tick = ELYTRA_MIN_LEAD_TICKS; tick <= maxLeadTicks; tick++) {
            Vec3 desiredMove = velocity;
            if (desiredMove.lengthSqr() <= MOVE_EPSILON * MOVE_EPSILON) break;

            CollisionMove collisionMove = moveWithCollision(player, box, desiredMove);
            box = collisionMove.box;
            pos = pos.add(collisionMove.movement);
            velocity = nextVelocity(player, pose, desiredMove, collisionMove.movement, false);
            path.add(pos);

            Vec3 predictedTravel = pos.subtract(startPos);
            double uncertainty = getElytraUncertainty(player, desiredMove, velocity, tick);
            PredictedTargetState sample = new PredictedTargetState(
                pose, startPos, pos, velocity, box, predictedTravel, tick, uncertainty, List.copyOf(path));
            samples.add(sample);

            ElytraSampleScore sampleScore = scoreElytraPredictionSample(sample);
            if (bestState == null || sampleScore.score > bestScore.score) {
                bestState = sample;
                bestScore = sampleScore;
            }

            // Hybrid behavior: take the first strong front-facing intercept, otherwise keep
            // sampling and fall back to the highest-confidence future state.
            if (sampleScore.frontCount > 0 && sampleScore.placeableCount >= ELYTRA_MIN_BLOCK_BUDGET && sampleScore.score >= 160.0) {
                bestState = sample;
                bestScore = sampleScore;
                break;
            }

            if (collisionMove.collidedX || collisionMove.collidedY || collisionMove.collidedZ) break;
        }

        if (bestState == null) {
            bestState = new PredictedTargetState(
                pose, startPos, startPos, startVelocity, startBox, startVelocity,
                0, getElytraUncertainty(player, startVelocity, startVelocity, 0), List.of(startPos));
            bestScore = scoreElytraPredictionSample(bestState);
        }

        lastElytraLeadTicks = Math.max(ELYTRA_MIN_LEAD_TICKS, bestState.leadTicks);
        lastElytraBlockBudget = getAdaptiveElytraBlockBudget(bestState, bestScore);
        updateDebugPrediction(bestState);
        return bestState;
    }

    private int getAdaptiveElytraMaxLead(Player player, Vec3 velocity) {
        double speed = velocity.length();
        double horizontalSpeed = Math.sqrt(horizontalLengthSqr(velocity));
        double lookAlignment = getHorizontalAlignment(velocity, player.getLookAngle());
        int lead = 4;

        if (speed > 0.7) lead++;
        if (speed > 1.15) lead++;
        if (horizontalSpeed > 1.5) lead++;
        if (boostingTicks.containsKey(player.getUUID())) lead += 2;
        if (lookAlignment < 0.35) lead--;

        return Math.max(ELYTRA_MIN_LEAD_TICKS, Math.min(ELYTRA_MAX_LEAD_TICKS, lead));
    }

    private double getElytraUncertainty(Player player, Vec3 previousVelocity, Vec3 nextVelocity, int leadTicks) {
        double speed = previousVelocity.length();
        double lookAlignment = getHorizontalAlignment(previousVelocity, player.getLookAngle());
        double turnAmount = previousVelocity.lengthSqr() <= MOVE_EPSILON * MOVE_EPSILON || nextVelocity.lengthSqr() <= MOVE_EPSILON * MOVE_EPSILON
            ? 0.0
            : 1.0 - Math.max(-1.0, Math.min(1.0, previousVelocity.normalize().dot(nextVelocity.normalize())));

        double speedFactor = Mth.clamp(speed / 2.0, 0.0, 1.0);
        double turnFactor = Mth.clamp(turnAmount * 1.8, 0.0, 1.0);
        double steeringFactor = Mth.clamp(1.0 - Math.max(0.0, lookAlignment), 0.0, 1.0);
        double leadFactor = Mth.clamp(leadTicks / (double) ELYTRA_MAX_LEAD_TICKS, 0.0, 1.0);

        return Mth.clamp(speedFactor * 0.35 + turnFactor * 0.25 + steeringFactor * 0.25 + leadFactor * 0.15,
            0.0, 1.0);
    }

    private ElytraSampleScore scoreElytraPredictionSample(PredictedTargetState sample) {
        if (mc.player == null) return new ElytraSampleScore(Double.NEGATIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY);

        Vec3 eye = mc.player.getEyePosition();
        Vec3 forward = horizontalUnit(sample.predictedTravel);
        Vec3 center = boxCenter(sample.box);
        int placeable = 0;
        int front = 0;
        double bestReachSq = Double.POSITIVE_INFINITY;

        for (BlockPos pos : getPoseTrapPoses(sample)) {
            if (!BlockPlacementManager.canPlaceOver(pos)) continue;
            Vec3 closest = clampClosestPoint(eye, new AABB(pos));
            double reachSq = eye.distanceToSqr(closest);
            if (reachSq > PLACE_RANGE * PLACE_RANGE) continue;

            placeable++;
            bestReachSq = Math.min(bestReachSq, reachSq);

            if (forward.lengthSqr() > 0.0) {
                Vec3 toBlock = new Vec3(Vec3.atCenterOf(pos).x - center.x, 0.0, Vec3.atCenterOf(pos).z - center.z);
                double len = Math.sqrt(horizontalLengthSqr(toBlock));
                if (len > MOVE_EPSILON && (toBlock.x * forward.x + toBlock.z * forward.z) / len > 0.35) {
                    front++;
                }
            }
        }

        if (placeable == 0) return new ElytraSampleScore(Double.NEGATIVE_INFINITY, 0, 0, bestReachSq);

        double reach = Math.sqrt(bestReachSq);
        double reachScore = Mth.clamp((PLACE_RANGE - reach) / PLACE_RANGE, 0.0, 1.0) * 220.0;
        double score = reachScore
            + Math.min(placeable, ELYTRA_MAX_BLOCK_BUDGET) * 18.0
            + front * 70.0
            - sample.leadTicks * (10.0 + sample.uncertainty * 22.0)
            - sample.uncertainty * 65.0;

        return new ElytraSampleScore(score, placeable, front, bestReachSq);
    }

    private int getAdaptiveElytraBlockBudget(PredictedTargetState state, ElytraSampleScore score) {
        double speed = state.velocity.length();
        int desired = ELYTRA_MIN_BLOCK_BUDGET;
        if (score.frontCount <= 1) desired++;
        if (speed > 0.7) desired++;
        if (speed > 1.15) desired++;
        desired += (int) Math.round(state.uncertainty * 4.0);

        if (score.placeableCount > 0) desired = Math.min(desired, score.placeableCount);
        return Math.max(ELYTRA_MIN_BLOCK_BUDGET, Math.min(ELYTRA_MAX_BLOCK_BUDGET, desired));
    }

    private double getHorizontalAlignment(Vec3 velocity, Vec3 look) {
        double vLen = Math.sqrt(horizontalLengthSqr(velocity));
        double lLen = Math.sqrt(horizontalLengthSqr(look));
        if (vLen <= MOVE_EPSILON || lLen <= MOVE_EPSILON) return 1.0;
        return (velocity.x * look.x + velocity.z * look.z) / (vLen * lLen);
    }

    private void updateDebugPrediction(PredictedTargetState state) {
        debugElytraPath.clear();
        debugElytraPath.addAll(state.path);
        debugElytraBox = state.box;
    }

    private void clearDebugPrediction() {
        debugElytraPath.clear();
        debugElytraBox = null;
    }

    private AABB getPoseBoxAt(Player player, TrapPose pose, Vec3 pos) {
        double width = Math.max(PLAYER_WIDTH, player.getBbWidth());
        double height = switch (pose) {
            case FALL_FLYING, SWIMMING, CRAWLING -> LOW_PROFILE_HEIGHT;
            case CROUCHING -> CROUCHING_HEIGHT;
            case STANDING -> STANDING_HEIGHT;
        };

        return new AABB(
            pos.x - width / 2.0, pos.y, pos.z - width / 2.0,
            pos.x + width / 2.0, pos.y + height, pos.z + width / 2.0
        );
    }

    private CollisionMove moveWithCollision(Player player, AABB box, Vec3 desiredMove) {
        AABB movedBox = box;

        double dy = clipAxisMove(player, movedBox, desiredMove.y, Direction.Axis.Y);
        movedBox = movedBox.move(0.0, dy, 0.0);

        double dx = clipAxisMove(player, movedBox, desiredMove.x, Direction.Axis.X);
        movedBox = movedBox.move(dx, 0.0, 0.0);

        double dz = clipAxisMove(player, movedBox, desiredMove.z, Direction.Axis.Z);
        movedBox = movedBox.move(0.0, 0.0, dz);

        return new CollisionMove(
            new Vec3(dx, dy, dz),
            movedBox,
            Math.abs(dx - desiredMove.x) > MOVE_EPSILON,
            Math.abs(dy - desiredMove.y) > MOVE_EPSILON,
            Math.abs(dz - desiredMove.z) > MOVE_EPSILON
        );
    }

    private double clipAxisMove(Player player, AABB box, double desired, Direction.Axis axis) {
        if (Math.abs(desired) <= MOVE_EPSILON) return 0.0;
        if (canOccupy(player, moveBoxAlongAxis(box, axis, desired))) return desired;

        double best = 0.0;
        double low = 0.0;
        double high = 1.0;

        for (int i = 0; i < 12; i++) {
            double mid = (low + high) * 0.5;
            double candidate = desired * mid;
            if (canOccupy(player, moveBoxAlongAxis(box, axis, candidate))) {
                best = candidate;
                low = mid;
            } else {
                high = mid;
            }
        }

        return Math.abs(best) <= MOVE_EPSILON ? 0.0 : best;
    }

    private AABB moveBoxAlongAxis(AABB box, Direction.Axis axis, double amount) {
        return switch (axis) {
            case X -> box.move(amount, 0.0, 0.0);
            case Y -> box.move(0.0, amount, 0.0);
            case Z -> box.move(0.0, 0.0, amount);
        };
    }

    private boolean canOccupy(Player player, AABB box) {
        if (mc.level == null) return false;
        return mc.level.noCollision(player, box.deflate(HITBOX_EPSILON, HITBOX_EPSILON, HITBOX_EPSILON));
    }

    private boolean isBoxOnGround(Player player, AABB box) {
        return !canOccupy(player, box.move(0.0, -0.05, 0.0));
    }

    private Vec3 nextVelocity(Player player, TrapPose pose, Vec3 desiredMove, Vec3 actualMove, boolean onGround) {
        Vec3 clipped = new Vec3(
            Math.abs(actualMove.x - desiredMove.x) > MOVE_EPSILON ? 0.0 : actualMove.x,
            Math.abs(actualMove.y - desiredMove.y) > MOVE_EPSILON ? 0.0 : actualMove.y,
            Math.abs(actualMove.z - desiredMove.z) > MOVE_EPSILON ? 0.0 : actualMove.z
        );

        if (pose == TrapPose.FALL_FLYING) {
            return boostingTicks.containsKey(player.getUUID())
                ? nextBoostedElytraVelocity(clipped)
                : nextElytraVelocity(player, clipped);
        }

        if (player.isInWater()) {
            return new Vec3(clipped.x * 0.8, (clipped.y - 0.02) * 0.8, clipped.z * 0.8);
        }

        if (player.isInLava()) {
            return new Vec3(clipped.x * 0.5, (clipped.y - 0.02) * 0.5, clipped.z * 0.5);
        }

        double y = clipped.y;
        if (!onGround) {
            y -= 0.08;
            if (y < TERMINAL_VELOCITY) y = TERMINAL_VELOCITY;
        } else if (y < 0.0) {
            y = 0.0;
        }

        double horizontalDrag = onGround ? 0.6 : 0.91;
        return new Vec3(clipped.x * horizontalDrag, y * 0.98, clipped.z * horizontalDrag);
    }

    private Vec3 nextElytraVelocity(Player player, Vec3 velocity) {
        float pitchRad = (float) Math.toRadians(player.getXRot());
        Vec3 look = player.getLookAngle();
        double cos = Math.cos(pitchRad);
        double horizSpeed = Math.hypot(velocity.x, velocity.z);
        double len = velocity.length();
        double liftFactor = cos * cos * Math.min(1.0, len / 0.4);

        double vy = velocity.y + (ELYTRA_GRAVITY + liftFactor * 0.06);
        if (velocity.y < 0.0 && horizSpeed > 0.0) vy += (-0.1 * velocity.y) * liftFactor;

        Vec3 lifted = new Vec3(velocity.x, vy, velocity.z);
        Vec3 align = new Vec3(
            look.x * LOOK_PUSH + (look.x * ALIGN_D - lifted.x) * ALIGN_E,
            look.y * LOOK_PUSH + (look.y * ALIGN_D - lifted.y) * ALIGN_E,
            look.z * LOOK_PUSH + (look.z * ALIGN_D - lifted.z) * ALIGN_E
        );
        Vec3 aligned = lifted.add(align);
        return new Vec3(aligned.x * DRAG_XZ_FLY, aligned.y * DRAG_Y_FLY, aligned.z * DRAG_XZ_FLY);
    }

    private Vec3 nextBoostedElytraVelocity(Vec3 velocity) {
        final double boostDrag = 0.991;
        double y = Math.max(velocity.y, TERMINAL_VELOCITY);
        return new Vec3(velocity.x * boostDrag, y, velocity.z * boostDrag);
    }

    private Set<BlockPos> getPoseTrapPoses(PredictedTargetState predicted) {
        Set<BlockPos> poses = new LinkedHashSet<>();
        AABB box = predicted.box.deflate(0.025, 0.0, 0.025);

        int minX = floorMin(box.minX);
        int maxX = floorMax(box.maxX);
        int minY = floorMin(box.minY);
        int maxY = floorMax(box.maxY);
        int minZ = floorMin(box.minZ);
        int maxZ = floorMax(box.maxZ);
        int wallMinY = firstTrapWallY(predicted.pose, minY, maxY);

        for (int y = wallMinY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    BlockPos occupied = new BlockPos(x, y, z);
                    for (Direction dir : HORIZONTAL_DIRS) {
                        addTrapCandidate(poses, occupied.relative(dir), box);
                    }
                }
            }
        }

        int ceilingY = maxY + 1;
        int floorY = minY - 1;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                addTrapCandidate(poses, new BlockPos(x, ceilingY, z), box);
                addTrapCandidate(poses, new BlockPos(x, floorY, z), box);
            }
        }

        addPrimaryForwardCandidates(poses, predicted, box, minX, maxX, minY, maxY, minZ, maxZ);

        return poses;
    }

    private int firstTrapWallY(TrapPose pose, int minY, int maxY) {
        // Keep the leg-level crystal cells open for normal player poses. The
        // floor/base layer is still trapped separately at minY - 1, but the
        // block above that floor is left free so AutoCrystal can use it.
        if ((pose == TrapPose.STANDING || pose == TrapPose.CROUCHING) && minY < maxY) {
            return minY + 1;
        }

        return minY;
    }

    private void addPrimaryForwardCandidates(Set<BlockPos> poses, PredictedTargetState predicted, AABB box,
                                             int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        Direction forward = primaryHorizontalDirection(predicted.predictedTravel);
        if (forward == null) return;
        int wallMinY = firstTrapWallY(predicted.pose, minY, maxY);

        switch (forward) {
            case EAST -> {
                for (int y = wallMinY; y <= maxY; y++) for (int z = minZ; z <= maxZ; z++) addTrapCandidate(poses, new BlockPos(maxX + 1, y, z), box);
            }
            case WEST -> {
                for (int y = wallMinY; y <= maxY; y++) for (int z = minZ; z <= maxZ; z++) addTrapCandidate(poses, new BlockPos(minX - 1, y, z), box);
            }
            case SOUTH -> {
                for (int y = wallMinY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) addTrapCandidate(poses, new BlockPos(x, y, maxZ + 1), box);
            }
            case NORTH -> {
                for (int y = wallMinY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) addTrapCandidate(poses, new BlockPos(x, y, minZ - 1), box);
            }
            default -> {}
        }
    }

    private void addTrapCandidate(Set<BlockPos> poses, BlockPos pos, AABB targetBox) {
        if (new AABB(pos).intersects(targetBox.deflate(HITBOX_EPSILON, HITBOX_EPSILON, HITBOX_EPSILON))) return;
        poses.add(pos.immutable());
    }

    private void sortTrapCandidates(List<BlockPos> poses, PredictedTargetState predicted, Vec3 eyePos) {
        Vec3 forward = horizontalUnit(predicted.predictedTravel);
        Vec3 center = boxCenter(predicted.box);

        poses.sort(Comparator
            .<BlockPos>comparingDouble(pos -> scoreTrapCandidate(pos, predicted, center, forward)).reversed()
            .thenComparingDouble(pos -> eyePos.distanceToSqr(Vec3.atCenterOf(pos))));
    }

    private double scoreTrapCandidate(BlockPos pos, PredictedTargetState predicted, Vec3 center, Vec3 forward) {
        double score = 0.0;
        Vec3 blockCenter = Vec3.atCenterOf(pos);

        if (forward.lengthSqr() > 0.0) {
            Vec3 toBlock = new Vec3(blockCenter.x - center.x, 0.0, blockCenter.z - center.z);
            double len = Math.sqrt(horizontalLengthSqr(toBlock));
            if (len > MOVE_EPSILON) {
                double dot = (toBlock.x * forward.x + toBlock.z * forward.z) / len;
                score += dot * 120.0;
                if (dot > 0.35) score += 180.0;
                if (dot < -0.25) score -= 120.0;
            }
        }

        if (blockCenter.y >= predicted.box.minY && blockCenter.y <= predicted.box.maxY) {
            score += 45.0;
        } else if (blockCenter.y > predicted.box.maxY) {
            score += 12.0;
        } else {
            score -= 8.0;
        }

        if (predicted.pose == TrapPose.FALL_FLYING || predicted.pose == TrapPose.SWIMMING || predicted.pose == TrapPose.CRAWLING) {
            score += blockCenter.y >= predicted.box.minY && blockCenter.y <= predicted.box.maxY ? 35.0 : 0.0;
        }

        return score;
    }

    private Direction primaryHorizontalDirection(Vec3 movement) {
        if (horizontalLengthSqr(movement) <= MOVE_EPSILON * MOVE_EPSILON) return null;
        return Math.abs(movement.x) >= Math.abs(movement.z)
            ? (movement.x >= 0.0 ? Direction.EAST : Direction.WEST)
            : (movement.z >= 0.0 ? Direction.SOUTH : Direction.NORTH);
    }

    private Vec3 horizontalUnit(Vec3 movement) {
        double length = Math.sqrt(horizontalLengthSqr(movement));
        if (length <= MOVE_EPSILON) return Vec3.ZERO;
        return new Vec3(movement.x / length, 0.0, movement.z / length);
    }

    private static double horizontalLengthSqr(Vec3 vec) {
        return vec.x * vec.x + vec.z * vec.z;
    }

    private static Vec3 boxCenter(AABB box) {
        return new Vec3(
            (box.minX + box.maxX) * 0.5,
            (box.minY + box.maxY) * 0.5,
            (box.minZ + box.maxZ) * 0.5
        );
    }

    private static int floorMin(double value) {
        return Mth.floor(value + HITBOX_EPSILON);
    }

    private static int floorMax(double value) {
        return Mth.floor(value - HITBOX_EPSILON);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Pose calculation — Standing
    // ═══════════════════════════════════════════════════════════════

    private Set<BlockPos> getStandingBlockPoses() {
        Vec3 centerPos = this.target.position();

        // Predict future position based on velocity
        if (predictMovement.get() && predictionTicks.get() > 0) {
            Vec3 vel = target.getDeltaMovement();
            centerPos = centerPos.add(vel.scale(predictionTicks.get()));
        }

        Set<BlockPos> poses = new LinkedHashSet<>();

        double width = this.target.getBbWidth();
        double height = this.target.getBbHeight();
        AABB boundingBox = new AABB(
            centerPos.x - width / 2, centerPos.y, centerPos.z - width / 2,
            centerPos.x + width / 2, centerPos.y + height, centerPos.z + width / 2
        ).deflate(0.05, 0.0, 0.05);

        // Block columns the player occupies horizontally
        int minX = (int) Math.floor(boundingBox.minX);
        int maxX = (int) Math.floor(boundingBox.maxX);
        int minZ = (int) Math.floor(boundingBox.minZ);
        int maxZ = (int) Math.floor(boundingBox.maxZ);

        // Y range the player occupies
        int feetBlockY = (int) Math.floor(boundingBox.minY);
        int headBlockY = (int) Math.floor(boundingBox.maxY - 0.01);

        // Walls at body and head level only (skip feet to allow crystals)
        // Only place blocks OUTSIDE the occupied columns to avoid placing inside the player
        for (int y = feetBlockY + 1; y <= headBlockY; y++) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    for (Direction dir : HORIZONTAL_DIRS) {
                        BlockPos wallPos = new BlockPos(x, y, z).relative(dir);
                        // Skip if this wall position is inside the player's occupied footprint
                        if (wallPos.getX() >= minX && wallPos.getX() <= maxX
                                && wallPos.getZ() >= minZ && wallPos.getZ() <= maxZ) {
                            continue;
                        }
                        poses.add(wallPos);
                    }
                }
            }
        }

        // Ceiling above head to prevent jumping out
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                poses.add(new BlockPos(x, headBlockY + 1, z));
            }
        }

        // Floor below feet to prevent falling out
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                poses.add(new BlockPos(x, feetBlockY - 1, z));
            }
        }

        return poses;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Pose calculation — Crawling
    // ═══════════════════════════════════════════════════════════════

    private Set<BlockPos> getCrawlingTrapPoses(Player player) {
        Vec3 centerPos = player.position();

        // Predict future position based on velocity
        if (predictMovement.get() && predictionTicks.get() > 0) {
            Vec3 vel = player.getDeltaMovement();
            centerPos = centerPos.add(vel.scale(predictionTicks.get()));
        }

        Set<BlockPos> poses = new LinkedHashSet<>();

        double width = player.getBbWidth();
        double height = player.getBbHeight();
        AABB boundingBox = new AABB(
            centerPos.x - width / 2, centerPos.y, centerPos.z - width / 2,
            centerPos.x + width / 2, centerPos.y + height, centerPos.z + width / 2
        ).deflate(0.05, 0.1, 0.05);

        double feetY = centerPos.y;
        AABB feetBox = new AABB(boundingBox.minX, feetY, boundingBox.minZ, boundingBox.maxX, feetY + 0.1, boundingBox.maxZ);

        // Collect all block positions the player occupies at feet level
        Set<BlockPos> occupiedPoses = new LinkedHashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(
                (int) Math.floor(feetBox.minX), (int) Math.floor(feetBox.minY), (int) Math.floor(feetBox.minZ),
                (int) Math.floor(feetBox.maxX), (int) Math.floor(feetBox.maxY), (int) Math.floor(feetBox.maxZ))) {
            occupiedPoses.add(pos.immutable());
        }

        // Detect crawl→standing transition: if any block at Y+1 is air or being mined,
        // the player can potentially stand up. Pre-place standing-height blocks to prevent escape.
        boolean canStandUp = false;
        SilentMine silentMine = SilentMine.get();
        for (BlockPos pos : occupiedPoses) {
            BlockPos abovePos = pos.above();
            BlockState aboveState = mc.level.getBlockState(abovePos);
            if (aboveState.isAir() || aboveState.canBeReplaced()
                    || (silentMine != null && silentMine.isEnabled() && silentMine.isMining(abovePos))) {
                canStandUp = true;
                break;
            }
        }

        for (BlockPos pos : occupiedPoses) {
            // Cardinal neighbors: place around air gaps
            for (Direction dir : HORIZONTAL_DIRS) {
                BlockPos adjacent = pos.relative(dir);
                if (!mc.level.getBlockState(adjacent).isAir()) continue;

                // Place around the air gap, but not on the player's own positions
                for (Direction dir2 : HORIZONTAL_DIRS) {
                    BlockPos placePos = adjacent.relative(dir2);
                    if (!occupiedPoses.contains(placePos) && !placePos.equals(pos)) {
                        poses.add(placePos);
                    }
                }
            }

            // Above and below for vertical containment
            poses.add(pos.above());
            BlockPos belowPos = pos.below();
            if (BlockPlacementManager.canPlaceOver(belowPos)) {
                poses.add(belowPos);
            }

            // Crawl→standing transition: add blocks at standing height (Y+2 head, Y+1 walls)
            if (canStandUp) {
                BlockPos standingHead = pos.above(2);
                poses.add(standingHead);

                // Surround at standing body height (Y+1) — same as standing trap walls
                for (Direction dir : HORIZONTAL_DIRS) {
                    poses.add(pos.above().relative(dir));
                }
            }
        }

        return poses;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Pose calculation — Swimming
    // ═══════════════════════════════════════════════════════════════

    private Set<BlockPos> getSwimmingTrapPoses(Player player) {
        if (mc.level == null || player == null) return new LinkedHashSet<>();

        Vec3 centerPos = player.position();
        Set<BlockPos> poses = new LinkedHashSet<>();

        double width = player.getBbWidth();
        double height = player.getBbHeight();
        AABB boundingBox = new AABB(
            centerPos.x - width / 2, centerPos.y, centerPos.z - width / 2,
            centerPos.x + width / 2, centerPos.y + height, centerPos.z + width / 2
        ).deflate(0.05, 0.1, 0.05);

        int minX = (int) Math.floor(boundingBox.minX - 1);
        int maxX = (int) Math.ceil(boundingBox.maxX);
        int minY = (int) Math.floor(boundingBox.minY - 1);
        int maxY = (int) Math.ceil(boundingBox.maxY);
        int minZ = (int) Math.floor(boundingBox.minZ - 1);
        int maxZ = (int) Math.ceil(boundingBox.maxZ);

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    boolean isInside = x >= boundingBox.minX && x < boundingBox.maxX &&
                        y >= boundingBox.minY && y < boundingBox.maxY &&
                        z >= boundingBox.minZ && z < boundingBox.maxZ;

                    if (isInside) continue;

                    BlockPos pos = new BlockPos(x, y, z);
                    if (BlockPlacementManager.canPlaceOver(pos)) {
                        poses.add(pos);
                    }
                }
            }
        }
        return poses;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Pose calculation — Elytra
    // ═══════════════════════════════════════════════════════════════

    private Set<BlockPos> getElytraTrapPoses(Player player) {
        Set<BlockPos> poses = new LinkedHashSet<>();

        if (buildInterceptNext) {
            UUID id = player.getUUID();
            int leadTicks = getAdaptiveElytraMaxLead(player, player.getDeltaMovement());
            Vec3 pred = boostingTicks.containsKey(id)
                ? simulateBoostedElytraFuturePos(player, leadTicks)
                : simulateElytraFuturePos(player, leadTicks);

            lockedCenter = BlockPos.containing(pred);
            lockedTargetUUID = player.getUUID();
            Vec3 targetVel = target.getDeltaMovement();

            Map<Direction.Axis, Double> axisStrength = Stream.of(Direction.Axis.values())
                .collect(Collectors.toMap(axis -> axis, axis -> Math.abs(getAxisComponent(targetVel, axis))));

            List<Direction.Axis> sortedAxes = axisStrength.entrySet().stream()
                .sorted(Map.Entry.<Direction.Axis, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

            lockedPrimary = sortedAxes.get(0);
            lockedSecondary = sortedAxes.get(1);
            lockedTertiary = sortedAxes.get(2);

            lockedPrimaryDir = (int) Math.signum(getAxisComponent(targetVel, lockedPrimary));
            if (lockedPrimaryDir == 0) lockedPrimaryDir = 1;

            lockedSecondaryDir = (int) Math.signum(getAxisComponent(targetVel, lockedSecondary));
            if (lockedSecondaryDir == 0) lockedSecondaryDir = 1;

            lockedTertiaryDir = (int) Math.signum(getAxisComponent(targetVel, lockedTertiary));
            if (lockedTertiaryDir == 0) lockedTertiaryDir = 1;

            for (int i = 0; i < 2; i++) {
                for (int j = 0; j < 2; j++) {
                    poses.add(offsetAlongAxis(offsetAlongAxis(offsetAlongAxis(lockedCenter,
                        lockedPrimary, lockedPrimaryDir),
                        lockedSecondary, i * lockedSecondaryDir),
                        lockedTertiary, j * lockedTertiaryDir));
                }
            }
            for (int i = 0; i < 2; i++) {
                poses.add(offsetAlongAxis(offsetAlongAxis(lockedCenter,
                    lockedSecondary, 2 * lockedSecondaryDir),
                    lockedTertiary, i * lockedTertiaryDir));
                poses.add(offsetAlongAxis(offsetAlongAxis(lockedCenter,
                    lockedTertiary, 2 * lockedTertiaryDir),
                    lockedSecondary, i * lockedSecondaryDir));
            }

            int maxStopBlocks = lastElytraBlockBudget;
            if (poses.size() > maxStopBlocks) {
                List<BlockPos> prioritized = new ArrayList<>(poses);
                prioritized.sort(Comparator.comparingDouble(this::scoreElytraStopBlock).reversed());
                poses.clear();
                for (int i = 0; i < Math.min(maxStopBlocks, prioritized.size()); i++) {
                    poses.add(prioritized.get(i));
                }
            }
        } else {
            AABB boundingBox = player.getBoundingBox().deflate(0.01, 0.1, 0.01);
            int feetY = player.blockPosition().getY();

            int minX = (int) Math.floor(boundingBox.minX);
            int maxX = (int) Math.floor(boundingBox.maxX);
            int minZ = (int) Math.floor(boundingBox.minZ);
            int maxZ = (int) Math.floor(boundingBox.maxZ);

            for (int x = minX; x <= maxX; ++x) {
                for (int z = minZ; z <= maxZ; ++z) {
                    BlockPos feetPos = new BlockPos(x, feetY, z);

                    for (int offsetX = -1; offsetX <= 1; ++offsetX) {
                        for (int offsetZ = -1; offsetZ <= 1; ++offsetZ) {
                            if (Math.abs(offsetX) + Math.abs(offsetZ) == 1) {
                                BlockPos adjacentPos = feetPos.offset(offsetX, 0, offsetZ);
                                if (BlockPlacementManager.canPlaceOver(adjacentPos)) {
                                    poses.add(adjacentPos);
                                }

                                BlockPos headPos = adjacentPos.above();
                                if (BlockPlacementManager.canPlaceOver(headPos)) {
                                    poses.add(headPos);
                                }
                            }
                        }
                    }

                    BlockPos belowFeetPos = feetPos.below();
                    if (BlockPlacementManager.canPlaceOver(belowFeetPos)) {
                        poses.add(belowFeetPos);
                    }

                    BlockPos aboveHeadPos = feetPos.above(2);
                    if (BlockPlacementManager.canPlaceOver(aboveHeadPos)) {
                        poses.add(aboveHeadPos);
                    }
                }
            }
        }

        return poses;
    }

    private double scoreElytraStopBlock(BlockPos pos) {
        if (lockedCenter == null || lockedPrimary == null || lockedSecondary == null || lockedTertiary == null) return 0.0;

        int relPrimary = getAxisComponent(pos, lockedPrimary) - getAxisComponent(lockedCenter, lockedPrimary);
        int relSecondary = Math.abs(getAxisComponent(pos, lockedSecondary) - getAxisComponent(lockedCenter, lockedSecondary));
        int relTertiary = Math.abs(getAxisComponent(pos, lockedTertiary) - getAxisComponent(lockedCenter, lockedTertiary));

        double score = 0.0;

        // The forward intercept plane (in velocity direction) should be first.
        if (relPrimary == lockedPrimaryDir) score += 100.0;
        else if (relPrimary == 0) score += 40.0;

        // Prefer center-ish blocks before wider shell extensions when counts are low.
        score -= relSecondary * 6.0;
        score -= relTertiary * 6.0;

        // Secondary shell blockers still matter but should come after the direct intercept.
        if (relSecondary >= 2 || relTertiary >= 2) score += 8.0;

        return score;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Elytra simulation
    // ═══════════════════════════════════════════════════════════════

    private Vec3 simulateElytraFuturePos(Player player, int ticks) {
        Vec3 pos = player.position();
        Vec3 vel = player.getDeltaMovement();

        float pitchRad = (float) Math.toRadians(player.getXRot());
        Vec3 look = player.getLookAngle();
        double cos = Math.cos(pitchRad);

        for (int i = 0; i < ticks; i++) {
            pos = pos.add(vel);

            double horizSpeed = Math.hypot(vel.x, vel.z);
            double len = vel.length();
            double liftFactor = cos * cos * Math.min(1.0, len / 0.4);

            double vy = vel.y + (ELYTRA_GRAVITY + liftFactor * 0.06);

            if (vel.y < 0.0 && horizSpeed > 0.0) vy += (-0.1 * vel.y) * liftFactor;

            Vec3 vAfterLift = new Vec3(vel.x, vy, vel.z);

            Vec3 align = new Vec3(
                look.x * LOOK_PUSH + (look.x * ALIGN_D - vAfterLift.x) * ALIGN_E,
                look.y * LOOK_PUSH + (look.y * ALIGN_D - vAfterLift.y) * ALIGN_E,
                look.z * LOOK_PUSH + (look.z * ALIGN_D - vAfterLift.z) * ALIGN_E
            );
            Vec3 vAligned = vAfterLift.add(align);

            vel = new Vec3(vAligned.x * DRAG_XZ_FLY, vAligned.y * DRAG_Y_FLY, vAligned.z * DRAG_XZ_FLY);
        }
        return pos;
    }

    private Vec3 simulateBoostedElytraFuturePos(Player player, int ticks) {
        Vec3 pos = player.position();
        Vec3 vel = player.getDeltaMovement();

        final double BOOST_DRAG = 0.991;

        for (int i = 0; i < ticks; i++) {
            pos = pos.add(vel);

            double vy = vel.y;
            if (vy < TERMINAL_VELOCITY) vy = TERMINAL_VELOCITY;

            vel = new Vec3(vel.x * BOOST_DRAG, vy, vel.z * BOOST_DRAG);
        }
        return pos;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Event: Render
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get() || target == null) return;
        draw();
    }

    private void draw() {
        Colors colors = Colors.get();
        if (colors == null) return;

        long now = System.currentTimeMillis();
        double fadeMs = colors.placementFadeTime.get() * 1000.0;

        boolean drawDebugPrediction = debugPrediction.get() && !debugElytraPath.isEmpty();
        if (renderLastPlacedBlock.isEmpty() && renderLastRemovedBlock.isEmpty() && !drawDebugPrediction) return;

        RenderShape shape = shapeMode.get();
        float lw = colors.placementLineWidth.get();
        int fillColor = colors.placementFillColor.toARGB();
        int lineColor = colors.placementLineColor.toARGB();

        for (Map.Entry<BlockPos, Long> entry : renderLastPlacedBlock.entrySet()) {
            double elapsed = now - entry.getValue();
            if (fadeMs > 0 && elapsed > fadeMs) continue;
            double timeCompletion = fadeMs > 0 ? elapsed / fadeMs : 0.0;

            int sideARGB = RenderUtils.withAlpha(fillColor, (int) (getAlpha(fillColor) * (1.0 - timeCompletion)));
            int lineARGB = RenderUtils.withAlpha(lineColor, (int) (getAlpha(lineColor) * (1.0 - timeCompletion)));
            drawBlock(entry.getKey(), sideARGB, lineARGB, shape, lw);
        }

        for (Map.Entry<BlockPos, Long> entry : renderLastRemovedBlock.entrySet()) {
            double elapsed = now - entry.getValue();
            if (fadeMs > 0 && elapsed > fadeMs) continue;
            double timeCompletion = fadeMs > 0 ? elapsed / fadeMs : 0.0;

            int sideARGB = RenderUtils.withAlpha(fillColor, (int) (getAlpha(fillColor) * (1.0 - timeCompletion)));
            int lineARGB = RenderUtils.withAlpha(lineColor, (int) (getAlpha(lineColor) * (1.0 - timeCompletion)));
            drawBlock(entry.getKey(), sideARGB, lineARGB, shape, lw);
        }

        if (drawDebugPrediction) {
            drawDebugPrediction(lw);
        }
    }

    private void drawDebugPrediction(float lineWidth) {
        int pathColor = 0xAA00D5FF;
        int boxColor = 0xAAFF0080;
        int pointColor = 0x4400D5FF;

        for (int i = 1; i < debugElytraPath.size(); i++) {
            RenderUtils.drawLine(debugElytraPath.get(i - 1).add(0.0, LOW_PROFILE_HEIGHT * 0.5, 0.0),
                debugElytraPath.get(i).add(0.0, LOW_PROFILE_HEIGHT * 0.5, 0.0), pathColor, Math.max(1.0f, lineWidth));
        }

        for (Vec3 point : debugElytraPath) {
            AABB marker = AABB.ofSize(point.add(0.0, LOW_PROFILE_HEIGHT * 0.5, 0.0), 0.12, 0.12, 0.12);
            RenderUtils.drawBoxFill(marker, pointColor);
            RenderUtils.drawBoxOutline(marker, pathColor, Math.max(1.0f, lineWidth));
        }

        if (debugElytraBox != null) {
            RenderUtils.drawBoxOutline(debugElytraBox, boxColor, Math.max(1.5f, lineWidth + 0.5f));
        }
    }

    private void drawBlock(BlockPos pos, int sideARGB, int lineARGB, RenderShape shape, float lw) {
        AABB box = new AABB(pos);
        if (shape == RenderShape.BOTH || shape == RenderShape.SIDES) {
            RenderUtils.drawBoxFill(box, sideARGB);
        }
        if (shape == RenderShape.BOTH || shape == RenderShape.LINES) {
            RenderUtils.drawBoxOutline(box, lineARGB, lw);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Target finding
    // ═══════════════════════════════════════════════════════════════

    private boolean isIgnoredCrawlingTarget(Player player) {
        return ignoreCrawled.get() && player != null && player.isVisuallyCrawling() && !player.isFallFlying();
    }

    private boolean isBadTarget(Player player, double range) {
        if (player == null || mc.player == null || mc.level == null) return true;
        if (player.isDeadOrDying() || player.getHealth() <= 0) return true;
        if (mc.player.distanceToSqr(player) > range * range) return true;
        return !player.isAlive();
    }

    private Player findTrapTarget() {
        if (mc.player == null || mc.level == null) return null;

        List<Player> candidates = new ArrayList<>();
        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            if (player.isDeadOrDying() || player.getHealth() <= 0) continue;
            if (mc.player.distanceToSqr(player) > 14.0 * 14.0) continue;
            if (!RelationsConfig.get().shouldAttack(player)) continue;
            GameType gameMode = getPlayerGameMode(player);
            if (gameMode != null && gameMode != GameType.SURVIVAL) continue;
            if (isIgnoredCrawlingTarget(player)) continue;
            candidates.add(player);
        }

        if (candidates.isEmpty()) return null;

        candidates.sort(Comparator.comparingDouble(p -> mc.player.distanceToSqr(p)));

        return candidates.get(0);
    }

    private GameType getPlayerGameMode(Player player) {
        if (mc.getConnection() == null) return null;
        PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
        return info != null ? info.getGameMode() : null;
    }

    /**
     * Search LogoutSpots for the closest ghost within 14 blocks in the current dimension.
     * Returns the ghost entity (a Player subclass) or null if nothing is found.
     */
    private Player findLogoutTarget() {
        if (mc.player == null || mc.level == null) return null;
        LogoutSpots module = LogoutSpots.get();
        if (module == null || !module.isEnabled()) return null;

        Vec3 playerPos = mc.player.position();
        double bestDistSq = 14.0 * 14.0;
        LogoutSpots.LogoutEntry bestEntry = null;

        for (LogoutSpots.LogoutEntry entry : module.getLogoutSpots().values()) {
            if (!mc.level.dimension().equals(entry.dimension)) continue;
            if (entry.ghost == null || !entry.ghost.isAlive()) continue;
            double distSq = playerPos.distanceToSqr(entry.pos);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestEntry = entry;
            }
        }

        return bestEntry != null ? bestEntry.ghost : null;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Utility helpers
    // ═══════════════════════════════════════════════════════════════

    private double fadeTimeMs() {
        Colors colors = Colors.get();
        return colors != null ? colors.placementFadeTime.get() * 1000.0 : 300.0;
    }

    private static int getAlpha(int argb) {
        return (argb >> 24) & 0xFF;
    }

    private static Vec3 clampClosestPoint(Vec3 eyePos, AABB box) {
        double x = Mth.clamp(eyePos.x, box.minX, box.maxX);
        double y = Mth.clamp(eyePos.y, box.minY, box.maxY);
        double z = Mth.clamp(eyePos.z, box.minZ, box.maxZ);
        return new Vec3(x, y, z);
    }

    private static int getAxisComponent(BlockPos pos, Direction.Axis axis) {
        return switch (axis) {
            case X -> pos.getX();
            case Y -> pos.getY();
            case Z -> pos.getZ();
        };
    }

    private static double getAxisComponent(Vec3 vec, Direction.Axis axis) {
        return switch (axis) {
            case X -> vec.x;
            case Y -> vec.y;
            case Z -> vec.z;
        };
    }

    private static BlockPos offsetAlongAxis(BlockPos pos, Direction.Axis axis, int amount) {
        return switch (axis) {
            case X -> pos.offset(amount, 0, 0);
            case Y -> pos.offset(0, amount, 0);
            case Z -> pos.offset(0, 0, amount);
        };
    }

    private static Block getBlockFromId(String id) {
        try {
            Identifier ident = id.contains(":")
                ? Identifier.parse(id)
                : Identifier.fromNamespaceAndPath("minecraft", id);
            return BuiltInRegistries.BLOCK.getValue(ident);
        } catch (Exception e) {
            return Blocks.AIR;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Enums
    // ═══════════════════════════════════════════════════════════════

    public enum RenderShape {
        BOTH,
        LINES,
        SIDES
    }

    public enum TopMode {
        FULL, TOP, FACE, NONE
    }

    public enum BottomMode {
        SINGLE, PLATFORM, FULL, NONE
    }
}
