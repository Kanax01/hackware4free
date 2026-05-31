package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RotationUtils;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Phases into walls using ender pearls.
 * Ported from Meteor's PearlPhase, adapted to Hackware APIs and Mojang mappings.
 */
public class PearlPhase extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "pearl-phase";

    // ─── Singleton ───────────────────────────────────────────────

    private static PearlPhase INSTANCE;
    public static PearlPhase get() { return INSTANCE; }

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    private final KeybindSetting phaseBind = addSettings(
            new KeybindSetting("Keybind", "Phase on keybind press."));

    private final NumberSetting<Double> pitchSetting = addSettings(
            new NumberSetting<>("Pitch", "Pitch angle to throw the pearl with.", 85.0)
                    .min(60.0).max(90.0));

    private final BooleanSetting dynamicPitch = addSettings(
            new BooleanSetting("Dynamic Pitch", "Automatically lower pitch when deep underground.", false));

    private final BooleanSetting keepVelocity = addSettings(
            new BooleanSetting("Keep Velocity", "Preserve velocity after pearl throw.", true));

    // ═══════════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════════

    private boolean active = false;
    private boolean keyReleased = false;

    /**
     * Counts ticks the motion-rotation request has been held since activation.
     * We only throw once the server has actually received a {@code MovePlayer}
     * carrying the spoofed yaw — i.e. after at least one full tick of motion
     * rotation. Throwing on the same tick we first request rotation sends the
     * {@code UseItem} packet before vanilla's {@code sendPosition}, so Grim sees
     * {@code UseItem(yaw=B)} while last known yaw is still A and rejects it
     * (rubberband). Donor's {@code DelayedInstant*} modes use this same gate.
     */
    private int rotationTicksHeld = 0;

    // ═══════════════════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═══════════════════════════════════════════════════════════════

    public PearlPhase() {
        super("PearlPhase", "Phases into walls using pearls.", Category.COMBAT);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        active = false;
        keyReleased = false;
        rotationTicksHeld = 0;
        RotationManager.get().release(ROTATION_ID);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Keybind detection (per-frame)
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        // Ignore keypresses while any GUI is open (except chat)
        if (mc.screen != null && !(mc.screen instanceof ChatScreen)) {
            keyReleased = false;
            return;
        }

        if (!phaseBind.isBound()) return;

        boolean pressed = phaseBind.isDown(mc.getWindow().handle());
        if (!pressed) {
            keyReleased = true;
        }

        if (pressed && keyReleased && !(mc.screen instanceof ChatScreen)) {
            keyReleased = false;
            activate();
        }

        validateState();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Activate / deactivate / validate
    // ═══════════════════════════════════════════════════════════════

    private void activate() {
        active = true;
        rotationTicksHeld = 0;
        if (mc.player == null || mc.level == null) return;
        validateState();
    }

    private void deactivate() {
        active = false;
        rotationTicksHeld = 0;
        RotationManager.get().release(ROTATION_ID);
    }

    private void validateState() {
        if (mc.player == null || mc.level == null) return;
        if (!active) return;

        attackNearbyCrystals();

        // No pearl available
        if (!SwapManager.get().canSwap(Items.ENDER_PEARL)) {
            deactivate();
            return;
        }

        // Pearl on cooldown
        if (mc.player.getCooldowns().isOnCooldown(new ItemStack(Items.ENDER_PEARL))) {
            deactivate();
            return;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Main tick — rotate & throw
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (!active) return;
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;

        // ─── Elytra Phase path ───────────────────────────────────
        if (mc.player.isFallFlying()) {
            Vec3 eye = mc.player.getEyePosition();
            Vec3 dir = mc.player.getViewVector(1.0f);
            Vec3 end = eye.add(dir.scale(2.0));

            BlockHitResult hit = mc.level.clip(new ClipContext(
                    eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, mc.player));

            if (hit.getType() == HitResult.Type.BLOCK) {
                Vec3 vel = mc.player.getDeltaMovement();
                float yaw = mc.player.getYRot();
                float pitch = mc.player.getXRot();

                boolean used = false;
                if (shouldUseOffhand()) {
                    used = throwOffhandPearl(yaw, pitch);
                }
                if (!used && SwapManager.get().beginSwap(Items.ENDER_PEARL, true)) {
                    sendUseItem(InteractionHand.MAIN_HAND, yaw, pitch);
                    SwapManager.get().endSwap(true);
                    used = true;
                }

                if (used) {
                    if (keepVelocity.get()) mc.player.setDeltaMovement(vel);
                    deactivate();
                }
            }
            // If no face-block, do not attempt default behavior
            return;
        }

        // ─── Normal pearl phase path (donor: DelayedInstantWebOnly) ──────
        //
        // SILENT rotation + one-tick delay before throw. Motion piggybacking
        // here used to spoof the yaw on vanilla's {@code sendPosition}, which
        // is fine for ordering but interacts badly with Move Fix: while we're
        // mid-air holding the rotation, WASD input gets routed through the
        // spoofed yaw while the camera stays put, so walk-forward feels
        // inverted for non-sprinting players. Silent sends an extra PosRot
        // packet immediately and leaves the next sendPosition unchanged, so
        // the server still sees the rotation before the UseItem.
        Vec3 targetPos = calculateTargetPos();
        Vec3 eyePos = mc.player.getEyePosition();
        float yaw = RotationUtils.getYRotToVec(eyePos, targetPos);
        float desiredPitch = getDesiredPitch();

        RotationManager.get().requestSilentRotation(ROTATION_ID, 1000, yaw, desiredPitch);

        if (rotationTicksHeld >= 1) {
            throwPearl(yaw, desiredPitch);
        }
        rotationTicksHeld++;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Pearl throwing
    // ═══════════════════════════════════════════════════════════════

    private void throwPearl(float yaw, float pitch) {
        // No silent rotation here — the motion request submitted in onTick has
        // already pushed the spoofed yaw to the server via vanilla sendPosition.
        // The UseItem packet carries the same yaw/pitch explicitly, so the
        // pearl trajectory matches what the server last saw for our rotation.
        boolean used = false;

        if (shouldUseOffhand()) {
            used = throwOffhandPearl(yaw, pitch);
        }

        if (!used && SwapManager.get().beginSwap(Items.ENDER_PEARL, true)) {
            sendUseItem(InteractionHand.MAIN_HAND, yaw, pitch);
            SwapManager.get().endSwap(true);
            used = true;
        }

        if (used) deactivate();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Offhand throw (eating with main hand)
    // ═══════════════════════════════════════════════════════════════

    private boolean shouldUseOffhand() {
        return mc.player != null
                && mc.player.isUsingItem()
                && mc.player.getUsedItemHand() == InteractionHand.MAIN_HAND
                && !mc.player.getMainHandItem().is(Items.ENDER_PEARL);
    }

    private boolean throwOffhandPearl(float yaw, float pitch) {
        if (mc.player == null || mc.level == null || mc.gameMode == null) return false;

        // Pearl already in offhand — just use it
        if (mc.player.getOffhandItem().is(Items.ENDER_PEARL)) {
            sendUseItem(InteractionHand.OFF_HAND, yaw, pitch);
            return true;
        }

        // Silent swap into offhand
        FindItemResult result = InventoryUtil.find(Items.ENDER_PEARL);
        if (!result.found()) return false;
        if (SwapManager.get().isSlotLocked(result.slot())) return false;

        int containerSlot = InventoryUtil.toContainerSlot(result.slot());
        int syncId = mc.player.inventoryMenu.containerId;

        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 40, ClickType.SWAP, mc.player);
        sendUseItem(InteractionHand.OFF_HAND, yaw, pitch);
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 40, ClickType.SWAP, mc.player);

        return true;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Target calculation (pearl phase math)
    // ═══════════════════════════════════════════════════════════════

    private Vec3 calculateTargetPos() {
        final double X_OFFSET = Math.PI / 13;
        final double Z_OFFSET = Math.PI / 4;

        double playerX = mc.player.getX();
        double playerZ = mc.player.getZ();

        double x = playerX + Mth.clamp(
                toClosest(playerX, Math.floor(playerX) + X_OFFSET, Math.floor(playerX) + Z_OFFSET) - playerX,
                -0.2, 0.2);

        double z = playerZ + Mth.clamp(
                toClosest(playerZ, Math.floor(playerZ) + X_OFFSET, Math.floor(playerZ) + Z_OFFSET) - playerZ,
                -0.2, 0.2);

        return new Vec3(x, mc.player.getY() - 0.5, z);
    }

    private static double toClosest(double num, double min, double max) {
        double dmin = num - min;
        double dmax = max - num;
        return (dmax > dmin) ? min : max;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Crystal attack
    // ═══════════════════════════════════════════════════════════════

    private void attackNearbyCrystals() {
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;

        double rangeSq = 4.0 * 4.0;
        int attacks = 0;
        final int maxAttacksPerTick = 4;

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof EndCrystal)) continue;
            if (entity.distanceToSqr(mc.player) > rangeSq) continue;

            mc.gameMode.attack(mc.player, entity);
            mc.player.swing(InteractionHand.MAIN_HAND);

            if (++attacks >= maxAttacksPerTick) break;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Rotation / pitch helpers
    // ═══════════════════════════════════════════════════════════════

    private void performSilentRotation(float yaw, float pitch) {
        RotationManager.get().requestSilentRotation(ROTATION_ID, 100, yaw, pitch);
    }

    private float getDesiredPitch() {
        if (!dynamicPitch.get() || mc.player == null) return pitchSetting.get().floatValue();
        return mc.player.getY() > 5 ? 85.0f : 75.0f;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Packet helper
    // ═══════════════════════════════════════════════════════════════

    private void sendUseItem(InteractionHand hand, float yaw, float pitch) {
        mc.gameMode.startPrediction(mc.level, id ->
                new ServerboundUseItemPacket(hand, id, yaw, pitch));
    }
}
