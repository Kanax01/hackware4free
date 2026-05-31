package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.OpenScreenEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.categories.combat.Palantir;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

import static org.lwjgl.glfw.GLFW.*;

/**
 * Combined Elytra + ElytraControl module (ported from Syntaxia).
 * <p>
 * Hardcoded to "elytra" mode — automatically equips an elytra, manages
 * rocket boosting, and provides WASD-based flight control with rotation
 * spoofing (Snap or Smooth).
 */
public class ElytraControl extends Module {

    private static final String REQUEST_ID = "ElytraControl";
    private static final int ROT_PRIORITY = 25;
    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Elytra settings ─────────────────────────────────────────

    private final EnumSetting<RocketMode> rocketMode = addSettings(new EnumSetting<>("Rocket", "When to fire rockets.", RocketMode.AUTOMATIC));
    private final NumberSetting<Integer> rocketDelay = addSettings(new NumberSetting<>("Rocket Delay", "Fixed delay between rockets (ms).", 2250).min(100).max(10000).step(50).visible(() -> rocketMode.get() == RocketMode.STATIC));
    private final NumberSetting<Integer> retryDelay = addSettings(new NumberSetting<>("Retry Delay", "Delay before retrying rockets (ms).", 200).min(50).max(5000).step(50));
    private final BooleanSetting offhand = addSettings(new BooleanSetting("Offhand", "Use rockets from offhand.", true));
    private final EnumSetting<ControlMode> controlMode = addSettings(new EnumSetting<>("Control", "Flight control mode.", ControlMode.SNAP));
    private final NumberSetting<Float> hover = addSettings(new NumberSetting<>("Hover Pitch", "Hover height when no movement keys are pressed.", -1.1f).min(-10f).max(10f).step(0.1f));
    private final NumberSetting<Float> glidePitch = addSettings(new NumberSetting<>("Glide Pitch", "Pitch angle when gliding without jump or sneak.", -1.1f).min(-10f).max(10f).step(0.1f));
    private final BooleanSetting autoSwap = addSettings(new BooleanSetting("Auto Swap", "Auto-equip elytra on takeoff and chestplate on landing.", true));


    // ─── Enums ───────────────────────────────────────────────────

    public enum RocketMode { AUTOMATIC, STATIC }
    public enum ControlMode { SMOOTH, SNAP }

    // ─── Elytra state ────────────────────────────────────────────

    private long lastRocket = 0L;
    private long rocketSuppressUntil = 0L;
    private boolean hopNextTick = false;
    private int airTicks = 0;
    private int notGlidingRetryTicks = 0;
    private int glideRetriesThisLaunch = 0;
    private boolean wasInWater = false;
    private boolean waterLaunchArmed = false;
    private static final int NOT_GLIDING_RETRY_PERIOD = 5;
    private static final int MAX_GLIDE_RETRIES = 2;

    // ─── Auto-swap state ─────────────────────────────────────────

    private boolean wasFlying = false;

    // ─── Control state ───────────────────────────────────────────

    private int idleTickPhase = 0;
    private boolean smoothPrimed = false;
    private float smoothYaw = 0f;
    private float smoothPitch = 0f;

    /** Desired server-side rotation — read by the dynamic RotationRequest suppliers. */
    private volatile float desiredYaw = 0f;
    private volatile float desiredPitch = 0f;
    private boolean rotationActive = false;

    // ─── Public accessors for mixin travel() override ────────────

    /** Whether ElytraControl's rotation is actively being applied (for LivingEntityMixin). */
    public boolean isFlightControlActive() {
        return rotationActive;
    }

    public float getDesiredYaw() { return desiredYaw; }
    public float getDesiredPitch() { return desiredPitch; }

    // ─── Constructor ─────────────────────────────────────────────

    public ElytraControl() {
        super("ElytraControl", "Auto-equip elytra, rocket boosting, and WASD flight control.", Category.MOVEMENT);
    }

    /** Singleton accessor. */
    public static ElytraControl get() {
        return ModuleManager.get().getModule("ElytraControl")
                .map(m -> (ElytraControl) m).orElse(null);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        resetState();

        // If the player is on the ground and autoSwap is enabled, launch them
        // into the air so elytra logic activates immediately.
        // When autoSwap is off we do nothing until the player is airborne.
        LocalPlayer player = mc.player;
        if (player != null && player.onGround() && autoSwap.get() && hasAnyRockets(player)) {
            equipElytra(player);
            player.jumpFromGround();
            Vec3 vel = player.getDeltaMovement();
            player.setDeltaMovement(vel.x, vel.y + 0.1, vel.z);
        }
    }

    @Override
    protected void onDisable() {
        resetState();
        cancelRotation();
    }

    private void resetState() {
        lastRocket = 0L;
        rocketSuppressUntil = 0L;
        hopNextTick = false;
        airTicks = 0;
        notGlidingRetryTicks = 0;
        glideRetriesThisLaunch = 0;
        wasInWater = false;
        waterLaunchArmed = false;
        wasFlying = false;
        idleTickPhase = 0;
        smoothPrimed = false;
        rotationActive = false;
    }

    // ─── Rotation management ─────────────────────────────────────

    /**
     * Submits a dynamic RotationRequest whose suppliers read our
     * {@code desiredYaw}/{@code desiredPitch} fields.  The tick handler
     * calls {@code updateTarget()} each tick, detects the target change,
     * resets its hold-timer, and never removes the request — so the
     * rotation stays active indefinitely without fighting interpolation.
     */
    private void ensureRotationActive() {
        RotationManager.get().requestMotionRotation(
                REQUEST_ID, ROT_PRIORITY, desiredYaw, desiredPitch);
        rotationActive = true;
    }

    private void cancelRotation() {
        RotationManager.get().release(REQUEST_ID);
        rotationActive = false;
    }

    /**
     * Update the desired server-side rotation and write it directly to
     * the state handler so the value is available immediately for
     * {@code sendPosition()} (which runs before the tick callbacks).
     */
    private void applyRotation(float yaw, float pitch) {
        desiredYaw = yaw;
        desiredPitch = pitch;
        ensureRotationActive();
    }

    // ─── Tick handler ────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        // Defer to ElytraBounce when it is active — avoid conflicting flight logic.
        ElytraBounce eb = ElytraBounce.get();
        if (eb != null && eb.isEnabled()) {
            if (rotationActive) cancelRotation();
            return;
        }

        // Defer to Palantir when it is steering flight rotations (dash / chase).
        // Both modules submit Motion-priority rotation requests at priority 25;
        // running ElytraControl's tick on top would fight Palantir's aim and
        // also fire conflicting rocket / hop logic.
        Palantir palantir = Palantir.get();
        if (palantir != null && palantir.isControllingFlightRotation()) {
            if (rotationActive) cancelRotation();
            return;
        }

        // When autoSwap is off and we're not wearing an elytra, do nothing at all.
        if (!autoSwap.get() && !player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            if (rotationActive) cancelRotation();
            return;
        }

        // Out-of-rockets gate: stay enabled but skip every rotation, swap,
        // and rocket fire until the player has fireworks again. The module
        // resumes normal operation as soon as a rocket appears anywhere
        // accessible (offhand, hotbar, or main inventory).
        if (!hasAnyRockets(player)) {
            if (rotationActive) cancelRotation();
            wasFlying = player.isFallFlying();
            return;
        }

        // Auto-swap: equip elytra on takeoff, chestplate on landing
        boolean flying = player.isFallFlying();
        if (autoSwap.get()) {
            if (flying && !wasFlying) {
                // Just started flying — make sure elytra is equipped
                equipElytra(player);
            } else if (!flying && wasFlying) {
                // Just stopped flying — swap back to chestplate
                if (player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                    InventoryUtil.silentSwapEquipChestplate();
                }
            }
        }
        wasFlying = flying;

        // Cancel rotation whenever we're not actually gliding
        if (!flying && rotationActive) {
            cancelRotation();
        }

        // Main elytra logic
        tickElytra(player);

        // If tickElytra auto-disabled us (e.g. no rockets), bail out
        // before tickControl re-submits a rotation request that never gets cleaned up.
        if (!isEnabled()) return;

        // Flight control (rotation spoofing)
        tickControl(player);
    }

    // ─── Screen protection (prevent force-close during flight) ───

    /**
     * Prevents open GUIs (chat, click GUI, etc.) from being force-closed while
     * the player is elytra-flying.  User-initiated closes (Escape, inventory
     * key, RIGHT_SHIFT for click GUI) are still allowed.
     */
    @SubscribeEvent
    private void onOpenScreen(OpenScreenEvent event) {
        // Only intercept close attempts (new screen == null)
        if (event.getScreen() != null) return;

        LocalPlayer player = mc.player;
        if (player == null || !player.isFallFlying()) return;

        Screen current = mc.screen;
        if (current == null) return;

        // Never block critical screens from closing
        if (current instanceof DeathScreen) return;
        if (current instanceof DisconnectedScreen) return;

        // Never block transition/loading screens from closing (world switches)
        if (current instanceof GenericMessageScreen) return;
        if (current instanceof LevelLoadingScreen) return;
        if (current instanceof ProgressScreen) return;
        if (current instanceof ServerReconfigScreen) return;

        // Allow chat screen to close (e.g. after sending a message with Enter)
        if (current instanceof ChatScreen) return;

        // Allow user-initiated closes — check if a close-related key is physically pressed
        if (isCloseKeyPressed()) return;

        // Block the forced close
        event.cancel();
    }

    /**
     * Cancels server-sent {@link ClientboundContainerClosePacket} while
     * elytra-flying with a GUI open, preventing the server from closing
     * the player's screen during rocket use or inventory manipulation.
     */
    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;
        if (!(event.getPacket() instanceof ClientboundContainerClosePacket)) return;

        LocalPlayer player = mc.player;
        if (player == null || !player.isFallFlying()) return;
        if (mc.screen == null) return;

        event.cancel();
    }

    /** Returns true if the user is physically pressing a key that should close a screen. */
    private boolean isCloseKeyPressed() {
        if (mc.getWindow() == null) return false;
        // Escape always closes
        if (InputConstants.isKeyDown(mc.getWindow(), GLFW_KEY_ESCAPE)) return true;
        // Inventory toggle key
        int invKey = mc.options.keyInventory.key.getValue();
        if (invKey != GLFW_KEY_UNKNOWN && InputConstants.isKeyDown(mc.getWindow(), invKey)) return true;
        // RIGHT_SHIFT toggles click GUI
        if (InputConstants.isKeyDown(mc.getWindow(), GLFW_KEY_RIGHT_SHIFT)) return true;
        return false;
    }

    // ═════════════════════════════════════════════════════════════
    //  ELYTRA LOGIC (mode = ELYTRA hardcoded)
    // ═════════════════════════════════════════════════════════════

    private void tickElytra(LocalPlayer player) {
        if (player.onGround()) {
            airTicks = 0;
            notGlidingRetryTicks = 0;
            glideRetriesThisLaunch = 0;
            rocketSuppressUntil = 0L;

            // When autoSwap is off and we're not wearing an elytra, do nothing
            // on the ground — avoids rubberbanding from invalid glide packets.
            if (!autoSwap.get() && !player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
                hopNextTick = false;
                return;
            }

            if (!hopNextTick) {
                // Cancel glide
                mc.getConnection().send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
                hopNextTick = true;
                return;
            }

            hopNextTick = false;

            // Equip elytra if not wearing
            equipElytra(player);

            // Jump + extra boost
            player.jumpFromGround();
            Vec3 vel = player.getDeltaMovement();
            player.setDeltaMovement(vel.x, vel.y + 0.1, vel.z);

            // Start gliding
            startGlideAndBoost(player);
            return;
        }

        // Airborne
        hopNextTick = false;
        airTicks++;

        // Handle water
        boolean water = isWaterBlocked(player);
        if (water && player.getPose() != Pose.FALL_FLYING) {
            wasInWater = true;
            notGlidingRetryTicks = 0;
            if (shouldRocket(player)) fireRocket(player);
            return;
        }
        if (wasInWater && !water) {
            wasInWater = false;
            glideRetriesThisLaunch = 0;
            notGlidingRetryTicks = 0;
            if (waterLaunchArmed) {
                waterLaunchArmed = false;
                startGlideAndBoost(player);
                return;
            }
            requestGlide(player);
            if (shouldRocket(player)) fireRocket(player);
            return;
        }

        // Glide retry logic
        if (airTicks == 1) {
            glideRetriesThisLaunch = 0;
            requestGlide(player);
        } else if (airTicks == 11 && player.getPose() != Pose.FALL_FLYING && glideRetriesThisLaunch < MAX_GLIDE_RETRIES) {
            glideRetriesThisLaunch++;
            requestGlide(player);
        } else if (player.getPose() != Pose.FALL_FLYING) {
            if (glideRetriesThisLaunch < MAX_GLIDE_RETRIES && ++notGlidingRetryTicks >= NOT_GLIDING_RETRY_PERIOD) {
                notGlidingRetryTicks = 0;
                glideRetriesThisLaunch++;
                requestGlide(player);
            }
        } else {
            notGlidingRetryTicks = 0;
        }

        if (shouldRocket(player)) {
            fireRocket(player);
        }
    }

    // ─── Glide helpers ───────────────────────────────────────────

    private boolean isWaterBlocked(LocalPlayer player) {
        return player.isInWater() || player.isInLava();
    }

    private boolean canGlideNow(LocalPlayer player) {
        return !player.onGround() && !isWaterBlocked(player);
    }

    private void requestGlide(LocalPlayer player) {
        sendGlide(player, true);
    }

    private void sendGlide(LocalPlayer player, boolean updateLocalPose) {
        if (!canGlideNow(player)) return;
        mc.getConnection().send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        player.startFallFlying();
        if (!updateLocalPose) {
            player.setPose(Pose.STANDING);
        }
    }

    private void startGlideAndBoost(LocalPlayer player) {
        if (!canGlideNow(player)) {
            waterLaunchArmed = true;
            return;
        }
        sendGlide(player, true);
        airTicks = 1;
        rocketSuppressUntil = 0L;
        if (!hasActiveRocket(player)) {
            fireRocketImmediate(player);
        }
    }

    // ─── Equip helpers ───────────────────────────────────────────

    private void equipElytra(LocalPlayer player) {
        if (!autoSwap.get()) return;
        if (player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return;
        InventoryUtil.silentSwapEquipElytra();
    }

    // ─── Packet rotation helpers ─────────────────────────────

    /** Returns the yaw that should be used in outgoing packets (spoofed if active, else real). */
    private float packetYaw(LocalPlayer player) {
        return rotationActive ? desiredYaw : player.getYRot();
    }

    /** Returns the pitch that should be used in outgoing packets (spoofed if active, else real). */
    private float packetPitch(LocalPlayer player) {
        return rotationActive ? desiredPitch : player.getXRot();
    }

    // ─── Inventory click helper ───────────────────────────────────

    /**
     * Performs an inventory click via the standard vanilla API
     * ({@code handleInventoryMouseClick}), which correctly handles
     * client-side prediction, changedSlots computation, and stateId
     * tracking.  Falls back gracefully when no gameMode is available.
     */
    private void inventoryClick(LocalPlayer player, int containerId, int slotId, int button, ClickType clickType) {
        if (mc.gameMode == null) return;
        mc.gameMode.handleInventoryMouseClick(containerId, slotId, button, clickType, player);
    }

    // ─── Rocket logic ────────────────────────────────────────────

    private boolean hasActiveRocket(LocalPlayer player) {
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof FireworkRocketEntity r && r.getOwner() == player) {
                return true;
            }
        }
        return false;
    }

    private boolean shouldRocket(LocalPlayer player) {
        long now = System.currentTimeMillis();
        if (isWaterBlocked(player) && player.getPose() != Pose.FALL_FLYING) return false;
        if (now < rocketSuppressUntil) return false;

        long since = now - lastRocket;
        if (rocketMode.get() == RocketMode.STATIC) {
            return since > rocketDelay.get();
        }
        // AUTOMATIC: wait for current rocket to expire
        if (hasActiveRocket(player)) return false;
        return since > retryDelay.get();
    }

    private int findRocketInHotbar(LocalPlayer player) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)) return i;
        }
        return -1;
    }

    /**
     * True if a firework rocket is reachable: offhand, hotbar, or main
     * inventory. Used by the tick gate so the module idles silently
     * (no rotations, no swaps) when the player is out of rockets.
     */
    private boolean hasAnyRockets(LocalPlayer player) {
        if (player.getOffhandItem().is(Items.FIREWORK_ROCKET)) return true;
        if (findRocketInHotbar(player) != -1) return true;
        return InventoryUtil.find(Items.FIREWORK_ROCKET).found();
    }

    private void fireRocketImmediate(LocalPlayer player) {
        if (hasActiveRocket(player)) {
            rocketSuppressUntil = System.currentTimeMillis() + retryDelay.get();
            return;
        }
        long now = System.currentTimeMillis();
        lastRocket = now;
        fireRocket(player);
        rocketSuppressUntil = now + retryDelay.get();
    }

    private void fireRocket(LocalPlayer player) {
        int hot = findRocketInHotbar(player);
        InventoryUtil.FindItemResult invResult = InventoryUtil.find(Items.FIREWORK_ROCKET);
        boolean offhandHasRocket = player.getOffhandItem().is(Items.FIREWORK_ROCKET);

        if (offhand.get()) {
            if (!offhandHasRocket && hot == -1 && !invResult.found()) {
                // Out of rockets — module stays enabled, the tick gate
                // will skip all work until rockets are available again.
                return;
            }
            // If we need a swap and the rocket's source slot is locked
            // by an active container swap, defer — don't update lastRocket
            // so shouldRocket() retries immediately.
            if (!offhandHasRocket) {
                int rocketSrc = hot != -1 ? hot : invResult.slot();
                if (SwapManager.get().isSlotLocked(rocketSrc)) return;
            }
            lastRocket = System.currentTimeMillis();
            if (offhandHasRocket) {
                player.connection.send(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, packetYaw(player), packetPitch(player)));
            } else {
                // Swap rocket to offhand, use, swap back.
                int src = hot != -1 ? hot : invResult.slot();
                int containerSrc = InventoryUtil.toContainerSlot(src);
                int syncId = player.inventoryMenu.containerId;
                inventoryClick(player, syncId, containerSrc, 40, ClickType.SWAP);
                player.connection.send(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, packetYaw(player), packetPitch(player)));
                inventoryClick(player, syncId, containerSrc, 40, ClickType.SWAP);
            }
            rocketSuppressUntil = System.currentTimeMillis() + retryDelay.get();
            return;
        }

        // Main hand rocket
        if (hot == -1 && !invResult.found()) {
            // Out of rockets — module stays enabled, tick gate handles it.
            return;
        }
        int selected = player.getInventory().getSelectedSlot();

        // If we need a swap and the rocket's source slot is locked
        // by an active container swap, defer — don't update lastRocket
        // so shouldRocket() retries immediately.
        if (hot != selected) {
            int rocketSrc = hot != -1 ? hot : invResult.slot();
            if (SwapManager.get().isSlotLocked(rocketSrc)) return;
        }
        lastRocket = System.currentTimeMillis();

        if (hot == selected) {
            // Already holding rocket
            player.connection.send(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, packetYaw(player), packetPitch(player)));
        } else {
            // Rocket is in a different slot — silent swap, use, swap back.
            int src = hot != -1 ? hot : invResult.slot();
            int containerSrc = InventoryUtil.toContainerSlot(src);
            int syncId = player.inventoryMenu.containerId;
            inventoryClick(player, syncId, containerSrc, selected, ClickType.SWAP);
            player.connection.send(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, packetYaw(player), packetPitch(player)));
            inventoryClick(player, syncId, containerSrc, selected, ClickType.SWAP);
        }
        rocketSuppressUntil = System.currentTimeMillis() + retryDelay.get();
    }

    // ═════════════════════════════════════════════════════════════
    //  FLIGHT CONTROL (rotation spoofing)
    // ═════════════════════════════════════════════════════════════

    private void tickControl(LocalPlayer player) {
        boolean isFlying = player.isFallFlying();

        if (!isFlying || player.onGround()) {
            cancelRotation();
            idleTickPhase = 0;
            smoothPrimed = false;
            return;
        }

        // When Freecam is active, suppress all movement keys so the body
        // doesn't steer — the player's WASD/Space/Shift controls the camera,
        // not the elytra.
        Freecam freecam = Freecam.get();
        boolean suppressInput = freecam != null && freecam.isActive();

        Options opts = mc.options;
        boolean pressJump  = !suppressInput && opts.keyJump.isDown();
        boolean pressSneak = !suppressInput && opts.keyShift.isDown();
        boolean pressW     = !suppressInput && opts.keyUp.isDown();
        boolean pressA     = !suppressInput && opts.keyLeft.isDown();
        boolean pressS     = !suppressInput && opts.keyDown.isDown();
        boolean pressD     = !suppressInput && opts.keyRight.isDown();
        boolean anyKey = pressJump || pressSneak || pressW || pressA || pressS || pressD;

        float yawBase = player.getYRot();

        // Compute horizontal direction
        float dirX = 0f, dirZ = 0f;
        if (pressW) dirZ += 1f;
        if (pressS) dirZ -= 1f;
        if (pressA) dirX -= 1f;
        if (pressD) dirX += 1f;
        boolean hasHorizontal = dirX != 0f || dirZ != 0f;

        // ── Elytra flight control ────────────────────────────────

        if (!anyKey) {
            // Idle — alternate forward/backward each tick to cancel momentum and hover.
            boolean lookBack = idleTickPhase++ % 2 == 1;
            float yaw = lookBack ? Mth.wrapDegrees(yawBase + 180f) : yawBase;
            smoothPrimed = false;
            applyRotation(yaw, hover.get());
            return;
        }

        idleTickPhase = 0;

        // Compute pitch (jump = up, sneak = down)
        float pitch = pressJump ? (hasHorizontal ? -45f : -90f)
                : pressSneak ? (hasHorizontal ? 45f : 90f)
                : glidePitch.get();

        // Compute yaw from movement keys
        float yaw = yawBase;
        if (hasHorizontal) {
            double angle = Math.toDegrees(Math.atan2(dirX, dirZ));
            yaw = Mth.wrapDegrees(yawBase + (float) angle);
        }

        // Smooth interpolation
        if (controlMode.get() == ControlMode.SMOOTH) {
            if (!smoothPrimed) {
                smoothYaw = yawBase;
                smoothPitch = player.getXRot();
                smoothPrimed = true;
            }
            smoothYaw = Mth.wrapDegrees(Mth.rotLerp(0.35f, smoothYaw, yaw));
            smoothPitch = Mth.lerp(0.35f, smoothPitch, pitch);
            yaw = smoothYaw;
            pitch = smoothPitch;
        } else {
            smoothPrimed = false;
            smoothYaw = yaw;
            smoothPitch = pitch;
        }

        applyRotation(yaw, pitch);
    }
}
