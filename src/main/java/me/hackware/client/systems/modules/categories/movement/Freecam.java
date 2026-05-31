package me.hackware.client.systems.modules.categories.movement;

import static org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_CONTROL;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.input.MouseClickEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.util.RotationUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.categories.player.AntiAFK;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Detaches the camera from the player, allowing free-flight exploration
 * while the real player body stays still.
 *
 * Movement: WASD moves on the horizontal plane (ignoring camera pitch),
 * Space = up, Shift = down.
 */
public class Freecam extends Module {

    public enum ControlMode { CREATIVE, LINEAR }

    private final SettingGroup boost = addSettings(new SettingGroup("Boost", "Hold a key to multiply camera speed.").toggleable().defaultValue(true));
    private final KeybindSetting boostKeybind = boost.addSettings(new KeybindSetting("Key", "Key to hold for speed boost.", GLFW_KEY_LEFT_CONTROL));
    private final NumberSetting<Double> boostMultiplier = boost.addSettings(new NumberSetting<>("Multiplier", "Speed multiplier while boost key is held.", 3.0).min(1.0).max(20.0).step(0.5));
    private final BooleanSetting hideHands = addSettings(new BooleanSetting("Hide Hands", "Hides first-person hands while freecam is active.", true));
    private final BooleanSetting forceAirplace = addSettings(new BooleanSetting("Airplace", "Always airplace blocks while in freecam, with a silent rotation snap so directional blocks orient correctly.", true));
    private final EnumSetting<ControlMode> mode = addSettings(new EnumSetting<>("Mode", "Camera movement behavior.", ControlMode.CREATIVE));
    private final BooleanSetting rotate = addSettings(new BooleanSetting("Rotate", "Silently rotates to entities within reach when attacking.", true));
    private final NumberSetting<Double> speed = addSettings(new NumberSetting<>("Speed", "Camera movement speed.", 1.0).min(0.1).max(10.0).step(0.1));

    private static final String ROTATION_ID = "freecam";
    private double camX, camY, camZ;
    private double prevCamX, prevCamY, prevCamZ;
    private double velX, velY, velZ;
    private float camYaw, camPitch;
    private float playerYaw, playerPitch;
    private ResourceKey<Level> activeDimension;

    public Freecam() {
        super("Freecam", "Detaches the camera from your player.", Category.MOVEMENT);
    }

    /** Singleton accessor for use in mixins. */
    public static Freecam get() {
        return ModuleManager.get().getModule("Freecam")
                .map(m -> (Freecam) m).orElse(null);
    }

    @Override
    protected void onEnable() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            toggle();
            return;
        }

        activeDimension = mc.level != null ? mc.level.dimension() : null;

        // Remember the player's current rotation (used as the "frozen" reference
        // for mouse-delta capture so the body doesn't rotate)
        playerYaw = player.getYRot();
        playerPitch = player.getXRot();

        // Initialise camera at player eye position, facing same direction
        camX = prevCamX = player.getX();
        camY = prevCamY = player.getEyeY();
        camZ = prevCamZ = player.getZ();
        camYaw = player.getYRot();
        camPitch = player.getXRot();

        velX = velY = velZ = 0;

        // Hard-freeze the player body's physics + interpolation state in one
        // atomic shot so there's no visible stutter when flipping in mid-air.
        hackware$snapBodyState(player);

        // Tell the server we stopped sprinting RIGHT NOW — don't wait for the
        // next aiStep tick. Without this the server keeps the sprinting flag
        // for a tick or two, which can show as residual sprint cloud particles
        // / FOV state on the rendered body the moment we detach the camera.
        if (player.isSprinting()) {
            player.setSprinting(false);
            if (player.connection != null) {
                player.connection.send(new ServerboundPlayerCommandPacket(
                        player, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
            }
        }
        player.setJumping(false);
    }

    /**
     * Snaps every position/rotation/animation interpolation field on the
     * player to its current value so the renderer has nothing to interpolate.
     * Safe to call every tick — used both at activation and continuously
     * while freecam is active to keep the stationary body fully atomic.
     *
     * <p>Note: {@code walkDist}/{@code walkDistO}/{@code moveDist}/{@code flyDist}
     * live on {@code Entity} and are protected, so they're snapped from
     * {@code LocalPlayerMixin} which has direct field access.
     */
    public void hackware$snapBodyState(LocalPlayer player) {
        // Position interpolation
        player.xOld = player.xo = player.getX();
        player.yOld = player.yo = player.getY();
        player.zOld = player.zo = player.getZ();

        // Rotation interpolation
        player.yRotO = playerYaw;
        player.xRotO = playerPitch;
        player.yBodyRot  = playerYaw;
        player.yBodyRotO = playerYaw;
        player.yHeadRot  = playerYaw;
        player.yHeadRotO = playerYaw;

        // Hand bob — stops first-person hand twitch
        player.xBob = player.xBobO = playerPitch;
        player.yBob = player.yBobO = playerYaw;

        player.walkAnimation.stop();

        // Kill all residual motion. Doing this every tick (not just on enable)
        // also catches velocity injected by knockback packets, water flow, etc.
        player.setDeltaMovement(Vec3.ZERO);
    }

    @Override
    protected void onDisable() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            // Snap the player's look direction to where the camera was pointing
            mc.player.setYRot(camYaw);
            mc.player.setXRot(camPitch);
            mc.player.yRotO = camYaw;
            mc.player.xRotO = camPitch;
            mc.player.yHeadRot = camYaw;
            mc.player.yHeadRotO = camYaw;
            mc.player.yBodyRot = camYaw;
            mc.player.yBodyRotO = camYaw;
        }
        velX = velY = velZ = 0;
        activeDimension = null;
        RotationManager.get().release(ROTATION_ID);
    }

    @SubscribeEvent
    private void onGameJoin(GameJoinEvent event) {
        if (isEnabled()) setEnabled(false);
    }

    @SubscribeEvent
    private void onMouseClick(MouseClickEvent event) {
        if (!event.isPress()) return;

        // ─── Rotate: silently face entity if within real reach ───────
        if (rotate.get() && event.isLeftClick()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.hitResult instanceof EntityHitResult ehr) {
                Entity target = ehr.getEntity();
                Vec3 playerEye = mc.player.getEyePosition();
                Vec3 closest = RotationUtils.getClampClosestPoint(playerEye, target.getBoundingBox());
                double dist = playerEye.distanceTo(closest);
                double reach = mc.player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE);
                if (dist <= reach) {
                    float yRot = RotationUtils.getYRotToVec(playerEye, closest);
                    float xRot = RotationUtils.getXRotToVec(playerEye, closest);
                    RotationManager.get().requestSilentRotation(
                            ROTATION_ID, 10, yRot, xRot);
                }
            }
        }

    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;

        if (mc.level != null) {
            ResourceKey<Level> currentDimension = mc.level.dimension();
            if (activeDimension != null && currentDimension != activeDimension) {
                setEnabled(false);
                return;
            }
            activeDimension = currentDimension;
        }

        // Save previous tick camera position for render-time interpolation
        prevCamX = camX;
        prevCamY = camY;
        prevCamZ = camZ;

        updateCameraMovement(mc);
    }

    /**
     * Captures the mouse rotation delta from the entity (relative to the
     * frozen player rotation) and accumulates it into camYaw/camPitch.
     * Called both per-tick and per-frame to avoid losing any mouse input.
     *
     * <p>This is a fallback path for cases where mouse input bypasses the
     * direct {@link #applyMouseDelta} hook (e.g. external code that sets
     * entity rotation). The primary path is {@link #applyMouseDelta},
     * which avoids losing pitch to vanilla's [-90, 90] entity.xRot clamp.
     */
    public void captureRotationDelta(Entity entity) {
        float dy = entity.getYRot() - playerYaw;
        float dp = entity.getXRot() - playerPitch;
        if (dy != 0 || dp != 0) {
            camYaw += dy;
            camPitch = Math.max(-90f, Math.min(90f, camPitch + dp));
        }
    }

    /**
     * Applies a raw mouse delta (already scaled by the 0.15 sensitivity
     * factor that vanilla {@code Entity.turn} uses) directly to the
     * freecam yaw/pitch. Used by the {@code turn()} mixin to bypass the
     * entity's clamped xRot field so freecam pitch isn't lost when the
     * saved player pitch is non-zero.
     */
    public void applyMouseDelta(float yawDelta, float pitchDelta) {
        camYaw += yawDelta;
        camPitch = Math.max(-90f, Math.min(90f, camPitch + pitchDelta));
    }

    /**
     * Resets all rotation fields on the entity (yRot, xRot, body, head,
     * and their "O" interpolation variants) to the frozen player rotation.
     *
     * When AntiAFK spinning is active the body/head rotation fields are
     * left alone so the spin remains visible (e.g. while in freecam).
     */
    public void freezeEntityRotation(Entity entity) {
        entity.setYRot(playerYaw);
        entity.setXRot(playerPitch);
        entity.yRotO = playerYaw;
        entity.xRotO = playerPitch;
        if (entity instanceof LivingEntity living) {
            AntiAFK antiAFK = AntiAFK.get();
            boolean antiAfkSpinning = antiAFK != null && antiAFK.isSpinning();
            if (!antiAfkSpinning) {
                living.yBodyRot = playerYaw;
                living.yBodyRotO = playerYaw;
                living.yHeadRot = playerYaw;
                living.yHeadRotO = playerYaw;
            }
        }
    }

    /**
     * Updates the freecam's position based on keyboard input. Called every tick.
     */
    private void updateCameraMovement(Minecraft mc) {
        boolean forward = mc.options.keyUp.isDown();
        boolean back    = mc.options.keyDown.isDown();
        boolean left    = mc.options.keyLeft.isDown();
        boolean right   = mc.options.keyRight.isDown();
        boolean up      = mc.options.keyJump.isDown();
        boolean down    = mc.options.keyShift.isDown();

        double spd = speed.get();

        // Apply boost multiplier when the boost group is enabled and the key is held
        if (boost.get() && boostKeybind.isBound()
                && boostKeybind.isDown(mc.getWindow().handle())) {
            spd *= boostMultiplier.get();
        }

        float yawRad = (float) Math.toRadians(camYaw);

        double moveX = 0, moveY = 0, moveZ = 0;

        // Forward / backward on the HORIZONTAL plane only (ignore pitch)
        if (forward) {
            moveX -= Math.sin(yawRad);
            moveZ += Math.cos(yawRad);
        }
        if (back) {
            moveX += Math.sin(yawRad);
            moveZ -= Math.cos(yawRad);
        }

        // Strafe left / right (always horizontal)
        if (left) {
            moveX += Math.cos(yawRad);
            moveZ += Math.sin(yawRad);
        }
        if (right) {
            moveX -= Math.cos(yawRad);
            moveZ -= Math.sin(yawRad);
        }

        // Vertical — Space up, Shift down
        if (up)   moveY += 1;
        if (down) moveY -= 1;

        // Normalise so diagonal movement isn't faster
        double len = Math.sqrt(moveX * moveX + moveY * moveY + moveZ * moveZ);
        if (len > 0) {
            moveX /= len;
            moveY /= len;
            moveZ /= len;
        }

        if (mode.get() == ControlMode.LINEAR) {
            // Instant start/stop — zero acceleration, zero velocity carry-over
            camX += moveX * spd;
            camY += moveY * spd;
            camZ += moveZ * spd;
        } else {
            // Creative-style with acceleration and friction, 3× faster
            double creativeSpd = spd * 5.0;
            double accel    = 0.2;
            double friction = 0.6;

            velX += moveX * accel * creativeSpd;
            velY += moveY * accel * creativeSpd;
            velZ += moveZ * accel * creativeSpd;

            velX *= friction;
            velY *= friction;
            velZ *= friction;

            // Cap velocity
            double maxVel = creativeSpd;
            double velLen = Math.sqrt(velX * velX + velY * velY + velZ * velZ);
            if (velLen > maxVel) {
                double scale = maxVel / velLen;
                velX *= scale;
                velY *= scale;
                velZ *= scale;
            }

            // Clamp tiny residual velocity to zero
            if (Math.abs(velX) < 0.001) velX = 0;
            if (Math.abs(velY) < 0.001) velY = 0;
            if (Math.abs(velZ) < 0.001) velZ = 0;

            camX += velX;
            camY += velY;
            camZ += velZ;
        }
    }

    public boolean isActive()    { return isEnabled(); }
    public double  getCamX()     { return camX; }
    public double  getCamY()     { return camY; }
    public double  getCamZ()     { return camZ; }
    public double  getPrevCamX() { return prevCamX; }
    public double  getPrevCamY() { return prevCamY; }
    public double  getPrevCamZ() { return prevCamZ; }
    public float   getCamPitch() { return camPitch; }
    public float   getCamYaw()   { return camYaw; }
    public boolean shouldHideHands() { return isActive() && hideHands.get(); }

    @SubscribeEvent
    private void onForceAirplaceTick(me.hackware.api.event.impl.tick.PreTickEvent event) {
        if (!forceAirplace.get()) return;
        me.hackware.client.systems.modules.categories.player.AirPlace ap =
                me.hackware.client.systems.modules.categories.player.AirPlace.get();
        if (ap != null && !ap.isEnabled()) ap.tickForced(true);
    }

}
