package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.util.DamageUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.RotationUtils;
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
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * PistonCrystal — places a piston + crystal + redstone source to push
 * an end crystal into an enemy player and detonates it.
 *
 * Sequence per cycle:
 * 1) Find target
 * 2) Find valid piston setup (piston pos, crystal base pos, redstone pos)
 * 3) Place piston facing the push direction
 * 4) Place crystal on obsidian/bedrock base in front of piston
 * 5) Power piston with redstone torch behind it
 * 6) Detect pushed crystal and attack it
 */
public class PistonCrystal extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "piston_crystal";

    private static PistonCrystal INSTANCE;
    public static PistonCrystal get() { return INSTANCE; }

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Double> targetRange = addSettings(
            new NumberSetting<>("TargetRange", "Maximum range to search for targets.", 10.0)
                    .min(1.0).max(15.0).step(0.5));

    private final NumberSetting<Double> placeRange = addSettings(
            new NumberSetting<>("PlaceRange", "Maximum block placement range.", 4.5)
                    .min(1.0).max(6.0).step(0.1));

    private final NumberSetting<Double> minDamage = addSettings(
            new NumberSetting<>("MinDamage", "Minimum crystal damage to target required.", 6.0)
                    .min(0.0).max(36.0).step(0.5));

    private final NumberSetting<Double> maxSelfDamage = addSettings(
            new NumberSetting<>("MaxSelfDamage", "Maximum self damage allowed.", 8.0)
                    .min(0.0).max(36.0).step(0.5));

    private final NumberSetting<Double> placeDelay = addSettings(
            new NumberSetting<>("PlaceDelay", "Delay between setup attempts (seconds).", 0.5)
                    .min(0.0).max(5.0).step(0.05));

    private final NumberSetting<Double> breakDelay = addSettings(
            new NumberSetting<>("BreakDelay", "Delay before attacking the pushed crystal (seconds).", 0.1)
                    .min(0.0).max(2.0).step(0.05));

    private final BooleanSetting antiSuicide = addSettings(
            new BooleanSetting("AntiSuicide", "Don't place if crystal would kill you.", true));

    private final BooleanSetting pauseEat = addSettings(
            new BooleanSetting("PauseEat", "Pause while eating/using items.", true));

    private final BooleanSetting swing = addSettings(
            new BooleanSetting("Swing", "Show swing animation when attacking crystal.", true));

    private final EnumSetting<PistonType> pistonType = addSettings(
            new EnumSetting<>("PistonType", "Which piston type to use.", PistonType.BOTH));

    // ─── Render ──────────────────────────────────────────────────

    private final SettingGroup renderGroup = addSettings(
            new SettingGroup("Render", "Render placement indicators.").toggleable().defaultValue(true));

    // ─── State ───────────────────────────────────────────────────

    private Player target;
    private Setup activeSetup;
    private Phase phase = Phase.IDLE;
    private long lastPlaceMs;
    private long phaseStartMs;
    private EndCrystal trackedCrystal;

    // ─── Enums ───────────────────────────────────────────────────

    private enum PistonType { NORMAL, STICKY, BOTH }

    private enum Phase {
        IDLE,
        PLACE_PISTON,
        PLACE_CRYSTAL,
        PLACE_REDSTONE,
        WAIT_PUSH,
        BREAK_CRYSTAL
    }

    private record Setup(
            BlockPos pistonPos,
            Direction pistonFacing,
            BlockPos crystalBase,
            BlockPos crystalPos,
            BlockPos redstonePos,
            Vec3 explosionPos
    ) {}

    // ─── Constructor ─────────────────────────────────────────────

    public PistonCrystal() {
        super("PistonCrystal", "Pushes end crystals into players using pistons.", Category.COMBAT);
        INSTANCE = this;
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
        target = null;
        activeSetup = null;
        phase = Phase.IDLE;
        lastPlaceMs = 0;
        phaseStartMs = 0;
        trackedCrystal = null;
        RotationManager.get().release(ROTATION_ID);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Tick
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.level == null || mc.player == null) return;
        if (pauseEat.get() && mc.player.isUsingItem()) return;

        switch (phase) {
            case IDLE -> tickIdle();
            case PLACE_PISTON -> tickPlacePiston();
            case PLACE_CRYSTAL -> tickPlaceCrystal();
            case PLACE_REDSTONE -> tickPlaceRedstone();
            case WAIT_PUSH -> tickWaitPush();
            case BREAK_CRYSTAL -> tickBreakCrystal();
        }
    }

    // ─── Phase: IDLE ─────────────────────────────────────────────

    private void tickIdle() {
        if (!placeCooldownReady()) return;

        target = findTarget();
        if (target == null) return;

        Setup setup = findBestSetup(target);
        if (setup == null) return;

        activeSetup = setup;
        phase = Phase.PLACE_PISTON;
        phaseStartMs = System.currentTimeMillis();
    }

    // ─── Phase: PLACE_PISTON ─────────────────────────────────────

    private void tickPlacePiston() {
        if (target == null || activeSetup == null || isSetupInvalid()) {
            reset();
            return;
        }

        BlockState current = mc.level.getBlockState(activeSetup.pistonPos);
        if (isPiston(current)) {
            RotationManager.get().release(ROTATION_ID);
            phase = Phase.PLACE_CRYSTAL;
            phaseStartMs = System.currentTimeMillis();
            return;
        }

        if (!BlockPlacementManager.canPlaceOver(activeSetup.pistonPos)) {
            reset();
            return;
        }

        var normalResult = InventoryUtil.findInHotbar(Items.PISTON);
        var stickyResult = InventoryUtil.findInHotbar(Items.STICKY_PISTON);

        boolean useNormal = pistonType.get() != PistonType.STICKY && normalResult.found();
        boolean useSticky = pistonType.get() != PistonType.NORMAL && stickyResult.found();

        if (!useNormal && !useSticky) {
            reset();
            return;
        }

        // Rotate to make the piston face the push direction.
        // Piston facing = nearestLookingDirection().getOpposite()
        // So we look toward pushDir.getOpposite() to get piston facing pushDir.
        rotateToPistonFacing(activeSetup.pistonFacing);

        var item = useNormal ? Items.PISTON : Items.STICKY_PISTON;
        if (tryPlaceBlock(activeSetup.pistonPos, item)) {
            RotationManager.get().release(ROTATION_ID);
            phase = Phase.PLACE_CRYSTAL;
            phaseStartMs = System.currentTimeMillis();
        } else {
            reset();
        }
    }

    // ─── Phase: PLACE_CRYSTAL ────────────────────────────────────

    private void tickPlaceCrystal() {
        if (target == null || activeSetup == null || isSetupInvalid()) {
            reset();
            return;
        }

        BlockState baseState = mc.level.getBlockState(activeSetup.crystalBase);
        if (!isCrystalBaseBlock(baseState)) {
            reset();
            return;
        }

        BlockPos crystalPos = activeSetup.crystalPos;
        if (!mc.level.getBlockState(crystalPos).isAir() || !mc.level.getBlockState(crystalPos.above()).isAir()) {
            reset();
            return;
        }

        // Check if crystal already exists at this spot
        AABB crystalBox = new AABB(
                crystalPos.getX(), crystalPos.getY(), crystalPos.getZ(),
                crystalPos.getX() + 1, crystalPos.getY() + 2, crystalPos.getZ() + 1);
        if (!mc.level.getEntitiesOfClass(EndCrystal.class, crystalBox).isEmpty()) {
            phase = Phase.PLACE_REDSTONE;
            phaseStartMs = System.currentTimeMillis();
            return;
        }

        var crystalResult = InventoryUtil.findInHotbar(Items.END_CRYSTAL);
        if (!crystalResult.found()) {
            reset();
            return;
        }

        if (placeCrystalOnBase(activeSetup.crystalBase, crystalResult.slot())) {
            phase = Phase.PLACE_REDSTONE;
            phaseStartMs = System.currentTimeMillis();
        } else {
            reset();
        }
    }

    // ─── Phase: PLACE_REDSTONE ───────────────────────────────────

    private void tickPlaceRedstone() {
        if (target == null || activeSetup == null) {
            reset();
            return;
        }

        BlockState pistonState = mc.level.getBlockState(activeSetup.pistonPos);
        if (!isPiston(pistonState)) {
            reset();
            return;
        }

        // If piston is already extended, skip to wait
        if (pistonState.hasProperty(BlockStateProperties.EXTENDED) && pistonState.getValue(BlockStateProperties.EXTENDED)) {
            phase = Phase.WAIT_PUSH;
            phaseStartMs = System.currentTimeMillis();
            return;
        }

        BlockState redstoneState = mc.level.getBlockState(activeSetup.redstonePos);
        if (isRedstoneSource(redstoneState)) {
            phase = Phase.WAIT_PUSH;
            phaseStartMs = System.currentTimeMillis();
            return;
        }

        if (!BlockPlacementManager.canPlaceOver(activeSetup.redstonePos)) {
            reset();
            return;
        }

        var torchResult = InventoryUtil.findInHotbar(Items.REDSTONE_TORCH);
        var blockResult = InventoryUtil.findInHotbar(Items.REDSTONE_BLOCK);

        if (!torchResult.found() && !blockResult.found()) {
            reset();
            return;
        }

        var item = torchResult.found() ? Items.REDSTONE_TORCH : Items.REDSTONE_BLOCK;
        if (tryPlaceBlock(activeSetup.redstonePos, item)) {
            phase = Phase.WAIT_PUSH;
            phaseStartMs = System.currentTimeMillis();
        } else {
            reset();
        }
    }

    // ─── Phase: WAIT_PUSH ────────────────────────────────────────

    private void tickWaitPush() {
        if (activeSetup == null) {
            reset();
            return;
        }

        // Look for crystal that has been pushed
        BlockPos pushedPos = activeSetup.crystalPos.relative(activeSetup.pistonFacing);
        AABB searchBox = new AABB(pushedPos).inflate(1.0);
        List<EndCrystal> crystals = mc.level.getEntitiesOfClass(EndCrystal.class, searchBox);

        if (!crystals.isEmpty()) {
            trackedCrystal = crystals.getFirst();
            phase = Phase.BREAK_CRYSTAL;
            phaseStartMs = System.currentTimeMillis();
            return;
        }

        // Check if crystal is still at original pos (not yet pushed)
        AABB origBox = new AABB(activeSetup.crystalPos).inflate(0.5);
        List<EndCrystal> origCrystals = mc.level.getEntitiesOfClass(EndCrystal.class, origBox);
        if (!origCrystals.isEmpty()) {
            if (System.currentTimeMillis() - phaseStartMs > 2000) {
                reset();
            }
            return;
        }

        // No crystal found — timeout
        if (System.currentTimeMillis() - phaseStartMs > 1000) {
            reset();
        }
    }

    // ─── Phase: BREAK_CRYSTAL ────────────────────────────────────

    private void tickBreakCrystal() {
        if (trackedCrystal == null || trackedCrystal.isRemoved()) {
            lastPlaceMs = System.currentTimeMillis();
            reset();
            return;
        }

        long elapsed = System.currentTimeMillis() - phaseStartMs;
        if (elapsed < (long)(breakDelay.get() * 1000)) return;

        attackCrystal(trackedCrystal);
        lastPlaceMs = System.currentTimeMillis();
        reset();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Setup calculation
    // ═══════════════════════════════════════════════════════════════

    private Setup findBestSetup(Player target) {
        Vec3 playerEyes = mc.player.getEyePosition();
        BlockPos targetFeet = target.blockPosition();

        Setup bestSetup = null;
        double bestDamage = 0;

        // For each horizontal direction, try piston setups that push crystal toward target
        for (Direction pushDir : Direction.Plane.HORIZONTAL) {
            for (BlockPos crystalBase : getCandidateCrystalBases(targetFeet, pushDir)) {
                BlockPos crystalPos = crystalBase.above();
                BlockPos pistonPos = crystalPos.relative(pushDir.getOpposite());

                BlockPos pushedCrystalPos = crystalPos.relative(pushDir);
                Vec3 explosionPos = Vec3.atBottomCenterOf(pushedCrystalPos).add(0, 1, 0);

                if (playerEyes.distanceToSqr(Vec3.atCenterOf(pistonPos)) > placeRange.get() * placeRange.get()) continue;
                if (playerEyes.distanceToSqr(Vec3.atCenterOf(crystalBase)) > placeRange.get() * placeRange.get()) continue;

                BlockPos redstonePos = findRedstonePos(pistonPos, pushDir);
                if (redstonePos == null) continue;
                if (playerEyes.distanceToSqr(Vec3.atCenterOf(redstonePos)) > placeRange.get() * placeRange.get()) continue;

                if (!canUsePistonPos(pistonPos)) continue;
                if (!canUseCrystalBase(crystalBase, crystalPos)) continue;
                if (!canUseRedstonePos(redstonePos)) continue;

                // Pushed crystal pos must be clear
                if (!mc.level.getBlockState(pushedCrystalPos).isAir()) continue;
                if (!mc.level.getBlockState(pushedCrystalPos.above()).isAir()) continue;

                // Piston pos must not be the same as crystal base
                if (pistonPos.equals(crystalBase)) continue;
                // Redstone pos must not collide with crystal or pushed crystal
                if (redstonePos.equals(crystalPos) || redstonePos.equals(pushedCrystalPos)) continue;

                float enemyDmg = calcCrystalDamage(target, explosionPos);
                if (enemyDmg < minDamage.get()) continue;

                float selfDmg = calcCrystalDamage(mc.player, explosionPos);
                if (selfDmg > maxSelfDamage.get()) continue;
                if (antiSuicide.get() && selfDmg >= mc.player.getHealth() + mc.player.getAbsorptionAmount()) continue;

                if (enemyDmg > bestDamage) {
                    bestDamage = enemyDmg;
                    bestSetup = new Setup(pistonPos, pushDir, crystalBase, crystalPos, redstonePos, explosionPos);
                }
            }
        }

        // Also try vertical push (up)
        Setup verticalSetup = findVerticalSetup(target, playerEyes, targetFeet);
        if (verticalSetup != null) {
            float vDmg = calcCrystalDamage(target, verticalSetup.explosionPos);
            if (vDmg > bestDamage) {
                bestSetup = verticalSetup;
            }
        }

        return bestSetup;
    }

    private Setup findVerticalSetup(Player target, Vec3 playerEyes, BlockPos targetFeet) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos crystalBase = targetFeet.offset(dx, -1, dz);
                BlockPos crystalPos = crystalBase.above();
                BlockPos pistonPos = crystalBase.below();

                if (pistonPos.getY() < mc.level.getMinY()) continue;
                if (playerEyes.distanceToSqr(Vec3.atCenterOf(pistonPos)) > placeRange.get() * placeRange.get()) continue;

                BlockPos pushedCrystalPos = crystalPos.above();
                Vec3 explosionPos = Vec3.atBottomCenterOf(pushedCrystalPos).add(0, 1, 0);

                BlockPos redstonePos = findRedstonePos(pistonPos, Direction.UP);
                if (redstonePos == null) continue;
                if (playerEyes.distanceToSqr(Vec3.atCenterOf(redstonePos)) > placeRange.get() * placeRange.get()) continue;

                if (!canUsePistonPos(pistonPos)) continue;
                if (!canUseCrystalBase(crystalBase, crystalPos)) continue;
                if (!canUseRedstonePos(redstonePos)) continue;
                if (!mc.level.getBlockState(pushedCrystalPos).isAir()) continue;
                if (!mc.level.getBlockState(pushedCrystalPos.above()).isAir()) continue;

                float enemyDmg = calcCrystalDamage(target, explosionPos);
                if (enemyDmg < minDamage.get()) continue;

                float selfDmg = calcCrystalDamage(mc.player, explosionPos);
                if (selfDmg > maxSelfDamage.get()) continue;
                if (antiSuicide.get() && selfDmg >= mc.player.getHealth() + mc.player.getAbsorptionAmount()) continue;

                return new Setup(pistonPos, Direction.UP, crystalBase, crystalPos, redstonePos, explosionPos);
            }
        }
        return null;
    }

    private List<BlockPos> getCandidateCrystalBases(BlockPos targetFeet, Direction pushDir) {
        List<BlockPos> bases = new ArrayList<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -1; dy <= 2; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockPos base = targetFeet.offset(dx, dy, dz);
                    BlockPos pushedPos = base.above().relative(pushDir);
                    double distSq = target.position().distanceToSqr(Vec3.atBottomCenterOf(pushedPos));
                    if (distSq < 12.0) { // pushed crystal should land within ~3.5 blocks of target
                        bases.add(base);
                    }
                }
            }
        }
        return bases;
    }

    private BlockPos findRedstonePos(BlockPos pistonPos, Direction pistonFacing) {
        // Prefer behind the piston
        BlockPos behindPos = pistonPos.relative(pistonFacing.getOpposite());
        if (canUseRedstonePos(behindPos) && !behindPos.equals(pistonPos.relative(pistonFacing))) {
            return behindPos;
        }

        // Try other adjacent faces
        for (Direction dir : Direction.values()) {
            if (dir == pistonFacing) continue;
            BlockPos side = pistonPos.relative(dir);
            if (canUseRedstonePos(side)) return side;
        }
        return null;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Validation helpers
    // ═══════════════════════════════════════════════════════════════

    private boolean canUsePistonPos(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (isPiston(state)) return true;
        return BlockPlacementManager.canPlaceOver(pos);
    }

    private boolean canUseCrystalBase(BlockPos base, BlockPos crystalPos) {
        BlockState baseState = mc.level.getBlockState(base);
        if (!isCrystalBaseBlock(baseState)) return false;
        if (!mc.level.getBlockState(crystalPos).isAir()) return false;
        if (!mc.level.getBlockState(crystalPos.above()).isAir()) return false;

        AABB box = new AABB(crystalPos.getX(), crystalPos.getY(), crystalPos.getZ(),
                crystalPos.getX() + 1, crystalPos.getY() + 2, crystalPos.getZ() + 1);
        return mc.level.getEntitiesOfClass(Entity.class, box, e -> !(e instanceof Player) && e.isAlive()).isEmpty();
    }

    private boolean canUseRedstonePos(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (isRedstoneSource(state)) return true;
        return BlockPlacementManager.canPlaceOver(pos);
    }

    private boolean isPiston(BlockState state) {
        return state.is(Blocks.PISTON) || state.is(Blocks.STICKY_PISTON);
    }

    private boolean isCrystalBaseBlock(BlockState state) {
        return state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK);
    }

    private boolean isRedstoneSource(BlockState state) {
        return state.is(Blocks.REDSTONE_TORCH) || state.is(Blocks.REDSTONE_WALL_TORCH)
                || state.is(Blocks.REDSTONE_BLOCK);
    }

    private boolean isSetupInvalid() {
        if (target == null || target.isRemoved() || target.isDeadOrDying()) return true;
        if (activeSetup == null) return true;
        Vec3 eyes = mc.player.getEyePosition();
        return eyes.distanceToSqr(Vec3.atCenterOf(activeSetup.pistonPos)) > (placeRange.get() + 1) * (placeRange.get() + 1);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Actions
    // ═══════════════════════════════════════════════════════════════

    /**
     * Send a silent rotation so the server thinks we're looking in the direction
     * that makes the piston face {@code pushDir}.
     * Piston facing = nearestLookingDirection().getOpposite(), so we look toward pushDir.getOpposite().
     */
    private void rotateToPistonFacing(Direction pushDir) {
        Direction lookDir = pushDir.getOpposite();
        float yaw = lookDir.toYRot();
        float pitch = switch (lookDir) {
            case UP -> -90f;
            case DOWN -> 90f;
            default -> 0f;
        };
        RotationManager.get().requestSilentRotation(ROTATION_ID, 9, yaw, pitch);
    }

    private boolean tryPlaceBlock(BlockPos pos, net.minecraft.world.item.Item item) {
        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (!bpm.beginPlacement(List.of(pos), item)) return false;
        try {
            return bpm.placeBlock(item, pos);
        } finally {
            bpm.endPlacement();
        }
    }

    private boolean placeCrystalOnBase(BlockPos base, int crystalSlot) {
        if (mc.player == null || mc.getConnection() == null || mc.level == null) return false;

        int currentSlot = mc.player.getInventory().getSelectedSlot();
        boolean needSwap = currentSlot != crystalSlot;

        // Server-side slot spoof: send SetCarriedItem to switch server slot
        if (needSwap) {
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(crystalSlot));
        }

        Vec3 hitVec = Vec3.atCenterOf(base).add(0, 0.5, 0);
        BlockHitResult hitResult = new BlockHitResult(hitVec, Direction.UP, base, false);

        // Use proper prediction sequence
        var handler = mc.level.getBlockStatePredictionHandler();
        int seq = handler.startPredicting().currentSequence();
        handler.close();
        mc.getConnection().send(new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hitResult, seq));

        if (swing.get()) {
            mc.getConnection().send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
        }

        // Swap back server-side
        if (needSwap) {
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(currentSlot));
        }

        return true;
    }

    private void attackCrystal(EndCrystal crystal) {
        if (mc.player == null || mc.getConnection() == null) return;

        mc.getConnection().send(ServerboundInteractPacket.createAttackPacket(crystal, mc.player.isShiftKeyDown()));
        if (swing.get()) {
            mc.getConnection().send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Damage calculation
    // ═══════════════════════════════════════════════════════════════

    private float calcCrystalDamage(Player target, Vec3 explosionPos) {
        return DamageUtil.crystalDamage(
                target,
                target.position(),
                target.getBoundingBox(),
                explosionPos,
                DamageUtil.BLOCK_CHECK,
                false
        );
    }

    // ═══════════════════════════════════════════════════════════════
    //  Target finding
    // ═══════════════════════════════════════════════════════════════

    private Player findTarget() {
        if (mc.level == null || mc.player == null) return null;
        double rangeSq = targetRange.get() * targetRange.get();
        Player best = null;
        double bestDist = Double.MAX_VALUE;

        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            if (player.isDeadOrDying() || player.isRemoved()) continue;
            if (!RelationsConfig.get().shouldAttack(player)) continue;

            PlayerInfo info = mc.getConnection().getPlayerInfo(player.getUUID());
            if (info != null && info.getGameMode() == GameType.CREATIVE) continue;
            if (info != null && info.getGameMode() == GameType.SPECTATOR) continue;

            double dist = mc.player.distanceToSqr(player);
            if (dist > rangeSq) continue;
            if (dist < bestDist) {
                bestDist = dist;
                best = player;
            }
        }
        return best;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Utilities
    // ═══════════════════════════════════════════════════════════════

    private boolean placeCooldownReady() {
        return System.currentTimeMillis() - lastPlaceMs >= (long)(placeDelay.get() * 1000);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Render
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get() || activeSetup == null) return;

        Colors colors = Colors.get();
        if (colors == null) return;

        int fillColor = colors.placementFillColor.toARGB();
        int lineColor = colors.placementLineColor.toARGB();
        float lineWidth = colors.placementLineWidth.get();

        // Piston pos — placement color
        AABB pistonBox = new AABB(activeSetup.pistonPos);
        RenderUtils.drawBoxFill(pistonBox, fillColor);
        RenderUtils.drawBoxOutline(pistonBox, lineColor, lineWidth);

        // Crystal pos — green
        AABB crystalBox = new AABB(activeSetup.crystalPos);
        RenderUtils.drawBoxFill(crystalBox, 0x3000FF00);
        RenderUtils.drawBoxOutline(crystalBox, 0x6000FF00, lineWidth);

        // Redstone pos — red
        AABB redstoneBox = new AABB(activeSetup.redstonePos);
        RenderUtils.drawBoxFill(redstoneBox, 0x30FF0000);
        RenderUtils.drawBoxOutline(redstoneBox, 0x60FF0000, lineWidth);
    }
}
