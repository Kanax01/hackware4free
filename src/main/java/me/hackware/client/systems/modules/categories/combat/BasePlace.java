package me.hackware.client.systems.modules.categories.combat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jetbrains.annotations.Nullable;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.util.DamageUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Colors;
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
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Places obsidian bases for end-crystal placements, with optional sponge support
 * for waterlogged targets. Ported from the old client implementation to Hackware's
 * module, placement, damage, relations, and global render-color systems.
 */
public class BasePlace extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final double UPGRADE_MULTIPLIER = 2.0;

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Double> enemyRange = addSettings(
            new NumberSetting<>("EnemyRange", "Maximum range to search for enemies.", 12.0)
                    .min(0.1).max(20.0).step(0.5));

    private final NumberSetting<Double> placeRange = addSettings(
            new NumberSetting<>("PlaceRange", "Maximum range for placing obsidian or sponge bases.", 5.1)
                    .min(0.0).max(6.0).step(0.1));

    private final NumberSetting<Double> breakRange = addSettings(
            new NumberSetting<>("BreakRange", "Maximum range assumed for breaking crystals on the base.", 3.0)
                    .min(0.0).max(7.0).step(0.1));

    private final NumberSetting<Double> minDamage = addSettings(
            new NumberSetting<>("MinDamage", "Minimum crystal damage to the enemy required for placement.", 4.0)
                    .min(0.0).max(20.0).step(0.25));

    private final BooleanSetting assumeBestArmor = addSettings(
            new BooleanSetting("AssumeBestArmor", "Assume targets have optimal armor enchantments for damage estimation.", true));

    private final NumberSetting<Double> diffRatio = addSettings(
            new NumberSetting<>("DiffRatio", "Require enemy damage to be at least this multiple of self damage.", 1.4)
                    .min(1.0).max(5.0).step(0.1));

    private final BooleanSetting pauseEat = addSettings(
            new BooleanSetting("PauseEat", "Pause while using items.", true));

    private final NumberSetting<Double> placeDelay = addSettings(
            new NumberSetting<>("PlaceDelay", "Minimum seconds between obsidian or sponge placements.", 0.25)
                    .min(0.0).max(5.0).step(0.05));

    private final EnumSetting<ReplaceDelayMode> replaceDelay = addSettings(
            new EnumSetting<>("ReplaceDelay", "Re-drain policy when the active base gets resubmerged.", ReplaceDelayMode.PlaceDelay));

    private final BooleanSetting spongeMode = addSettings(
            new BooleanSetting("Sponge", "If no dry base is possible, place obsidian plus sponge to clear water.", true));

    // ─── Render ──────────────────────────────────────────────────

    private final SettingGroup renderGroup = addSettings(
            new SettingGroup("Render", "Render placed bases using the global placement colors.").toggleable().defaultValue(true));

    private final EnumSetting<RenderShape> shapeMode = renderGroup.addSettings(
            new EnumSetting<>("ShapeMode", "How placement indicators are rendered.", RenderShape.BOTH));

    // ─── State ───────────────────────────────────────────────────

    private BlockPos activeBase;
    private BlockPos currentBase;
    private Player target;
    private final List<PlacedBlock> placedBlocks = new CopyOnWriteArrayList<>();
    private long lastPlaceMs;

    public BasePlace() {
        super("BasePlace", "Places obsidian bases for high-damage crystal placements.", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        reset();
    }

    @Override
    protected void onDisable() {
        reset();
    }

    private void reset() {
        activeBase = null;
        currentBase = null;
        target = null;
        placedBlocks.clear();
        lastPlaceMs = 0L;
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.level == null || mc.player == null) return;
        if (pauseEat.get() && mc.player.isUsingItem()) return;

        if (isBadTarget(target)) {
            target = getClosestPlayer(enemyRange.get());
        }

        if (target == null) {
            activeBase = null;
            currentBase = null;
            return;
        }

        Candidate bestDry = findBestCrystalBase(target);

        if (activeBase != null) {
            boolean stillGood = isBaseStillGood(activeBase, target);
            currentBase = activeBase;

            if (stillGood) {
                if (bestDry != null) {
                    double currentDamage = estimateDamage(target, crystalExplosionPos(activeBase), assumeBestArmor.get());
                    if (bestDry.damage >= currentDamage * UPGRADE_MULTIPLIER) {
                        tryPlaceNewBase(bestDry.pos, target);
                    }
                }
                return;
            }

            if (spongeMode.get()
                    && wouldBeValidIgnoringWater(activeBase, target)
                    && placeAboveSpongeAwayFromEnemy(activeBase, target)) {
                return;
            }

            activeBase = null;
            currentBase = null;
        }

        Candidate existing = findBestExistingObsidianBase(target);
        if (existing != null) {
            if (isBaseStillGood(existing.pos, target)) {
                activeBase = existing.pos;
                currentBase = existing.pos;
                return;
            }

            if (spongeMode.get()
                    && wouldBeValidIgnoringWater(existing.pos, target)
                    && placeAboveSpongeAwayFromEnemy(existing.pos, target)) {
                activeBase = existing.pos;
                currentBase = existing.pos;
                return;
            }
        }

        if (bestDry != null) {
            tryPlaceNewBase(bestDry.pos, target);
        } else if (spongeMode.get() && target.isInWater()) {
            WaterCandidate wet = findBestWaterBaseCandidate(target);
            if (wet != null) {
                tryPlaceWaterBase(wet.base, wet.spongeAbove, target);
            }
        }
    }

    // ─── Placement actions ───────────────────────────────────────

    private boolean placeCooldownReady() {
        long now = System.currentTimeMillis();
        double needMs = Math.max(0.0, placeDelay.get()) * 1000.0;
        return now - lastPlaceMs >= needMs;
    }

    private void tryPlaceNewBase(BlockPos base, Player target) {
        if (mc.player == null || mc.level == null) return;
        if (!placeCooldownReady()) return;
        if (!InventoryUtil.findInHotbar(Items.OBSIDIAN).found()) return;
        if (!passesRatio(base, target)) return;
        if (!isReplaceableOrInstaClearable(base)) return;

        if (!tryPlaceBlock(base, Items.OBSIDIAN)) return;

        long now = System.currentTimeMillis();
        placedBlocks.add(new PlacedBlock(base.immutable(), now));
        activeBase = base.immutable();
        currentBase = base.immutable();
        lastPlaceMs = now;
    }

    private void tryPlaceWaterBase(BlockPos base, BlockPos spongeAbove, Player target) {
        if (mc.player == null || mc.level == null) return;
        if (!placeCooldownReady()) return;
        if (!InventoryUtil.findInHotbar(Items.OBSIDIAN).found() || !hasSpongeInHotbar()) return;
        if (!passesRatio(base, target)) return;
        if (!isReplaceableOrWaterOrInstaClearable(base)) return;

        if (!tryPlaceBlock(base, Items.OBSIDIAN)) return;

        long now = System.currentTimeMillis();
        placedBlocks.add(new PlacedBlock(base.immutable(), now));

        if (isReplaceableOrWaterOrInstaClearable(spongeAbove) && tryPlaceBlock(spongeAbove, Items.SPONGE)) {
            placedBlocks.add(new PlacedBlock(spongeAbove.immutable(), System.currentTimeMillis()));
        }

        activeBase = base.immutable();
        currentBase = base.immutable();
        lastPlaceMs = System.currentTimeMillis();
    }

    private boolean placeAboveSpongeAwayFromEnemy(BlockPos base, Player target) {
        if (mc.player == null || mc.level == null) return false;
        if (replaceDelay.get() == ReplaceDelayMode.PlaceDelay && !placeCooldownReady()) return false;
        if (!hasSpongeInHotbar()) return false;
        if (!passesRatio(base, target)) return false;

        BlockPos spongePos = pickAboveSpongeAwayFromEnemy(base, target);
        if (spongePos == null || !isReplaceableOrWaterOrInstaClearable(spongePos)) return false;

        if (!tryPlaceBlock(spongePos, Items.SPONGE)) return false;

        placedBlocks.add(new PlacedBlock(spongePos.immutable(), System.currentTimeMillis()));
        if (replaceDelay.get() == ReplaceDelayMode.PlaceDelay) {
            lastPlaceMs = System.currentTimeMillis();
        }
        return true;
    }

    private boolean tryPlaceBlock(BlockPos pos, Item item) {
        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (!bpm.beginPlacement(List.of(pos), item)) return false;
        try {
            return bpm.placeBlock(item, pos);
        } finally {
            bpm.endPlacement();
        }
    }

    // ─── Base evaluation ─────────────────────────────────────────

    private boolean isBaseStillGood(BlockPos base, Player target) {
        if (!isCrystalBaseBlock(base)) return false;
        if (!withinCrystalBreakRange(base)) return false;
        if (!isCrystalSpotValidOrOccupied(base.above())) return false;

        double enemy = estimateDamage(target, crystalExplosionPos(base), assumeBestArmor.get());
        if (enemy < minDamage.get()) return false;

        double self = estimateDamage(mc.player, crystalExplosionPos(base), false);
        return enemy >= diffRatio.get() * (self + 0.01);
    }

    private boolean wouldBeValidIgnoringWater(BlockPos base, Player target) {
        if (!isCrystalBaseBlock(base)) return false;
        if (!withinCrystalBreakRange(base)) return false;

        BlockPos crystalPos = base.above();
        boolean waterInColumn = isAirOrWater(crystalPos)
                && isAirOrWater(crystalPos.above())
                && (isWater(crystalPos) || isWater(crystalPos.above()));
        if (!waterInColumn) return false;
        if (!isCrystalSpotEntityClear(crystalPos)) return false;

        double enemy = estimateDamage(target, crystalExplosionPos(base), assumeBestArmor.get());
        if (enemy < minDamage.get()) return false;

        double self = estimateDamage(mc.player, crystalExplosionPos(base), false);
        return enemy >= diffRatio.get() * (self + 0.01);
    }

    private boolean passesRatio(BlockPos base, Player target) {
        Vec3 explosion = crystalExplosionPos(base);
        double enemy = estimateDamage(target, explosion, assumeBestArmor.get());
        if (enemy < minDamage.get()) return false;

        double self = estimateDamage(mc.player, explosion, false);
        return enemy >= diffRatio.get() * (self + 0.01);
    }

    // ─── Candidate search ────────────────────────────────────────

    @Nullable
    private Candidate findBestExistingObsidianBase(Player target) {
        int r = scanRadius();
        BlockPos center = BlockPos.containing(mc.player.getEyePosition());
        int targetFeetY = target.blockPosition().getY();

        double bestDamage = 0.0;
        BlockPos best = null;

        for (BlockPos crystalPos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
            BlockPos base = crystalPos.below();

            if (base.getY() >= targetFeetY) continue;
            if (!isCrystalBaseBlock(base)) continue;
            if (!withinCrystalBreakRange(base)) continue;

            boolean usableNow = isCrystalSpotValidOrOccupied(crystalPos);
            boolean submerged = isAirOrWater(crystalPos) && isAirOrWater(crystalPos.above())
                    && (isWater(crystalPos) || isWater(crystalPos.above()))
                    && isCrystalSpotEntityClear(crystalPos);
            if (!usableNow && !submerged) continue;

            double damage = candidateDamage(base, target);
            if (damage <= bestDamage) continue;

            bestDamage = damage;
            best = base.immutable();
        }

        return best == null ? null : new Candidate(best, bestDamage);
    }

    @Nullable
    private Candidate findBestCrystalBase(Player target) {
        int r = scanRadius();
        BlockPos center = BlockPos.containing(mc.player.getEyePosition());
        int targetFeetY = target.blockPosition().getY();

        double bestDamage = 0.0;
        BlockPos best = null;

        for (BlockPos crystalPos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
            BlockPos base = crystalPos.below();

            if (base.getY() >= targetFeetY) continue;
            if (!withinPlaceRange(base)) continue;
            if (!withinCrystalBreakRange(base)) continue;
            if (!isCrystalSpotClear(crystalPos)) continue;
            if (!isValidPlacementCandidate(base)) continue;

            double damage = candidateDamage(base, target);
            if (damage <= bestDamage) continue;

            bestDamage = damage;
            best = base.immutable();
        }

        return best == null ? null : new Candidate(best, bestDamage);
    }

    @Nullable
    private WaterCandidate findBestWaterBaseCandidate(Player target) {
        int r = scanRadius();
        BlockPos center = BlockPos.containing(mc.player.getEyePosition());
        int targetFeetY = target.blockPosition().getY();

        double bestDamage = 0.0;
        BlockPos bestBase = null;
        BlockPos bestSponge = null;

        for (BlockPos crystalPos : BlockPos.betweenClosed(center.offset(-r, -r, -r), center.offset(r, r, r))) {
            BlockPos base = crystalPos.below();

            if (base.getY() >= targetFeetY) continue;
            if (!withinPlaceRange(base)) continue;
            if (!withinCrystalBreakRange(base)) continue;
            if (!isAirOrWater(crystalPos) || !isAirOrWater(crystalPos.above())) continue;
            if (!isCrystalSpotEntityClear(crystalPos)) continue;
            if (!isReplaceableOrWaterOrInstaClearable(base)) continue;
            if (!BlockPlacementManager.get().checkPlacement(Items.OBSIDIAN, base)) continue;

            BlockPos spongeAbove = pickAboveSpongeAwayFromEnemy(base, target);
            if (spongeAbove == null) continue;

            double damage = candidateDamage(base, target);
            if (damage <= bestDamage) continue;

            bestDamage = damage;
            bestBase = base.immutable();
            bestSponge = spongeAbove.immutable();
        }

        return bestBase == null ? null : new WaterCandidate(bestBase, bestSponge, bestDamage);
    }

    private double candidateDamage(BlockPos base, Player target) {
        Vec3 explosion = crystalExplosionPos(base);
        double enemy = estimateDamage(target, explosion, assumeBestArmor.get());
        if (enemy < minDamage.get()) return 0.0;

        double self = estimateDamage(mc.player, explosion, false);
        if (enemy < diffRatio.get() * (self + 0.01)) return 0.0;

        return enemy;
    }

    @Nullable
    private BlockPos pickAboveSpongeAwayFromEnemy(BlockPos base, Player target) {
        Vec3 enemy = target.position();
        BlockPos[] candidates = {
                base.north().above(),
                base.south().above(),
                base.east().above(),
                base.west().above()
        };

        BlockPos best = null;
        double bestDist = -1.0;

        for (BlockPos pos : candidates) {
            if (!withinPlaceRange(pos)) continue;
            if (!isReplaceableOrWaterOrInstaClearable(pos)) continue;
            if (!BlockPlacementManager.get().checkPlacement(Items.SPONGE, pos)) continue;

            double dist = enemy.distanceToSqr(Vec3.atCenterOf(pos));
            if (dist > bestDist) {
                bestDist = dist;
                best = pos.immutable();
            }
        }

        return best;
    }

    // ─── Rendering ───────────────────────────────────────────────

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get()) return;

        Colors colors = Colors.get();
        if (colors == null) return;

        long now = System.currentTimeMillis();
        double fadeMs = Math.max(0.0, colors.placementFadeTime.get() * 1000.0);
        if (fadeMs <= 0.0) {
            placedBlocks.clear();
            return;
        }

        placedBlocks.removeIf(block -> now - block.time > fadeMs);

        int fillColor = colors.placementFillColor.toARGB();
        int lineColor = colors.placementLineColor.toARGB();
        int fillAlpha = alpha(fillColor);
        int lineAlpha = alpha(lineColor);
        float lineWidth = colors.placementLineWidth.get();
        RenderShape shape = shapeMode.get();

        for (PlacedBlock block : placedBlocks) {
            double elapsed = now - block.time;
            double fade = Mth.clamp(1.0 - elapsed / fadeMs, 0.0, 1.0);
            int fadedFill = RenderUtils.withAlpha(fillColor, (int) Math.round(fillAlpha * fade));
            int fadedLine = RenderUtils.withAlpha(lineColor, (int) Math.round(lineAlpha * fade));
            drawBlock(block.pos, fadedFill, fadedLine, shape, lineWidth);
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

    // ─── Utility ─────────────────────────────────────────────────

    private double estimateDamage(Player target, Vec3 explosion, boolean assumeArmor) {
        if (target == null) return 0.0;
        return DamageUtil.crystalDamage(target, target.position(), target.getBoundingBox(),
                explosion, DamageUtil.BLOCK_CHECK, assumeArmor);
    }

    private boolean isCrystalSpotValidOrOccupied(BlockPos crystalPos) {
        return isCrystalSpotClear(crystalPos) || hasCrystalAt(crystalPos);
    }

    private boolean hasCrystalAt(BlockPos crystalPos) {
        AABB box = crystalEntityBox(crystalPos);
        for (Entity entity : mc.level.getEntities(null, box)) {
            if (entity instanceof EndCrystal) return true;
        }
        return false;
    }

    private boolean withinCrystalBreakRange(BlockPos base) {
        Vec3 eye = mc.player.getEyePosition();
        AABB box = crystalEntityBox(base.above());
        return eye.distanceToSqr(clampClosestPoint(eye, box)) <= breakRange.get() * breakRange.get();
    }

    private boolean withinPlaceRange(BlockPos pos) {
        Vec3 eye = mc.player.getEyePosition();
        AABB box = new AABB(pos);
        return eye.distanceToSqr(clampClosestPoint(eye, box)) <= placeRange.get() * placeRange.get();
    }

    private boolean isWater(BlockPos pos) {
        return mc.level.getFluidState(pos).is(FluidTags.WATER);
    }

    private boolean isAirOrWater(BlockPos pos) {
        return mc.level.getBlockState(pos).isAir() || isWater(pos);
    }

    private boolean isReplaceableOrInstaClearable(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return state.canBeReplaced() || BlockPlacementManager.isInstaBreakAndShouldClear(state, pos);
    }

    private boolean isReplaceableOrWaterOrInstaClearable(BlockPos pos) {
        return isReplaceableOrInstaClearable(pos) || isWater(pos);
    }

    private boolean isValidPlacementCandidate(BlockPos base) {
        return isReplaceableOrInstaClearable(base)
                && mc.level.getBlockState(base.above()).isAir()
                && mc.level.getBlockState(base.above(2)).isAir()
                && BlockPlacementManager.get().checkPlacement(Items.OBSIDIAN, base);
    }

    private boolean isCrystalSpotClear(BlockPos crystalPos) {
        if (!mc.level.getBlockState(crystalPos).isAir()) return false;
        if (!mc.level.getBlockState(crystalPos.above()).isAir()) return false;
        return isCrystalSpotEntityClear(crystalPos);
    }

    private boolean isCrystalSpotEntityClear(BlockPos crystalPos) {
        return mc.level.getEntities(null, crystalEntityBox(crystalPos)).isEmpty();
    }

    private boolean isCrystalBaseBlock(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK);
    }

    private boolean hasSpongeInHotbar() {
        return InventoryUtil.findInHotbar(Items.SPONGE).found();
    }

    @Nullable
    private Player getClosestPlayer(double maxRange) {
        if (mc.level == null || mc.player == null) return null;

        Player best = null;
        double bestDistSq = Double.MAX_VALUE;
        double maxSq = maxRange * maxRange;

        for (Player player : mc.level.players()) {
            if (!isValidTarget(player, maxSq)) continue;

            double distSq = mc.player.distanceToSqr(player);
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = player;
            }
        }

        return best;
    }

    private boolean isBadTarget(@Nullable Player player) {
        return !isValidTarget(player, enemyRange.get() * enemyRange.get());
    }

    private boolean isValidTarget(@Nullable Player player, double maxRangeSq) {
        if (mc.player == null || mc.level == null || player == null) return false;
        if (player == mc.player) return false;
        if (player.isDeadOrDying() || player.getHealth() <= 0) return false;
        if (player.isSpectator()) return false;
        if (mc.player.distanceToSqr(player) > maxRangeSq) return false;
        if (!RelationsConfig.get().shouldAttack(player)) return false;

        GameType gameMode = getPlayerGameMode(player);
        return gameMode == null || gameMode == GameType.SURVIVAL;
    }

    @Nullable
    private GameType getPlayerGameMode(Player player) {
        if (mc.getConnection() == null) return null;
        PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
        return info != null ? info.getGameMode() : null;
    }

    private int scanRadius() {
        return Mth.ceil(Math.max(placeRange.get(), breakRange.get())) + 1;
    }

    private Vec3 crystalExplosionPos(BlockPos base) {
        return new Vec3(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5);
    }

    private AABB crystalEntityBox(BlockPos crystalPos) {
        return new AABB(
                crystalPos.getX(), crystalPos.getY(), crystalPos.getZ(),
                crystalPos.getX() + 1.0, crystalPos.getY() + 2.0, crystalPos.getZ() + 1.0);
    }

    private static Vec3 clampClosestPoint(Vec3 point, AABB box) {
        return new Vec3(
                Mth.clamp(point.x, box.minX, box.maxX),
                Mth.clamp(point.y, box.minY, box.maxY),
                Mth.clamp(point.z, box.minZ, box.maxZ));
    }

    private static int alpha(int argb) {
        return (argb >>> 24) & 0xFF;
    }

    // ─── Inner types ─────────────────────────────────────────────

    public enum ReplaceDelayMode {
        PlaceDelay,
        Automatic
    }

    public enum RenderShape {
        BOTH,
        LINES,
        SIDES
    }

    private record Candidate(BlockPos pos, double damage) {}

    private record WaterCandidate(BlockPos base, BlockPos spongeAbove, double damage) {}

    private record PlacedBlock(BlockPos pos, long time) {}
}
