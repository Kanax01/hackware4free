package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Input;

/**
 * Auto-sprint with optional server-side movement rotation.
 *
 * <p>When <b>Rotate</b> is enabled the server-side yaw is continuously set
 * to the actual movement direction (computed from WASD input + camera yaw).
 * This allows omni-directional sprinting ΓÇö the player can sprint while
 * strafing or even moving backward.
 *
 * <p>Rotation is applied <b>instantly</b> by writing directly to the
 * {@link RotationStateHandler} from inside {@code ClientInput.tick()}
 * (via {@link #updateRotationState()}).  This avoids the one-tick lag
 * of {@code TickEvent} and the multi-tick interpolation of the normal
 * rotation queue, both of which caused incorrect movement direction
 * when strafing.
 *
 * <p>A low-priority {@link RotationRequest} is still submitted so that
 * the existing mixin hooks ({@code sendPosition}, {@code travel()},
 * {@code jumpFromGround}) see {@code isRotating()==true}.  Higher-priority
 * requests from other modules (e.g. KillAura) naturally take precedence.
 */
public class Sprint extends Module {

    public static final String REQUEST_ID = "sprint";


    public final SettingGroup rotate = addSettings(new SettingGroup("Rotate", "Rotate server-side to movement direction for speed.").toggleable().defaultValue(true));

    public final BooleanSetting inLiquid = addSettings(new BooleanSetting("Swimming", "Allow sprinting in liquids.", true));


    private int suppressSprintTicks = 0;
    private boolean hasDesiredYaw = false;
    private float desiredYaw = 0f;
    /** Whether Sprint is currently handling swim rotation (vertical-only needs synthetic forward input). */
    private boolean swimmingActive = false;
    /** Guard flag to prevent recursive interception of our own replacement packets. */
    private boolean bypassPacketIntercept = false;
    /** Previous tick's movement yaw ΓÇö used to detect large direction changes. */
    private float prevMovementYaw = Float.NaN;
    /**
     * When true, movement is suppressed for this tick so the PosRot packet
     * carries the new yaw with ~zero position delta.  This gives Grim one
     * tick to register the yaw change before seeing movement in that
     * direction, preventing desync on sharp direction changes (e.g. 180┬░).
     */
    private boolean settling = false;

    /** Whether Sprint is in a settling tick (large yaw change, suppress movement). */
    public boolean isSettling() {
        return settling;
    }

    /** Check if Sprint is driving swimming with vertical-only input (needs synthetic forward). */
    public boolean isSwimmingVertical() {
        return swimmingActive;
    }


    public Sprint() {
        super("Sprint", "Automatically makes you sprint.", Category.MOVEMENT);
    }

    // ΓöÇΓöÇΓöÇ Lifecycle ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    @Override
    protected void onDisable() {
        RotationManager.get().release(REQUEST_ID);
        hasDesiredYaw = false;
        prevMovementYaw = Float.NaN;
        settling = false;
    }

    // ΓöÇΓöÇΓöÇ Public API ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    /** Suppress sprinting for the given number of ticks (e.g. KillAura). */
    public void stopSprinting(int ticks) {
        this.suppressSprintTicks = ticks;
    }

    /** Whether Sprint has an active movement-direction rotation. */
    public boolean hasDesiredRotation() {
        return isEnabled() && rotate.get() && hasDesiredYaw;
    }

    /**
     * Whether Sprint wants the player to be sprinting <b>right now</b>.
     * Used by {@code LocalPlayerMixin#sendIsSprintingIfNeeded} to force
     * {@code isSprinting()=true} BEFORE vanilla compares it to
     * {@code wasSprinting} ΓÇö so vanilla never sends a spurious
     * {@code STOP_SPRINTING} packet when {@code aiStep} momentarily
     * cleared the sprint flag (minor collision while backing into terrain,
     * brief input mismatch, etc.).  Without this, server transiently
     * thinks walk-speed while client uses sprint-speed ΓåÆ Grim accumulates
     * speed-prediction violations until it pins the player's position.
     */
    public boolean shouldForceSprint() {
        if (!isEnabled() || suppressSprintTicks > 0) return false;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player.isPassenger() || player.isFallFlying()
                || player.isVisuallyCrawling() || player.isCrouching()
                || player.isShiftKeyDown()) return false;
        if (!inLiquid.get() && player.isInWater()) return false;
        if (rotate.get()) {
            return hasDesiredYaw;
        }
        // Classic forward-only auto-sprint mode.
        return player.zza > 0;
    }

    /** The desired movement-direction yaw. */
    public float getDesiredYaw() {
        return desiredYaw;
    }

    /** Singleton accessor for use in mixins. */
    public static Sprint get() {
        return ModuleManager.get().getModule("Sprint")
                .map(m -> (Sprint) m).orElse(null);
    }

    // ΓöÇΓöÇΓöÇ Rotation state update (called from ClientInputMixin) ΓöÇΓöÇΓöÇΓöÇ

    /**
     * Computes the movement-direction yaw from the current WASD keys,
     * writes it <b>directly</b> to the {@link RotationStateHandler}
     * (instant ΓÇö no interpolation), and submits a {@link RotationRequest}
     * to keep {@code isRotating()==true} for existing mixin hooks.
     *
     * <p>This is called from {@code ClientInputMixin} during
     * {@code ClientInput.tick()}, which runs inside
     * {@code LocalPlayer.aiStep()} ΓÇö <b>before</b> {@code travel()} and
     * {@code sendPosition()}.  That timing is critical: the rotation
     * state written here is immediately visible to the
     * {@code LivingEntityMixin} (move-fix yaw swap in {@code travel()})
     * and the {@code LocalPlayerMixin} (yaw spoofing in
     * {@code sendPosition()}) within the <b>same</b> tick.
     */
    public void updateRotationState() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;

        if (player == null || !isEnabled() || !rotate.get()) {
            cancelRotation();
            return;
        }

        // Same conditions that prevent sprinting.  Skip shift check when in
        // water so sneak can be used for downward swimming.
        // Allow rotation while crawling/sneaking when NoSlow is bypassing those.
        NoSlow noSlow = (NoSlow) ModuleManager.get().getModule("NoSlow").orElse(null);
        boolean crawlBypass = noSlow != null && noSlow.crawling();

        if ((player.isVisuallyCrawling() && !crawlBypass)
                || (player.isCrouching() && !crawlBypass)
                || (player.isShiftKeyDown() && !player.isInWater() && !crawlBypass)
                || player.isFallFlying()) {
            cancelRotation();
            return;
        }
        if (!inLiquid.get() && player.isInWater()) {
            cancelRotation();
            return;
        }
        if (suppressSprintTicks > 0) {
            cancelRotation();
            return;
        }

        // ΓöÇΓöÇ Swimming control ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
        if (player.isInWater()) {
            updateSwimRotation(mc, player);
            return;
        }

        // ΓöÇΓöÇ Land / elytra rotation ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ
        swimmingActive = false;

        if (!isMoving(mc) || player.isPassenger()) {
            cancelRotation();
            return;
        }

        float yaw = computeMovementYaw(mc, player);
        desiredYaw = yaw;
        hasDesiredYaw = true;

        // When forward is held (without backward), vanilla's sprint already
        // works via hasForwardImpulse at the camera yaw.  We keep
        // desiredYaw for visual body rotation but skip the full rotation
        // pipeline (yaw spoof + key rewrite to forward-only) to avoid
        // server-client movement drift.  The mixin's key fixup sees
        // hasDesiredRotation()==true but sprintOwnsRotation==false, so it
        // keeps original WASD keys and only injects the sprint flag.
        boolean pressForward = mc.options.keyUp.isDown();
        boolean pressBack    = mc.options.keyDown.isDown();
        if (pressForward && !pressBack) {
            // Cancel any leftover request from a previous non-forward tick.
            RotationManager.get().release(REQUEST_ID);
            prevMovementYaw = yaw;
            settling = false;
            return;
        }

        // Detect large yaw changes and settle for one tick.
        float yawDelta = Float.isNaN(prevMovementYaw)
                ? 0f : Math.abs(Mth.wrapDegrees(yaw - prevMovementYaw));
        settling = yawDelta > 45f;
        prevMovementYaw = yaw;

        // Pitch selection:
        //  - Elytra:   camera pitch so flight altitude follows the camera.
        //  - On land:  camera pitch for jumpFromGround and other mechanics.
        float pitch = player.getXRot();

        // Submit request first (keeps isRotating()==true for mixin hooks).
        // Priority 1 so combat modules can override.
        // Always MOTION ΓÇö Sprint's forward-only key rewrite requires travel()
        // to physically move the player along the spoofed yaw, which only
        // happens for MOTION rotations. SILENT would face the body server-side
        // but leave physics on the real camera yaw ΓåÆ desync ΓåÆ rubberband.
        RotationManager.get().requestMotionRotation(REQUEST_ID, 1, yaw, pitch);
    }

    // ΓöÇΓöÇΓöÇ Tick (sprint state + suppress timer) ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    @SubscribeEvent
    private void onTick(TickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;

        if (suppressSprintTicks > 0) suppressSprintTicks--;

        if (!rotate.get()) {
            // Classic forward-only auto-sprint.
            if (player.isVisuallyCrawling() || player.isCrouching()
                    || player.isShiftKeyDown() || player.isFallFlying()) return;
            if (!inLiquid.get() && player.isInWater()) return;
            if (suppressSprintTicks > 0) {
                player.setSprinting(false);
                return;
            }
            boolean canSprint = player.zza > 0 && !player.isPassenger();
            player.setSprinting(canSprint);
        } else {
            // Rotate mode: sprint is primarily handled by the keyPresses
            // fixup in ClientInputMixin (inside aiStep, before vanilla's
            // sprint checks).  Here we handle suppression + visual feedback.
            if (suppressSprintTicks > 0) {
                player.setSprinting(false);
            } else if (hasDesiredYaw && !player.isPassenger()) {
                // Backup: force sprint in case vanilla still cancelled it.
                // This persists the attribute modifier until next aiStep.
                player.setSprinting(true);
            } else if (!hasDesiredYaw && !player.isPassenger()
                    && !player.isFallFlying() && isMoving(mc)) {
                // Forward+strafe mode: no rotation needed, but backup
                // auto-sprint in case vanilla's sprint logic missed it.
                player.setSprinting(true);
            }

            // Server-side rotation is handled by the packet-spoof pathway
            // in LocalPlayerMixin / LivingEntityMixin.
            // Set yBodyRot so the player model visually faces the movement
            // direction in third person.  When the player stops moving,
            // hasDesiredYaw becomes false and vanilla's turnBody() smoothly
            // rotates the body back ΓÇö no abrupt snap.
            if (hasDesiredYaw) {
                player.yBodyRot = desiredYaw;
                player.yHeadRot = desiredYaw;
            }
        }
    }

    // ΓöÇΓöÇΓöÇ Packet-level forward motion spoofing ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    /**
     * Intercepts outgoing {@link ServerboundPlayerInputPacket} and forces
     * forward-only input when Sprint rotation is active.  This ensures the
     * server sees the player as walking forward (relative to the spoofed
     * yaw) even when the player is physically pressing backward or strafe
     * keys.  Without this, the server detects a mismatch between the input
     * direction and the position delta, triggering a rubberband.
     */
    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!event.isSend() || bypassPacketIntercept) return;
        if (!isEnabled() || !rotate.get() || !hasDesiredYaw) return;
        if (!event.is(ServerboundPlayerInputPacket.class)) return;

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.getConnection() == null) return;
        if (player.isFallFlying()) return;

        ServerboundPlayerInputPacket pkt = event.as(ServerboundPlayerInputPacket.class);
        Input input = pkt.input();

        // Vertical swim or settling: suppress forward in the packet to avoid
        // movement the server would predict when we want zero displacement.
        boolean fwd = !swimmingActive && !settling;

        // Only replace if the existing input differs from our desired state.
        if (input.forward() == fwd && !input.backward()
                && !input.left() && !input.right() && input.sprint()) {
            return; // Already correct ΓÇö let the original through.
        }

        event.cancel();
        bypassPacketIntercept = true;
        mc.getConnection().send(new ServerboundPlayerInputPacket(
                new Input(fwd, false, false, false,
                        input.jump(), input.shift(), true)));
        bypassPacketIntercept = false;
    }

    // ΓöÇΓöÇΓöÇ Movement direction computation ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    /**
     * Computes the world-space movement yaw from WASD input + camera yaw.
     * Uses a full vector-based approach for accurate diagonal angles.
     */
    private float computeMovementYaw(Minecraft mc, LocalPlayer player) {
        boolean forward = mc.options.keyUp.isDown();
        boolean back    = mc.options.keyDown.isDown();
        boolean left    = mc.options.keyLeft.isDown();
        boolean right   = mc.options.keyRight.isDown();

        float forwardInput = (forward ? 1f : 0f) - (back ? 1f : 0f);
        float sidewaysInput = (left ? 1f : 0f) - (right ? 1f : 0f);

        if (forwardInput == 0f && sidewaysInput == 0f) return player.getYRot();

        float cameraYaw = player.getYRot();
        double yawRad = Math.toRadians(cameraYaw);
        double sin = Math.sin(yawRad);
        double cos = Math.cos(yawRad);

        double worldX = sidewaysInput * cos - forwardInput * sin;
        double worldZ = forwardInput * cos + sidewaysInput * sin;

        float raw = (float) (Math.toDegrees(Math.atan2(worldZ, worldX)) - 90.0);

        // Align to the player's accumulated yRot so that rotationYRot stays
        // in the same 360┬░ range.  Without this, atan2 normalises into
        // ~[-270, 90] while yRot can be any value (e.g. 400┬░ after spinning),
        // causing a ┬▒360┬░ snap in yBob when the returning phase finishes.
        float diff = raw - cameraYaw;
        diff = ((diff % 360f) + 540f) % 360f - 180f;   // normalise to [-180, 180]
        return cameraYaw + diff;
    }

    // ΓöÇΓöÇΓöÇ Helpers ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    private void cancelRotation() {
        if (hasDesiredYaw) {
            RotationManager.get().release(REQUEST_ID);
            hasDesiredYaw = false;
            prevMovementYaw = Float.NaN;
            settling = false;
        }
    }

    private boolean isMoving(Minecraft mc) {
        return mc.options.keyUp.isDown()
            || mc.options.keyDown.isDown()
            || mc.options.keyLeft.isDown()
            || mc.options.keyRight.isDown();
    }

    // ΓöÇΓöÇΓöÇ Swimming rotation control ΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇΓöÇ

    /**
     * Computes swim-specific yaw + pitch from WASD + jump/sneak,
     * forces swim/sprint state, locks the visual body pitch to
     * discrete values (0, ┬▒45, ┬▒90), and writes the rotation.
     */
    private void updateSwimRotation(Minecraft mc, LocalPlayer player) {
        Options opts = mc.options;
        boolean pressJump  = opts.keyJump.isDown();
        boolean pressSneak = opts.keyShift.isDown();
        boolean pressW     = opts.keyUp.isDown();
        boolean pressA     = opts.keyLeft.isDown();
        boolean pressS     = opts.keyDown.isDown();
        boolean pressD     = opts.keyRight.isDown();

        float dirX = 0f, dirZ = 0f;
        if (pressW) dirZ += 1f;
        if (pressS) dirZ -= 1f;
        if (pressA) dirX -= 1f;
        if (pressD) dirX += 1f;
        boolean hasHorizontal = dirX != 0f || dirZ != 0f;
        boolean hasVertical   = pressJump || pressSneak;

        // No input at all ΓåÆ stop swim/sprint, return to standing pose.
        if (!hasHorizontal && !hasVertical) {
            swimmingActive = false;
            cancelRotation();
            return;
        }

        // Force sprint.  Do not force the local swim pose here: the server
        // derives swimming state from its own tick order, and putting the
        // client into the swimming pose early changes local collision and
        // movement before the server agrees, which accumulates into position
        // desync and eventual setback corrections.
        //
        // For vertical-only input (Space/Shift without WASD), we suppress
        // forward input to avoid horizontal drift.  moveRelative() only
        // rotates by yaw ΓÇö forward=1.0 at pitch ┬▒90 still adds 0.02/tick
        // horizontal acceleration, causing the player to drift sideways.
        // Instead we use moveVector.y=0.001 (just above hasForwardImpulse
        // threshold) which produces negligible drift (~0.00002/tick).
        player.setSprinting(true);
        boolean verticalOnly = hasVertical && !hasHorizontal;
        swimmingActive = verticalOnly;

        // Pitch logic:
        //  - Horizontal only (WASD, no jump/sneak): 0  (flat swim)
        //  - Vertical only   (jump/sneak, no WASD): ┬▒90 (straight up/down)
        //  - Both horizontal + vertical:            ┬▒45 (diagonal)
        //  - No keys at all:                         0  (idle horizontal swim)
        float pitch;
        if (hasVertical) {
            boolean up = pressJump && !pressSneak;
            pitch = hasHorizontal ? (up ? -45f : 45f) : (up ? -90f : 90f);
        } else {
            pitch = 0f;
        }

        // Yaw from WASD keys; if no horizontal input, face current camera yaw.
        float yawBase = player.getYRot();
        float yaw = yawBase;
        if (hasHorizontal) {
            double angle = Math.toDegrees(Math.atan2(dirX, dirZ));
            yaw = Mth.wrapDegrees(yawBase + (float) angle);
        }

        desiredYaw = yaw;
        hasDesiredYaw = true;

        // Submit rotation request (instant ΓÇö same reasoning as land rotation).
        RotationManager.get().requestMotionRotation(REQUEST_ID, 1, yaw, pitch);
    }


}
