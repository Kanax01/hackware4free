package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Velocity — prevents the player from being moved by external forces.
 */
public class Velocity extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static Velocity INSTANCE;
    public static Velocity get() { return INSTANCE; }

    public enum VelocityMode { Cancel, Good, Grim, GrimV3, NCP }

    public final EnumSetting<VelocityMode> mode = addSettings(new EnumSetting<>("Mode", "How to handle knockback cancellation.", VelocityMode.Grim));

    private final SettingGroup knockback = addSettings(new SettingGroup("Knockback", "Cancel server knockback velocity.").toggleable().defaultValue(true));
    private final NumberSetting<Integer> horizontal = knockback.addSettings(new NumberSetting<>("Horizontal", "Horizontal knockback multiplier. 0% = full cancel.", 0).min(0).max(100).step(5));
    private final NumberSetting<Integer> vertical = knockback.addSettings(new NumberSetting<>("Vertical", "Vertical knockback multiplier. 0% = full cancel.", 0).min(0).max(100).step(5));
    private final BooleanSetting explosions = knockback.addSettings(new BooleanSetting("Explosions", "Cancel explosion knockback.", true));
    private final BooleanSetting livingEntityKnockback = knockback.addSettings(new BooleanSetting("Melee", "Prevent knockback from melee attacks.", true));
    private final BooleanSetting knockbackPhaseOnly = knockback.addSettings(new BooleanSetting("Phase Only", "Only cancel knockback when phased inside a block.", true));
    /** Good-mode only: skip cancel when phased but airborne (jumping inside a wall). */
    private final BooleanSetting knockbackPhaseInAir = knockback.addSettings(new BooleanSetting("Phase In Air", "(Good) Don't modify knockback while phased and airborne.", true));
    /** Good-mode only: drop the packet outright when phased rather than scaling it. */
    private final BooleanSetting cancelPhasedKnockback = knockback.addSettings(new BooleanSetting("Phase Cancel Packet", "(Good) Fully cancel knockback packets while phased \u2014 avoids residual rubber-bands.", true));

    private final SettingGroup push = addSettings(new SettingGroup("Push", "Cancel velocity from being pushed by entities, blocks, or liquids.").toggleable().defaultValue(true));
    private final BooleanSetting blockPush = push.addSettings(new BooleanSetting("Blocks", "Prevent being pushed out of blocks.", true));
    private final BooleanSetting entityPush = push.addSettings(new BooleanSetting("Entities", "Prevent entities from pushing you.", true));
    private final SettingGroup liquids = push.addSettings(new SettingGroup("Liquids", "Prevent being pushed by flowing liquids.").toggleable().defaultValue(true));
    private final BooleanSetting sinking = liquids.addSettings(new BooleanSetting("Sinking", "Prevent sinking in liquids.", false));

    private final BooleanSetting pulling = addSettings(new BooleanSetting("Pulling", "Prevent being pulled by fishing rods.", false));

    /** NCP mode: pending velocity cancel confirmation to send next tick. */
    private boolean ncpPending;

    /** Grim mode: timestamp of the last knockback cancel, for 100ms cooldown. */
    private long lastGrimCancelTime;

    /** Cooldown (ms) between Grim knockback cancels to avoid flagging. */
    private static final long GRIM_COOLDOWN_MS = 100;

    public Velocity() {
        super("Velocity", "Prevents you from being moved by external forces", Category.MOVEMENT);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        ncpPending = false;
        lastGrimCancelTime = 0;
    }

    /** Called by the mixin when a knockback/explosion packet is cancelled in NCP mode. */
    public void flagNcpPending() {
        ncpPending = true;
    }

    /** Whether the Grim mode cooldown has elapsed (>=100ms since last cancel). */
    public boolean isGrimCooldownReady() {
        return System.currentTimeMillis() - lastGrimCancelTime >= GRIM_COOLDOWN_MS;
    }

    /** Mark that a Grim-mode cancel just happened. */
    public void stampGrimCancel() {
        lastGrimCancelTime = System.currentTimeMillis();
    }

    /**
     * Called by the mixin when a {@link net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket}
     * arrives targeting the local player. In GrimV3 mode, sends a sprint toggle to desync Grim's velocity tracker.
     */
    public void onHurtAnimation() {
        if (mode.get() != VelocityMode.GrimV3) return;
        if (!isPlayerPhased()) return;

        LocalPlayer player = mc.player;
        if (player == null || mc.getConnection() == null) return;

        // Send sprint toggle — Grim recalculates expected knockback on sprint state changes,
        // creating a desync that lets us avoid the velocity check.
        mc.getConnection().send(new ServerboundPlayerInputPacket(
                new Input(false, false, false, false, false, false, false)));
        mc.getConnection().send(new ServerboundPlayerInputPacket(
                new Input(false, false, false, false, false, false, true)));
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null) return;

        // NCP mode: send position + digging packet to confirm velocity cancel
        if (ncpPending && mode.get() == VelocityMode.NCP) {
            if (mc.getConnection() != null) {
                RotationManager rm = RotationManager.get();
                mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                        player.getX(), player.getY(), player.getZ(),
                    rm.getServerYaw(), rm.getServerPitch(),
                        player.onGround(), player.horizontalCollision));
                mc.getConnection().send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                        player.isCrouching() ? player.blockPosition() : player.blockPosition().above(),
                        Direction.DOWN));
            }
            ncpPending = false;
        }

        // Good mode: continuously zero residual motion while phased — donor parity.
        // Without this, brief sub-tick velocities still seep in and produce micro
        // rubber-bands even though the knockback packet itself was cancelled.
        if (mode.get() == VelocityMode.Good
                && knockback.get()
                && knockbackPhaseOnly.get()
                && cancelPhasedKnockback.get()
                && isPlayerPhased()) {
            player.setDeltaMovement(0.0, 0.0, 0.0);
        }

        // Sinking prevention (skip in bubble columns so they still push us)
        if (!sinking.get()) return;
        if (mc.options.keyJump.isDown() || mc.options.keyShift.isDown()) return;

        if ((player.isInWater() || player.isInLava()) && player.getDeltaMovement().y < 0) {
            BlockPos feetPos = player.blockPosition();
            if (mc.level.getBlockState(feetPos).is(Blocks.BUBBLE_COLUMN)
                    || mc.level.getBlockState(feetPos.below()).is(Blocks.BUBBLE_COLUMN)) return;
            player.setDeltaMovement(player.getDeltaMovement().multiply(1, 0, 1));
        }
    }

    /** Whether knockback velocity packets should be cancelled right now. */
    public boolean shouldCancelKnockback() {
        if (!knockback.get()) return false;
        if (knockbackPhaseOnly.get()) return isPlayerPhased();
        return true;
    }

    /** Public knockback group toggle (used by mixin to enter the Good-mode branch even when not phased). */
    public boolean isKnockbackEnabled() { return knockback.get(); }

    /** Whether knockback handling is gated to only run while the player is phased. */
    public boolean isKnockbackPhaseOnly() { return knockbackPhaseOnly.get(); }

    /** Good-mode: whether to skip cancel when phased but airborne. */
    public boolean isKnockbackPhaseInAir() { return knockbackPhaseInAir.get(); }

    /** Good-mode: whether to drop the packet entirely while phased instead of scaling. */
    public boolean isCancelPhasedKnockback() { return cancelPhasedKnockback.get(); }

    /** Whether explosion knockback should be cancelled. */
    public boolean shouldCancelExplosions() {
        return explosions.get() && shouldCancelKnockback();
    }

    /** Whether entity collision push should be cancelled. */
    public boolean shouldCancelEntityPush() {
        return entityPush.get() && push.get();
    }

    /** Whether block push-out should be cancelled. */
    public boolean shouldCancelBlockPush() {
        return blockPush.get() && push.get();
    }

    /** Whether liquid flow push should be cancelled. */
    public boolean shouldCancelLiquids() {
        return liquids.get() && push.get();
    }

    /** Whether melee LivingEntity.knockback should be cancelled. */
    public boolean shouldCancelLivingEntityKnockback() {
        return livingEntityKnockback.get() && shouldCancelKnockback();
    }

    /** Whether fishing rod pull should be cancelled. */
    public boolean shouldCancelPulling() {
        return pulling.get();
    }

    /**
     * Returns {@code true} if the local player's bounding box <em>actually</em>
     * intersects a solid block's collision shape — i.e. is "phased" inside it.
     *
     * <p>Earlier versions flagged phased whenever any nearby block grid cell
     * had a non-empty collision shape. That false-positives on partial-shape
     * blocks (trapdoors, fence gates, slabs, stairs, carpets) that touch the
     * player's expanded bbox without actually intersecting it, and on bubble
     * columns surrounded by full-block walls where Good-mode would then zero
     * the column's upward push every tick. Using {@link Shapes#joinIsNotEmpty}
     * against the shape moved to the block position checks real intersection.
     */
    public boolean isPlayerPhased() {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return false;

        // Expand horizontally and upward only — not downward, so standing on
        // the ground doesn't count as "phased" (the block under your feet).
        AABB raw = player.getBoundingBox();
        AABB box = new AABB(raw.minX + 0.001, raw.minY + 0.001, raw.minZ + 0.001,
                            raw.maxX - 0.001, raw.maxY - 0.001, raw.maxZ - 0.001);
        VoxelShape playerShape = Shapes.create(box);

        int minX = (int) Math.floor(box.minX);
        int minY = (int) Math.floor(box.minY);
        int minZ = (int) Math.floor(box.minZ);
        int maxX = (int) Math.floor(box.maxX);
        int maxY = (int) Math.floor(box.maxY);
        int maxZ = (int) Math.floor(box.maxZ);

        for (int bx = minX; bx <= maxX; bx++) {
            for (int by = minY; by <= maxY; by++) {
                for (int bz = minZ; bz <= maxZ; bz++) {
                    BlockPos bp = new BlockPos(bx, by, bz);
                    BlockState state = level.getBlockState(bp);
                    if (state.isAir()) continue;
                    VoxelShape shape = state.getCollisionShape(level, bp);
                    if (shape.isEmpty()) continue;
                    VoxelShape moved = shape.move(bx, by, bz);
                    if (Shapes.joinIsNotEmpty(playerShape, moved, BooleanOp.AND)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether entities are overlapping the player's bounding box. */
    public boolean isCollidingWithEntities() {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return false;
        return !level.getEntities(player, player.getBoundingBox()).isEmpty();
    }

    /** Horizontal knockback multiplier (0.0 = full cancel, 1.0 = no change). */
    public double getHorizontalMultiplier() { return horizontal.get() / 100.0; }

    /** Vertical knockback multiplier (0.0 = full cancel, 1.0 = no change). */
    public double getVerticalMultiplier() { return vertical.get() / 100.0; }

    /** True when both h% and v% are zero — used by mixins to decide cancel vs modify. */
    public boolean isFullCancel() { return horizontal.get() == 0 && vertical.get() == 0; }
}
