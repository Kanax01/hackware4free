package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Changes / locks the player's yaw and pitch.
 * <ul>
 *   <li><b>Simple</b> — locks to a specific angle you set.</li>
 *   <li><b>Smart</b> — snaps to the nearest cardinal direction
 *       (45° steps for yaw, 30° steps for pitch).</li>
 *   <li><b>None</b> — that axis is not locked.</li>
 * </ul>
 * When <i>Unlock Camera</i> is enabled the camera can freelook
 * independently while your player body stays locked.
 */
public class RotationLock extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Enum ────────────────────────────────────────────────────

    public enum LockMode { Smart, Simple, None }

    // ─── Settings — General ──────────────────────────────────────

    private final BooleanSetting unlockCamera = addSettings(
        new BooleanSetting("Unlock Camera",
            "Allows free camera movement while rotation lock is active.", true)
    );

    // ─── Settings — Yaw ──────────────────────────────────────────

    private final EnumSetting<LockMode> yawLockMode = addSettings(
        new EnumSetting<>("Yaw Lock Mode",
            "The way in which your yaw is locked.", LockMode.Simple)
    );

    private final NumberSetting<Float> yawAngle = addSettings(
        new NumberSetting<>("Yaw Angle", "Yaw angle in degrees.", 0.0f)
            .min(0.0f).max(360.0f).step(1.0f)
            .visible(() -> yawLockMode.get() == LockMode.Simple)
    );

    // ─── Settings — Pitch ────────────────────────────────────────

    private final EnumSetting<LockMode> pitchLockMode = addSettings(
        new EnumSetting<>("Pitch Lock Mode",
            "The way in which your pitch is locked.", LockMode.Simple)
    );

    private final NumberSetting<Float> pitchAngle = addSettings(
        new NumberSetting<>("Pitch Angle", "Pitch angle in degrees.", 0.0f)
            .min(-90.0f).max(90.0f).step(1.0f)
            .visible(() -> pitchLockMode.get() == LockMode.Simple)
    );

    // ─── Freelook camera state (written by EntityMixin, read by CameraMixin) ─

    public float cameraYaw;
    public float cameraPitch;

    // ─── Constructor ─────────────────────────────────────────────

    public RotationLock() {
        super("RotationLock", "Changes/locks your yaw and pitch.", Category.PLAYER);
    }

    // ─── Singleton accessor (for mixins) ─────────────────────────

    public static RotationLock get() {
        return ModuleManager.get().getModule("RotationLock")
            .map(m -> (RotationLock) m)
            .orElse(null);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        LocalPlayer player = mc.player;
        if (player != null) {
            cameraYaw = player.getYRot();
            cameraPitch = player.getXRot();
        }
        onTick(null);
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(TickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null) return;

        // When freelook is off (or nothing is locked) keep camera in sync
        if (!unlockCamera.get() || !isRotationLocked()) {
            cameraYaw = player.getYRot();
            cameraPitch = player.getXRot();
        }

        switch (yawLockMode.get()) {
            case Simple -> setYawAngle(yawAngle.get());
            case Smart  -> setYawAngle(getSmartYawDirection());
            case None   -> {}
        }

        switch (pitchLockMode.get()) {
            case Simple -> player.setXRot(pitchAngle.get());
            case Smart  -> player.setXRot(getSmartPitchDirection());
            case None   -> {}
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private float getSmartYawDirection() {
        return Math.round((mc.player.getYRot() + 1f) / 45f) * 45f;
    }

    private float getSmartPitchDirection() {
        return Math.round((mc.player.getXRot() + 1f) / 30f) * 30f;
    }

    private void setYawAngle(float yaw) {
        mc.player.setYRot(yaw);
        mc.player.yHeadRot = yaw;
        mc.player.yBodyRot = yaw;
    }

    /**
     * Whether the freelook camera is currently unlocked and rotation is active.
     * Used by CameraMixin and EntityMixin.
     */
    public boolean cameraUnlocked() {
        return isEnabled() && unlockCamera.get() && isRotationLocked();
    }

    private boolean isRotationLocked() {
        return yawLockMode.get() != LockMode.None || pitchLockMode.get() != LockMode.None;
    }
}
