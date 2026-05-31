package me.hackware.client.systems.modules.categories.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jetbrains.annotations.Nullable;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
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
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Predicts hostile ender pearl trajectories and places obsidian into the
 * earliest valid path block so the pearl collides before the thrower escapes.
 */
public class PearlBlocker extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final double PEARL_GRAVITY = 0.03;
    private static final double AIR_DRAG = 0.99;
    private static final double WATER_DRAG = 0.8;
    private static final double SAMPLE_STEP = 0.15;
    private static final double PEARL_RADIUS = 0.15;

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Integer> predictionTicks = addSettings(
            new NumberSetting<>("PredictionTicks", "How many pearl physics ticks to simulate ahead.", 20)
                    .min(5).max(40).step(1));

    private final NumberSetting<Double> pearlRange = addSettings(
            new NumberSetting<>("PearlRange", "Maximum distance to consider hostile pearls.", 32.0)
                    .min(4.0).max(96.0).step(1.0));

    private final NumberSetting<Double> placeRange = addSettings(
            new NumberSetting<>("PlaceRange", "Maximum block placement range.", 5.4)
                    .min(0.0).max(6.0).step(0.1));

    private final NumberSetting<Integer> placeDelayMs = addSettings(
            new NumberSetting<>("PlaceDelay", "Minimum milliseconds between blocker placements.", 50)
                    .min(0).max(1000).step(25));

    private final BooleanSetting pauseEat = addSettings(
            new BooleanSetting("PauseEat", "Pause while using/eating items.", true));

    private final BooleanSetting avoidSelf = addSettings(
            new BooleanSetting("NoSelfTrap", "Avoid placing blocks in or too close to your own hitbox.", true));

    // ─── Render ──────────────────────────────────────────────────

    private final SettingGroup renderGroup = addSettings(
            new SettingGroup("Render", "Render the predicted pearl blocker position using global placement colors.")
                    .toggleable().defaultValue(true));

    private final EnumSetting<RenderShape> shapeMode = renderGroup.addSettings(
            new EnumSetting<>("ShapeMode", "How the blocker position is rendered.", RenderShape.BOTH));

    // ─── State ───────────────────────────────────────────────────

    private Candidate currentPlan;
    private BlockPos lastPlacedPos;
    private long lastPlacedMs;
    private long lastPlaceAttemptMs;
    private String lastInfo;

    public PearlBlocker() {
        super("PearlBlocker", "Places obsidian in enemy pearl trajectories to stop escapes.", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        reset();
    }

    @Override
    protected void onDisable() {
        reset();
    }

    @Override
    public String getInfoString() {
        return lastInfo;
    }

    private void reset() {
        currentPlan = null;
        lastPlacedPos = null;
        lastPlacedMs = 0L;
        lastPlaceAttemptMs = 0L;
        lastInfo = null;
    }

    public java.util.List<DebugEntry> getDebugEntries() {
        var entries = new java.util.ArrayList<DebugEntry>();
        if (currentPlan != null) {
            entries.add(new DebugEntry("Owner", currentPlan.ownerName, 0xFFFF4444));
            entries.add(new DebugEntry("Block Pos", currentPlan.pos.toShortString(), 0xFF00FF80));
            entries.add(new DebugEntry("ETA", currentPlan.tick + "t (" + String.format(java.util.Locale.US, "%.0f%%", currentPlan.progress * 100) + ")", 0xFF4FC3F7));
            entries.add(new DebugEntry("Supported", currentPlan.supported ? "yes" : "no",
                    currentPlan.supported ? 0xFF00FF00 : 0xFFFF8800));
            entries.add(new DebugEntry("Place Dist", String.format(java.util.Locale.US, "%.2f", Math.sqrt(currentPlan.placeDistSq))));
        } else {
            entries.add(new DebugEntry("Plan", "none", 0xFF888888));
        }
        if (lastPlacedPos != null) {
            entries.add(new DebugEntry("Last Placed", lastPlacedPos.toShortString()));
            entries.add(new DebugEntry("Place Age", (System.currentTimeMillis() - lastPlacedMs) + "ms"));
        }
        int pearlCount = 0;
        if (mc.level != null && mc.player != null) {
            double rSq = pearlRange.get() * pearlRange.get();
            for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof ThrownEnderpearl p && p.isAlive() && mc.player.distanceToSqr(p) <= rSq)
                    pearlCount++;
            }
        }
        entries.add(new DebugEntry("Tracked Pearls", String.valueOf(pearlCount), pearlCount > 0 ? 0xFFFFA726 : 0xFF888888));
        return entries;
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent(priority = EventPriority.HIGH)
    private void onTick(PreTickEvent event) {
        currentPlan = null;
        lastInfo = null;

        if (mc.level == null || mc.player == null) return;
        if (pauseEat.get() && mc.player.isUsingItem()) return;
        if (!InventoryUtil.find(Items.OBSIDIAN).found()) return;

        Candidate plan = findBestPlan();
        currentPlan = plan;
        if (plan == null) return;

        lastInfo = plan.ownerName + " " + plan.tick + "t";

        long now = System.currentTimeMillis();
        if (now - lastPlaceAttemptMs < placeDelayMs.get()) return;
        lastPlaceAttemptMs = now;

        if (placeBlock(plan.pos)) {
            lastPlacedPos = plan.pos;
            lastPlacedMs = now;
        }
    }

    @Nullable
    private Candidate findBestPlan() {
        if (mc.level == null || mc.player == null) return null;

        double pearlRangeSq = pearlRange.get() * pearlRange.get();
        List<Candidate> candidates = new ArrayList<>();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof ThrownEnderpearl pearl)) continue;
            if (!pearl.isAlive()) continue;
            if (mc.player.distanceToSqr(pearl) > pearlRangeSq) continue;

            Player owner = getEnemyOwner(pearl);
            if (owner == null) continue;

            Candidate candidate = predictPearlBlocker(pearl, owner);
            if (candidate != null) candidates.add(candidate);
        }

        return candidates.stream()
                .min(Candidate.ORDER)
                .orElse(null);
    }

    @Nullable
    private Player getEnemyOwner(ThrownEnderpearl pearl) {
        Entity owner = pearl.getOwner();
        if (!(owner instanceof Player player)) return null;
        if (mc.player == null || player == mc.player) return null;
        if (player.isDeadOrDying() || player.getHealth() <= 0.0f || player.isSpectator()) return null;
        if (!RelationsConfig.get().shouldAttack(player)) return null;

        GameType gameMode = getPlayerGameMode(player);
        if (gameMode != null && gameMode != GameType.SURVIVAL) return null;

        return player;
    }

    @Nullable
    private GameType getPlayerGameMode(Player player) {
        if (mc.getConnection() == null) return null;
        PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
        return info != null ? info.getGameMode() : null;
    }

    @Nullable
    private Candidate predictPearlBlocker(ThrownEnderpearl pearl, Player owner) {
        if (mc.level == null || mc.player == null) return null;

        Vec3 pos = pearl.position();
        Vec3 velocity = pearl.getDeltaMovement();
        if (velocity.lengthSqr() < 1.0E-6) return null;

        Set<BlockPos> seen = new HashSet<>();
        int ticks = predictionTicks.get();
        String ownerName = owner.getName().getString();

        for (int tick = 1; tick <= ticks; tick++) {
            Vec3 start = pos;
            Vec3 end = start.add(velocity);

            BlockHitResult existingHit = mc.level.clip(new ClipContext(
                    start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl));
            Vec3 segmentEnd = existingHit.getType() == HitResult.Type.MISS ? end : existingHit.getLocation();

            Candidate candidate = earliestCandidateInSegment(pearl, ownerName, start, segmentEnd, tick, seen);
            if (candidate != null) return candidate;

            // If vanilla physics already hits terrain before a placeable point, the pearl is already blocked.
            if (existingHit.getType() != HitResult.Type.MISS) return null;

            pos = end;
            double drag = mc.level.getFluidState(BlockPos.containing(pos)).is(FluidTags.WATER) ? WATER_DRAG : AIR_DRAG;
            velocity = velocity.scale(drag).add(0.0, -PEARL_GRAVITY, 0.0);
            if (velocity.lengthSqr() < 1.0E-6) return null;
        }

        return null;
    }

    @Nullable
    private Candidate earliestCandidateInSegment(ThrownEnderpearl pearl, String ownerName,
                                                 Vec3 start, Vec3 end, int tick, Set<BlockPos> seen) {
        double distance = start.distanceTo(end);
        int samples = Math.max(1, Mth.ceil(distance / SAMPLE_STEP));
        Map<BlockPos, Candidate> segmentCandidates = new HashMap<>();

        for (int i = 1; i <= samples; i++) {
            double progress = i / (double) samples;
            Vec3 sample = lerp(start, end, progress);

            for (BlockPos pos : nearbyPathBlocks(sample)) {
                if (!seen.add(pos)) continue;
                if (!sweptPathCanHitBlock(start, end, pos)) continue;

                Candidate candidate = validateCandidate(pearl, ownerName, pos, tick, progress);
                if (candidate == null) continue;

                segmentCandidates.merge(pos, candidate,
                        (a, b) -> Candidate.ORDER.compare(a, b) <= 0 ? a : b);
            }
        }

        return segmentCandidates.values().stream()
                .min(Candidate.ORDER)
                .orElse(null);
    }

    private List<BlockPos> nearbyPathBlocks(Vec3 sample) {
        ArrayList<BlockPos> blocks = new ArrayList<>(27);
        Set<BlockPos> seen = new HashSet<>();

        for (double dx : new double[]{-PEARL_RADIUS, 0.0, PEARL_RADIUS}) {
            for (double dy : new double[]{-PEARL_RADIUS, 0.0, PEARL_RADIUS}) {
                for (double dz : new double[]{-PEARL_RADIUS, 0.0, PEARL_RADIUS}) {
                    BlockPos pos = BlockPos.containing(sample.x + dx, sample.y + dy, sample.z + dz);
                    if (seen.add(pos)) blocks.add(pos.immutable());
                }
            }
        }

        return blocks;
    }

    private boolean sweptPathCanHitBlock(Vec3 start, Vec3 end, BlockPos pos) {
        // The sample grid finds nearby cells; this extra distance check rejects
        // cells that were only included because the pearl was near a corner.
        AABB box = new AABB(pos).inflate(PEARL_RADIUS);
        return closestSegmentDistanceSqToBox(start, end, box) <= 1.0E-5;
    }

    private double closestSegmentDistanceSqToBox(Vec3 start, Vec3 end, AABB box) {
        Vec3 delta = end.subtract(start);
        double lenSq = delta.lengthSqr();
        if (lenSq <= 1.0E-9) return distanceSqToBox(start, box);

        // Small ternary-style search is enough for an AABB/segment distance minimum
        // over one pearl tick and avoids depending on mapping-specific AABB.clip APIs.
        double lo = 0.0;
        double hi = 1.0;
        for (int i = 0; i < 12; i++) {
            double m1 = lo + (hi - lo) / 3.0;
            double m2 = hi - (hi - lo) / 3.0;
            double d1 = distanceSqToBox(start.add(delta.scale(m1)), box);
            double d2 = distanceSqToBox(start.add(delta.scale(m2)), box);
            if (d1 < d2) hi = m2;
            else lo = m1;
        }

        double t = (lo + hi) * 0.5;
        return distanceSqToBox(start.add(delta.scale(t)), box);
    }

    private double distanceSqToBox(Vec3 point, AABB box) {
        Vec3 clamped = clampToBox(point, box);
        return point.distanceToSqr(clamped);
    }

    @Nullable
    private Candidate validateCandidate(ThrownEnderpearl pearl, String ownerName, BlockPos pos,
                                        int tick, double progress) {
        if (mc.level == null || mc.player == null) return null;
        if (SilentMine.isRebreakTarget(pos)) return null;
        if (!withinPlaceRange(pos)) return null;
        if (avoidSelf.get() && isSelfTrapRisk(pos)) return null;
        if (!BlockPlacementManager.canPlaceOver(pos)) return null;

        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (bpm.isOnPlaceCooldown(pos)) return null;
        if (!bpm.checkPlacement(Items.OBSIDIAN, pos)) return null;
        if (new AABB(pos).inflate(0.05).intersects(pearl.getBoundingBox())) return null;
        if (hasBlockingEntity(pos, pearl)) return null;

        boolean supported = BlockPlacementManager.getPlaceOnDirection(pos) != null;
        double placeDistSq = mc.player.getEyePosition().distanceToSqr(clampToBox(mc.player.getEyePosition(), new AABB(pos)));
        return new Candidate(pos.immutable(), ownerName, tick, progress, supported, placeDistSq);
    }

    private boolean placeBlock(BlockPos pos) {
        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (!bpm.beginPlacement(List.of(pos), Items.OBSIDIAN)) return false;
        try {
            return bpm.placeBlock(Items.OBSIDIAN, pos);
        } finally {
            bpm.endPlacement();
        }
    }

    private boolean withinPlaceRange(BlockPos pos) {
        if (mc.player == null) return false;
        AABB box = new AABB(pos);
        Vec3 eye = mc.player.getEyePosition();
        return eye.distanceToSqr(clampToBox(eye, box)) <= placeRange.get() * placeRange.get();
    }

    private boolean isSelfTrapRisk(BlockPos pos) {
        if (mc.player == null) return false;
        AABB self = mc.player.getBoundingBox().inflate(0.08, 0.05, 0.08);
        return new AABB(pos).intersects(self);
    }

    private boolean hasBlockingEntity(BlockPos pos, ThrownEnderpearl pearl) {
        if (mc.level == null) return true;
        AABB box = new AABB(pos).inflate(0.001);

        for (Entity entity : mc.level.getEntities(null, box)) {
            if (entity == pearl) continue;
            if (!entity.isAlive()) continue;
            if (entity instanceof Player player && player.isSpectator()) continue;
            if (entity.getBoundingBox().intersects(box)) return true;
        }

        return false;
    }

    private static Vec3 lerp(Vec3 start, Vec3 end, double t) {
        return new Vec3(
                Mth.lerp(t, start.x, end.x),
                Mth.lerp(t, start.y, end.y),
                Mth.lerp(t, start.z, end.z));
    }

    private static Vec3 clampToBox(Vec3 point, AABB box) {
        return new Vec3(
                Mth.clamp(point.x, box.minX, box.maxX),
                Mth.clamp(point.y, box.minY, box.maxY),
                Mth.clamp(point.z, box.minZ, box.maxZ));
    }

    // ─── Render ──────────────────────────────────────────────────

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get()) return;

        Colors colors = Colors.get();
        if (colors == null) return;

        int fillColor = colors.placementFillColor.toARGB();
        int lineColor = colors.placementLineColor.toARGB();
        float lineWidth = colors.placementLineWidth.get();
        RenderShape shape = shapeMode.get();

        if (currentPlan != null) {
            drawBlock(currentPlan.pos, fillColor, lineColor, shape, lineWidth);
        }

        if (lastPlacedPos != null) {
            long now = System.currentTimeMillis();
            double fadeMs = Math.max(0.0, colors.placementFadeTime.get() * 1000.0);
            if (fadeMs <= 0.0 || now - lastPlacedMs > fadeMs) {
                lastPlacedPos = null;
            } else {
                double fade = Mth.clamp(1.0 - (now - lastPlacedMs) / fadeMs, 0.0, 1.0);
                int fadedFill = RenderUtils.withAlpha(fillColor, (int) Math.round(alpha(fillColor) * fade));
                int fadedLine = RenderUtils.withAlpha(lineColor, (int) Math.round(alpha(lineColor) * fade));
                drawBlock(lastPlacedPos, fadedFill, fadedLine, shape, lineWidth);
            }
        }
    }

    private void drawBlock(BlockPos pos, int fillColor, int lineColor, RenderShape shape, float lineWidth) {
        AABB box = new AABB(pos);
        if (shape == RenderShape.BOTH || shape == RenderShape.SIDES) {
            RenderUtils.drawBoxFill(box, fillColor);
        }
        if (shape == RenderShape.BOTH || shape == RenderShape.LINES) {
            RenderUtils.drawBoxOutline(box, lineColor, lineWidth);
        }
    }

    private static int alpha(int argb) {
        return (argb >>> 24) & 0xFF;
    }

    public enum RenderShape {
        BOTH,
        LINES,
        SIDES
    }

    private record Candidate(BlockPos pos, String ownerName, int tick, double progress,
                             boolean supported, double placeDistSq) {
        private static final Comparator<Candidate> ORDER = Comparator
                .comparingInt(Candidate::tick)
                .thenComparingDouble(Candidate::progress)
                .thenComparing(candidate -> !candidate.supported)
                .thenComparingDouble(Candidate::placeDistSq);
    }
}
