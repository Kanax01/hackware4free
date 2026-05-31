package me.hackware.api.manager;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.BuildConstants;
import me.hackware.dev.ManagerDebugFeed;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.Rotations;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Single-slot rotation manager.
 *
 * <p>Modules submit a rotation each tick they want to be active. Higher
 * {@code priority} replaces a lower-priority active request. The active
 * request lives for one tick &mdash; the owner must re-submit each tick
 * to keep it active. There is no queue, no suppliers, no instant flag.</p>
 *
 * <p>Three submission entry points:</p>
 * <ul>
 *   <li>{@link #requestRotation(String, double, float, float)} &mdash; uses the
 *       global mode from the {@code Rotations} settings module.</li>
 *   <li>{@link #requestMotionRotation(String, double, float, float)} &mdash; forces
 *       MOTION (rotation piggy-backs on the next vanilla {@code sendPosition}
 *       packet so movement physics see the spoofed yaw).</li>
 *   <li>{@link #requestSilentRotation(String, double, float, float)} &mdash; forces
 *       SILENT: an extra {@code ServerboundMovePlayerPacket.PosRot} is sent
 *       immediately so the server validates following action packets against
 *       the spoofed angles. The next vanilla {@code sendPosition} naturally
 *       restores the real client rotation.</li>
 * </ul>
 *
 * <p>Smoothing is purely a client-side visual effect: when the
 * {@link Rotations#isSmoothCamera() Smooth Camera} setting is on, the
 * player's visible camera lerps toward the active MOTION target by a
 * configurable degrees-per-tick step. The packet always carries the full
 * target value &mdash; the server sees the rotation as instant.</p>
 */
public final class RotationManager {

    // ─── Singleton ───────────────────────────────────────────────

    private static final RotationManager INSTANCE = new RotationManager();

    public static RotationManager get() {
        return INSTANCE;
    }

    private RotationManager() {}

    private boolean initialized = false;

    public void init() {
        if (initialized) return;
        initialized = true;
        EventBus.get().register(this);
    }

    // ─── Active request ──────────────────────────────────────────

    /** Single active rotation slot &mdash; null when no module owns rotation. */
    private Request active = null;

    /** Tick counter incremented at the start of every PreTickEvent. */
    private int currentTick = 0;

    /** Snapshot of the player's real yaw at the start of this tick. */
    private float realYaw = 0f, realPitch = 0f;

    /** Last yaw / pitch the server actually saw (updated on every send). */
    private float serverYaw = 0f, serverPitch = 0f;

    /** Last position the server actually saw (updated on every send). */
    private double lastSentX, lastSentY, lastSentZ;
    private float lastSentYaw, lastSentPitch;
    private boolean lastSentOnGround;

    /** Last pre-jitter silent target we dispatched, for same-target de-dup. */
    private float lastSilentTargetYaw = Float.NaN, lastSilentTargetPitch = Float.NaN;
    private final java.util.Random silentJitter = new java.util.Random();

    /** Tick of the most recent silent PosRot send; used to cap to 1/tick. */
    private int lastSilentSendTick = Integer.MIN_VALUE;

    /**
     * Max absolute jitter (degrees) added to silent rotation packets.
     * Tiny enough that hit raycasts remain within tolerance, large enough
     * that two back-to-back packets are never bit-identical (defeats
     * Grim's AimDuplicateLook pattern detection).
     */
    private static final float SILENT_JITTER = 0.04f;
    private static final float SILENT_SKIP_TOLERANCE = 0.1f;

    private static final class Request {
        final String id;
        final double priority;
        final float yaw, pitch;
        final boolean silent;
        int tickSubmitted;

        Request(String id, double priority, float yaw, float pitch, boolean silent, int tick) {
            this.id = id;
            this.priority = priority;
            this.yaw = yaw;
            this.pitch = Mth.clamp(pitch, -90f, 90f);
            this.silent = silent;
            this.tickSubmitted = tick;
        }
    }

    // ─── Submission API ──────────────────────────────────────────

    /**
     * Submit a rotation using the global mode from the {@code Rotations}
     * settings module (defaults to MOTION if the module is missing).
     *
     * @return {@code true} if accepted (took the active slot), {@code false}
     *         if a higher-priority request already owns the slot this tick.
     */
    public boolean requestRotation(String id, double priority, float yaw, float pitch) {
        return submit(id, priority, yaw, pitch, isGlobalSilent());
    }

    /** Force MOTION mode &mdash; rotation is applied via vanilla {@code sendPosition}. */
    public boolean requestMotionRotation(String id, double priority, float yaw, float pitch) {
        return submit(id, priority, yaw, pitch, false);
    }

    /**
     * Force SILENT mode &mdash; an extra {@code PosRot} packet is sent
     * immediately so following action packets validate against the spoofed
     * angles. The next vanilla {@code sendPosition} restores the real yaw.
     */
    public boolean requestSilentRotation(String id, double priority, float yaw, float pitch) {
        return submit(id, priority, yaw, pitch, true);
    }

    private boolean submit(String id, double priority, float yaw, float pitch, boolean silent) {
        // Same id always wins (re-submission). Otherwise strictly higher priority wins.
        if (active != null && !active.id.equals(id) && priority < active.priority) {
            return false;
        }

        Request req = new Request(id, priority, yaw, pitch, silent, currentTick);
        active = req;

        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logRotation("submit", id, priority, yaw, pitch, silent ? "SILENT" : "MOTION");
        }

        if (silent) {
            performSilent(req);
        }
        return true;
    }

    /**
     * Explicitly release the active request if it is owned by {@code id}.
     * Modules normally don't need this &mdash; just stop re-submitting.
     */
    public void release(String id) {
        if (active != null && active.id.equals(id)) {
            if (BuildConstants.DEV_BUILD) {
                ManagerDebugFeed.get().logRotationRelease(id);
            }
            active = null;
        }
    }

    // ─── State queries ───────────────────────────────────────────

    /** Whether any rotation request is currently active. */
    public boolean isRotating() {
        return active != null;
    }

    /** Whether the active request is in MOTION mode. */
    public boolean isMotionActive() {
        return active != null && !active.silent;
    }

    /** Whether the active request is in SILENT mode. */
    public boolean isSilentActive() {
        return active != null && active.silent;
    }

    /** The id of the active request, or {@code null}. */
    public String getActiveId() {
        return active == null ? null : active.id;
    }

    /** The priority of the active request, or {@code Double.NEGATIVE_INFINITY}. */
    public double getActivePriority() {
        return active == null ? Double.NEGATIVE_INFINITY : active.priority;
    }

    /**
     * Current rotation target yaw &mdash; the angle that gets sent in the next
     * packet. Returns the real client yaw when no request is active.
     */
    public float getYaw() {
        return active != null ? active.yaw : realYaw;
    }

    /**
     * Current rotation target pitch &mdash; clamped to [-90, 90]. Returns the
     * real client pitch when no request is active.
     */
    public float getPitch() {
        return active != null ? active.pitch : realPitch;
    }

    /** The player's real (un-spoofed) yaw at the start of this tick. */
    public float getRealYaw() {
        return realYaw;
    }

    /** The player's real (un-spoofed) pitch at the start of this tick. */
    public float getRealPitch() {
        return realPitch;
    }

    /** The yaw the server most recently saw. */
    public float getServerYaw() {
        return serverYaw;
    }

    /** The pitch the server most recently saw. */
    public float getServerPitch() {
        return serverPitch;
    }

    // ─── Server position tracking (callers: BlockPlacementManager etc.) ─

    public double getLastSentX() { return lastSentX; }
    public double getLastSentY() { return lastSentY; }
    public double getLastSentZ() { return lastSentZ; }
    public float getLastSentYaw() { return lastSentYaw; }
    public float getLastSentPitch() { return lastSentPitch; }
    public boolean getLastSentOnGround() { return lastSentOnGround; }

    // ─── Per-tick driver ─────────────────────────────────────────

    /**
     * Runs at the very start of every tick &mdash; before any module's tick
     * handler has had a chance to (re)submit. We snapshot the real rotation
     * here so {@link #getRealYaw()} reflects the user's current intent, and
     * we expire any active request that was submitted in a previous tick
     * (the owner failed to re-submit).
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    private void onPreTickFirst(PreTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            realYaw = mc.player.getYRot();
            realPitch = mc.player.getXRot();
        }

        // Expire request the tick after it stopped being re-submitted.
        if (active != null && active.tickSubmitted < currentTick) {
            if (BuildConstants.DEV_BUILD) {
                ManagerDebugFeed.get().logRotationExpired(active.id);
            }
            active = null;
        }

        currentTick++;
    }

    /**
     * Runs after every other module's PreTick handler so any request they
     * submitted is in the slot. If smoothing is on and an active MOTION
     * request exists, lerp the visible camera toward the target.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    private void onPreTickLast(PreTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (active == null || active.silent) return;

        Rotations cfg = getRotationsConfig();
        if (cfg == null || !cfg.isSmoothCamera()) return;

        float yawStep = cfg.getSmoothYawStep();
        float pitchStep = cfg.getSmoothPitchStep();

        float curYaw = mc.player.getYRot();
        float curPitch = mc.player.getXRot();

        float yawDiff = Mth.wrapDegrees(active.yaw - curYaw);
        float pitchDiff = active.pitch - curPitch;

        float newYaw = curYaw + Mth.clamp(yawDiff, -yawStep, yawStep);
        float newPitch = curPitch + Mth.clamp(pitchDiff, -pitchStep, pitchStep);

        mc.player.setYRot(newYaw);
        mc.player.setXRot(Mth.clamp(newPitch, -90f, 90f));
    }

    // ─── Packet tracking ─────────────────────────────────────────

    /**
     * Tracks every outgoing movement packet so {@link #getLastSentX()} etc.
     * always reflect what the server last saw &mdash; regardless of who sent
     * the packet (vanilla {@code sendPosition}, our silent dispatch, or
     * other systems). Also handles incoming teleports.
     */
    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (event.isCancelled()) return;

        if (event.isSend() && event.getPacket() instanceof ServerboundMovePlayerPacket pkt) {
            if (pkt.hasPosition()) {
                lastSentX = pkt.getX(lastSentX);
                lastSentY = pkt.getY(lastSentY);
                lastSentZ = pkt.getZ(lastSentZ);
            }
            if (pkt.hasRotation()) {
                lastSentYaw = pkt.getYRot(lastSentYaw);
                lastSentPitch = pkt.getXRot(lastSentPitch);
                serverYaw = lastSentYaw;
                serverPitch = lastSentPitch;
            }
            lastSentOnGround = pkt.isOnGround();
            return;
        }

        if (event.isReceive() && event.getPacket() instanceof ClientboundPlayerPositionPacket pkt) {
            PositionMoveRotation change = pkt.change();
            Set<Relative> rel = pkt.relatives();
            Vec3 pos = change.position();

            lastSentX = rel.contains(Relative.X) ? lastSentX + pos.x : pos.x;
            lastSentY = rel.contains(Relative.Y) ? lastSentY + pos.y : pos.y;
            lastSentZ = rel.contains(Relative.Z) ? lastSentZ + pos.z : pos.z;
            lastSentYaw = rel.contains(Relative.Y_ROT) ? lastSentYaw + change.yRot() : change.yRot();
            lastSentPitch = rel.contains(Relative.X_ROT) ? lastSentPitch + change.xRot() : change.xRot();

            serverYaw = lastSentYaw;
            serverPitch = lastSentPitch;

            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                lastSentOnGround = mc.player.onGround();
            }
        }
    }

    // ─── Silent dispatch ─────────────────────────────────────────

    /**
     * Send an extra {@code ServerboundMovePlayerPacket.PosRot} immediately
     * carrying the request's target angles plus the last known position.
     * The server now validates following action packets against the spoofed
     * angles. The next vanilla {@code sendPosition} naturally restores
     * the real rotation.
     */
    private void performSilent(Request req) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return;

        // Cap at one silent PosRot per game tick. Sending multiple movement
        // packets per tick on top of vanilla's send breaks the server's
        // expected movement-packet budget (Grim Timer flag).
        // Subsequent same-tick actions still validate against the rotation
        // already sent this tick.
        if (lastSilentSendTick == currentTick) return;

        // Skip if the *target* angles already match what we just dispatched
        // AND the server still has a close angle (vanilla sendPosition hasn't
        // restored real rotation). Prevents same-target spam in a single tick.
        if (!Float.isNaN(lastSilentTargetYaw)) {
            float dTargetYaw = Mth.wrapDegrees(req.yaw - lastSilentTargetYaw);
            float dTargetPitch = req.pitch - lastSilentTargetPitch;
            if (Math.abs(dTargetYaw) < SILENT_SKIP_TOLERANCE
                    && Math.abs(dTargetPitch) < SILENT_SKIP_TOLERANCE) {
                float dSrvYaw = Mth.wrapDegrees(req.yaw - serverYaw);
                float dSrvPitch = req.pitch - serverPitch;
                if (Math.abs(dSrvYaw) < SILENT_SKIP_TOLERANCE
                        && Math.abs(dSrvPitch) < SILENT_SKIP_TOLERANCE) {
                    return;
                }
            }
        }

        // Apply micro-jitter so no two outbound PosRot packets are bit-identical.
        float jitterY = (silentJitter.nextFloat() - 0.5f) * 2f * SILENT_JITTER;
        float jitterP = (silentJitter.nextFloat() - 0.5f) * 2f * SILENT_JITTER;
        float sendYaw = req.yaw + jitterY;
        float sendPitch = Mth.clamp(req.pitch + jitterP, -90f, 90f);

        lastSilentTargetYaw = req.yaw;
        lastSilentTargetPitch = req.pitch;
        lastSilentSendTick = currentTick;

        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logSilentDispatch(req.id, sendYaw, sendPitch, lastSentX, lastSentY, lastSentZ);
        }
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                lastSentX, lastSentY, lastSentZ,
                sendYaw, sendPitch,
                lastSentOnGround,
                mc.player.horizontalCollision
        ));
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private static boolean isGlobalSilent() {
        Rotations cfg = getRotationsConfig();
        return cfg != null && cfg.getRotationMode() == Rotations.RotationMode.SILENT;
    }

    private static Rotations getRotationsConfig() {
        return ModuleManager.get().getModule("Rotations")
                .map(m -> (Rotations) m)
                .orElse(null);
    }
}
