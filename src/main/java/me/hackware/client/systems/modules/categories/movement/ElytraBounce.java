package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.PlayerMoveEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import me.hackware.api.util.InventoryUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Elytra bounce flight — repeatedly jumps and re-activates elytra glide
 * to maintain continuous flight without rockets.
 * <p>
 * Based on the bounce mode from ElytraFlyPlusPlus (jeff mod / meteor-stashhunting-addon).
 */
public class ElytraBounce extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String REQUEST_ID = "ElytraBounce";
    private static final int ROT_PRIORITY = 24; // slightly below ElytraControl

    // ─── Settings ────────────────────────────────────────────────

    private final BooleanSetting motionYBoost = addSettings(
            new BooleanSetting("Motion Y Boost", "Cancel Y momentum for greatly increased speed.", false)
    );

    private final BooleanSetting onlyWhileColliding = addSettings(
            new BooleanSetting("Only While Colliding", "Only enable motion Y boost when colliding with a wall.", true)
                    .visible(motionYBoost::get)
    );

    private final BooleanSetting tunnelBounce = addSettings(
            new BooleanSetting("Tunnel Bounce", "Allow bouncing in 1x2 tunnels.", false)
                    .visible(motionYBoost::get)
    );

    private final NumberSetting<Double> speed = addSettings(
            new NumberSetting<>("Speed", "Target speed in blocks per second.", 100.0)
                    .min(20.0).max(250.0).step(1.0)
                    .visible(motionYBoost::get)
    );

    private final BooleanSetting lockPitch = addSettings(
            new BooleanSetting("Lock Pitch", "Lock your pitch angle during bounce.", true)
    );

    private final NumberSetting<Float> pitch = addSettings(
            new NumberSetting<>("Pitch", "Pitch angle to lock to.", 90f)
                    .min(-90f).max(90f).step(0.5f)
                    .visible(lockPitch::get)
    );

    private final BooleanSetting lockYaw = addSettings(
            new BooleanSetting("Lock Yaw", "Lock your yaw angle during bounce.", false)
    );

    private final BooleanSetting useCustomYaw = addSettings(
            new BooleanSetting("Custom Yaw", "Use a custom yaw instead of auto-snapping to the nearest 45-degree angle.", false)
                    .visible(lockYaw::get)
    );

    private final NumberSetting<Float> yaw = addSettings(
            new NumberSetting<>("Yaw", "Custom yaw angle.", 0f)
                    .min(0f).max(359f).step(1f)
                    .visible(() -> lockYaw.get() && useCustomYaw.get())
    );

    // ─── Rotation state ─────────────────────────────────────────

    /** Desired server-side rotation — read by the dynamic RotationRequest suppliers. */
    private volatile float desiredYaw = 0f;
    private volatile float desiredPitch = 0f;
    private boolean rotationActive = false;

    // ─── State ───────────────────────────────────────────────────

    // ─── Constructor ─────────────────────────────────────────────

    public ElytraBounce() {
        super("ElytraBounce", "Elytra bounce flight — auto-jump and re-glide for continuous flight without rockets.", Category.MOVEMENT);
    }

    public static ElytraBounce get() {
        return ModuleManager.get().getModule("ElytraBounce")
                .map(m -> (ElytraBounce) m).orElse(null);
    }

    // ─── Public accessors for mixin travel() override ────────────

    /** Whether ElytraBounce's rotation is actively being applied (for LivingEntityMixin). */
    public boolean isFlightControlActive() {
        return rotationActive;
    }

    public float getDesiredYaw() { return desiredYaw; }
    public float getDesiredPitch() { return desiredPitch; }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        rotationActive = false;
        LocalPlayer player = mc.player;
        if (player == null) return;

        // Auto-equip elytra if not already wearing one
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            InventoryUtil.silentSwapEquipElytra();
        }

        // Auto snap yaw to nearest 45-degree angle on enable
        if (lockYaw.get() && !useCustomYaw.get()) {
            yaw.setValue(snapToNearest45(player.getYRot()));
        }
    }

    @Override
    protected void onDisable() {
        cancelRotation();
    }

    // ─── Tick handler ────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return;

        // Apply yaw/pitch locks through the rotation system (MOTION mode)
        // so the correct angles are sent to the server for elytra physics.
        // Must happen BEFORE jump/activation so travelPre has the values ready.
        boolean wantYaw = lockYaw.get();
        boolean wantPitch = lockPitch.get();
        if (wantYaw || wantPitch) {
            float targetYaw = wantYaw
                    ? (useCustomYaw.get() ? yaw.get() : snapToNearest45(player.getYRot()))
                    : player.getYRot();
            float targetPitch = wantPitch ? pitch.get() : player.getXRot();
            applyRotation(targetYaw, targetPitch);
        } else if (rotationActive) {
            cancelRotation();
        }

        // Sprint so the server sees us running.
        // Skip during eating — the server rejects sprint-start while
        // isUsingItem(), so forcing it causes a sprint-state mismatch.
        if (!player.isUsingItem()) {
            player.setSprinting(true);
        }

        // Always jump when on ground to keep the bounce cycle going.
        if (player.onGround()) {
            player.jumpFromGround();
        }

        // Activate elytra when airborne and not already gliding.
        // Set the flag locally so client-side travel() uses elytra physics
        // immediately — otherwise the client computes normal air physics
        // while the server runs elytra physics, causing position desync.
        if (!player.onGround() && !player.isFallFlying() && !player.isInWater()) {
            sendStartFlyingPacket(player);
            player.startFallFlying();
        }
    }

    // ─── Motion Y boost (cancel Y velocity for speed) ───────────

    @SubscribeEvent
    private void onPlayerMove(PlayerMoveEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || event.getMoverType() != MoverType.SELF) return;
        if (!motionYBoost.get()) return;
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return;

        // Apply during fall-flying AND on-ground ticks.  When the player
        // touches down there is a single tick where isFallFlying() is false
        // (ground → jump → re-activate elytra).  If we skip that tick,
        // vanilla ground/jump physics alter deltaMovement.y and the
        // accumulated downward velocity that drives horizontal speed is lost.
        if (!player.isFallFlying() && !player.onGround()) return;

        if (onlyWhileColliding.get() && !player.horizontalCollision) return;

        double currentSpeed = getHorizontalSpeed(player);
        if (currentSpeed < speed.get() || tunnelBounce.get()) {
            // Zero only the position-change Y so the player stays at a
            // constant altitude.  Crucially, do NOT zero deltaMovement.y —
            // the accumulated downward velocity is what elytra physics
            // convert into horizontal speed each tick (the vec3.y < 0
            // boost in vanilla travel()).  Zeroing it killed the feedback
            // loop and prevented any actual speed gain.
            event.setY(0.0);
        }
    }

    // ─── Rotation management ─────────────────────────────────────

    private void ensureRotationActive() {
        RotationManager.get().requestMotionRotation(
                REQUEST_ID, ROT_PRIORITY, desiredYaw, desiredPitch);
        rotationActive = true;
    }

    private void cancelRotation() {
        RotationManager.get().release(REQUEST_ID);
        rotationActive = false;
    }

    private void applyRotation(float yaw, float pitch) {
        desiredYaw = yaw;
        desiredPitch = pitch;
        ensureRotationActive();
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private void sendStartFlyingPacket(LocalPlayer player) {
        if (mc.getConnection() == null) return;
        mc.getConnection().send(new ServerboundPlayerCommandPacket(
                player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING
        ));
    }

    private double getHorizontalSpeed(LocalPlayer player) {
        Vec3 vel = player.getDeltaMovement();
        return Math.sqrt(vel.x * vel.x + vel.z * vel.z) * 20.0;
    }

    /**
     * Snaps an angle to the nearest 45-degree increment (0, 45, 90, ..., 315).
     */
    private float snapToNearest45(float angle) {
        float normalized = ((angle % 360f) + 360f) % 360f;
        return Math.round(normalized / 45f) * 45f % 360f;
    }
}
