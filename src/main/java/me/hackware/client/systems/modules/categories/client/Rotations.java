package me.hackware.client.systems.modules.categories.client;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

/**
 * Global rotation settings consumed by {@code RotationManager}.
 * <ul>
 *   <li><b>MOTION</b> &mdash; rotations piggyback on vanilla {@code sendPosition}
 *       packets so movement physics see the spoofed yaw.</li>
 *   <li><b>SILENT</b> &mdash; rotations are sent as an extra {@code PosRot}
 *       packet immediately so following action packets validate against the
 *       spoofed angles. The next vanilla {@code sendPosition} restores the
 *       real rotation.</li>
 * </ul>
 *
 * <p>Smoothing is purely a client-side visual effect on the camera. The
 * outgoing packet always carries the full target value &mdash; the server
 * sees the rotation as instant.</p>
 */
public class Rotations extends Module {

    public enum RotationMode { MOTION, SILENT }

    public final EnumSetting<RotationMode> mode =
            addSettings(new EnumSetting<>("Mode", "Default rotation mode for requestRotation()", RotationMode.MOTION));

    public final BooleanSetting smoothCamera =
            addSettings(new BooleanSetting("Smooth Camera", "Animate the visible camera toward MOTION-mode targets instead of leaving it untouched. Server still sees the rotation as instant.", false));

    public final NumberSetting<Float> smoothYawStep =
            addSettings(new NumberSetting<>("Yaw Step", "Maximum visible yaw change per tick when Smooth Camera is on (degrees).", 22.0f)
                    .min(1.0f).max(180.0f).step(1.0f)
                    .visible(smoothCamera::get));

    public final NumberSetting<Float> smoothPitchStep =
            addSettings(new NumberSetting<>("Pitch Step", "Maximum visible pitch change per tick when Smooth Camera is on (degrees).", 10.0f)
                    .min(1.0f).max(90.0f).step(1.0f)
                    .visible(smoothCamera::get));

    public final BooleanSetting moveFix =
            addSettings(new BooleanSetting("Move Fix", "Compensate WASD input so movement direction matches the spoofed yaw.", true));

    public Rotations() {
        super("Rotations", "Global rotation settings.", Category.CLIENT);
    }

    @Override
    public boolean isAlwaysEnabled() { return true; }

    // ─── Getters ─────────────────────────────────────────────────

    public RotationMode getRotationMode() { return mode.get(); }
    public boolean isSmoothCamera() { return smoothCamera.get(); }
    public float getSmoothYawStep() { return smoothYawStep.get(); }
    public float getSmoothPitchStep() { return smoothPitchStep.get(); }
    public boolean isMoveFixEnabled() { return moveFix.get(); }
}
