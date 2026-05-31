package me.hackware.client.systems.modules.categories.render;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * SmoothCamera — exponential low-pass on the rendered camera.
 *
 * <p>Smooths rotation every frame, and additionally smooths camera POSITION through
 * sudden discontinuities (ender pearls, F5 perspective toggle, elytra take-off/landing,
 * respawn, etc.) without adding lag to normal walking. Hooked from CameraMixin.</p>
 */
public class SmoothCamera extends Module {

    private static SmoothCamera INSTANCE;
    public static SmoothCamera get() { return INSTANCE; }

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Integer> strength = addSettings(new NumberSetting<Integer>(
            "Strength", "Higher = smoother / more delay (0–100).", 60).min(0).max(100));
    private final BooleanSetting smoothPitch = addSettings(new BooleanSetting(
            "Smooth Pitch", "Also smooth vertical look (uncheck if you only want yaw smoothed).", true));
    private final BooleanSetting smoothPos = addSettings(new BooleanSetting(
            "Smooth Snaps", "Interpolate camera position through sudden jumps (pearls, F5, elytra).", true));
    private final NumberSetting<Double> snapThreshold = addSettings(new NumberSetting<Double>(
            "Snap Threshold", "Per-frame position jump (blocks) that triggers a smoothing burst.", 0.75)
            .min(0.1).max(10.0).step(0.05));
    private final BooleanSetting teleport = addSettings(new BooleanSetting(
            "Teleport", "teleport", true));

    // ─── Internal smoothing state ────────────────────────────────

    private float lastSmoothYaw = Float.NaN;
    private float lastSmoothPitch = Float.NaN;
    private float outYaw;
    private float outPitch;

    private Vec3 dispPos;       // currently displayed (smoothed) camera position
    private Vec3 prevRawPos;    // last frame's actual camera position
    private Vec3 outPos;

    public SmoothCamera() {
        super("SmoothCamera", "Soft low-pass on the rendered camera.", Category.RENDER);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        resetState();
    }

    /** Reset all smoothing state — call when player is teleported so camera snaps instantly. */
    public void resetState() {
        lastSmoothYaw = Float.NaN;
        lastSmoothPitch = Float.NaN;
        dispPos = null;
        prevRawPos = null;
    }

    /** Called by ClientPacketListenerMixin on server teleport. No-op unless the Teleport setting is enabled. */
    public void onTeleport() {
        if (!teleport.get()) return;
        resetState();
    }

    // ─── Rotation smoothing (called from CameraMixin) ────────────

    /**
     * Computes a smoothed yaw/pitch from the given source angles. Returns true if the caller
     * should overwrite the camera rotation with {@link #getSmoothYaw()} / {@link #getSmoothPitch()}.
     */
    public boolean applySmoothCamera(float yaw, float pitch) {
        if (!isEnabled()) return false;
        int s = strength.get();
        if (s <= 0) return false;

        if (Float.isNaN(lastSmoothYaw)) {
            lastSmoothYaw = yaw;
            lastSmoothPitch = pitch;
            outYaw = yaw;
            outPitch = pitch;
            return false;
        }

        // strength 0..100 -> per-frame blend factor 0.5..0.04 (higher strength = slower)
        float factor = Mth.lerp(s / 100f, 0.5f, 0.04f);

        lastSmoothYaw = Mth.rotLerp(factor, lastSmoothYaw, yaw);
        lastSmoothPitch = lastSmoothPitch + (pitch - lastSmoothPitch) * factor;
        lastSmoothPitch = Mth.clamp(lastSmoothPitch, -90f, 90f);

        outYaw = lastSmoothYaw;
        outPitch = smoothPitch.get() ? lastSmoothPitch : pitch;
        return true;
    }

    public float getSmoothYaw() { return outYaw; }
    public float getSmoothPitch() { return outPitch; }

    // ─── Position smoothing (called from CameraMixin) ────────────

    /**
     * Position smoothing with snap-detection: under normal movement the camera tracks
     * the real position with zero lag (so walking/strafing feel native), but when a sudden
     * jump is detected (pearl teleport, F5 perspective toggle, elytra take-off/land,
     * respawn) the displayed position lags behind and lerps toward the real one over a
     * handful of frames, smoothing the transition.
     *
     * @return true if the caller should overwrite the camera position with {@link #getSmoothPos()}
     */
    public boolean applySmoothPosition(double rx, double ry, double rz) {
        if (!isEnabled() || !smoothPos.get()) return false;
        int s = strength.get();
        if (s <= 0) return false;

        Vec3 raw = new Vec3(rx, ry, rz);

        if (prevRawPos == null) {
            prevRawPos = raw;
            dispPos = raw;
            outPos = raw;
            return false;
        }

        double threshold = snapThreshold.get();
        double frameJump = raw.distanceTo(prevRawPos);
        double dispGap = dispPos.distanceTo(raw);

        // Per-frame blend factor (slightly faster than rotation so position settles quicker).
        float factor = Mth.lerp(s / 100f, 0.6f, 0.08f);

        if (frameJump > threshold || dispGap > threshold) {
            // We're either entering or already inside a smoothing burst.
            dispPos = new Vec3(
                    Mth.lerp(factor, dispPos.x, raw.x),
                    Mth.lerp(factor, dispPos.y, raw.y),
                    Mth.lerp(factor, dispPos.z, raw.z)
            );
            // Snap once we're close enough so we don't infinitely chase a sub-pixel gap.
            if (dispPos.distanceTo(raw) < 0.02) dispPos = raw;
        } else {
            // Normal motion — track exactly, zero added latency.
            dispPos = raw;
        }

        prevRawPos = raw;
        outPos = dispPos;
        return !outPos.equals(raw);
    }

    public Vec3 getSmoothPos() { return outPos; }
}
