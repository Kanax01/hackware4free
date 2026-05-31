package me.hackware.client.systems.modules.categories.render;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.input.MouseScrollEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * Allows independent camera rotation in third person.
 * <ul>
 *   <li><b>Player</b> mode — mouse moves the camera, player body stays still.</li>
 *   <li><b>Camera</b> mode — arrow keys move the player rotation, camera follows mouse.</li>
 * </ul>
 */
public class FreeLook extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Settings — General ──────────────────────────────────────

    public final EnumSetting<Mode> mode = addSettings(
        new EnumSetting<>("Mode", "Which entity to rotate.", Mode.Player)
    );

    public final BooleanSetting togglePerspective = addSettings(
        new BooleanSetting("Toggle Perspective",
            "Changes your perspective to third person on toggle.", true)
    );

    public final NumberSetting<Double> cameraDistance = addSettings(
        new NumberSetting<>("Camera Distance", "The distance the third person camera is from the player.", 4.0)
            .min(0.0).max(50.0).step(0.1)
    );

    public final BooleanSetting scrollZoom = addSettings(
        new BooleanSetting("Scroll Zoom",
            "Scroll wheel adjusts camera distance.", true)
    );

    public final NumberSetting<Double> scrollSensitivity = addSettings(
        new NumberSetting<>("Scroll Sensitivity", "Sensitivity of the scroll wheel when changing camera distance.", 1.0)
            .min(0.01).max(10.0).step(0.01).visible(scrollZoom::get)
    );

    public final BooleanSetting arrowControl = addSettings(
        new BooleanSetting("Arrow Control",
            "Arrow keys rotate the player body while freelook is active.", true)
    );

    public final NumberSetting<Double> arrowSpeed = addSettings(
        new NumberSetting<>("Arrow Speed", "How fast arrow keys rotate the player.", 3.0)
            .min(0.1).max(15.0).step(0.1).visible(arrowControl::get)
    );

    public final BooleanSetting noClip = addSettings(
        new BooleanSetting("NoClip",
            "Camera passes through walls.", true)
    );

    // ─── State ───────────────────────────────────────────────────

    public float cameraYaw;
    public float cameraPitch;
    public float extraDistance;

    private CameraType prePerspective;

    // ─── Constructor ─────────────────────────────────────────────

    public FreeLook() {
        super("FreeLook", "Allows more rotation options in third person.", Category.RENDER);
    }

    // ─── Singleton accessor (for mixins) ─────────────────────────

    public static FreeLook get() {
        return ModuleManager.get().getModule("FreeLook")
            .map(m -> (FreeLook) m)
            .orElse(null);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        if (mc.player == null) return;
        cameraYaw = mc.player.getYRot();
        cameraPitch = mc.player.getXRot();
        extraDistance = (float) (cameraDistance.get() - 4.0);
        prePerspective = mc.options.getCameraType();

        if (prePerspective != CameraType.THIRD_PERSON_BACK && togglePerspective.get()) {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }
    }

    @Override
    protected void onDisable() {
        if (mc.options.getCameraType() != prePerspective && togglePerspective.get()) {
            mc.options.setCameraType(prePerspective);
        }
    }

    // ─── Query helpers (used by mixins) ──────────────────────────

    /**
     * True when the module is in Player mode and third person back is active —
     * mouse should move the camera, not the player.
     */
    public boolean playerMode() {
        return isEnabled()
            && mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK
            && mode.get() == Mode.Player;
    }

    /**
     * True when the module is in Camera mode — arrow keys move the player.
     */
    public boolean cameraMode() {
        return isEnabled() && mode.get() == Mode.Camera;
    }

    // ─── Scroll zoom ───────────────────────────────────────────

    @SubscribeEvent
    private void onScroll(MouseScrollEvent event) {
        if (!scrollZoom.get()) return;
        if (mc.screen != null) return;
        if (mc.options.getCameraType() == CameraType.FIRST_PERSON) return;

        if (scrollSensitivity.get() > 0) {
            double total = 4.0 + extraDistance;
            total -= event.getVertical() * 0.25 * (scrollSensitivity.get() * total);
            if (total < 0) total = 0;
            extraDistance = (float) (total - 4.0);
            event.cancel();
        }
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (mc.player == null) return;

        if (playerMode() && arrowControl.get() && mc.screen == null) {
            float speed = arrowSpeed.get().floatValue();

            if (InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_LEFT))
                mc.player.setYRot(mc.player.getYRot() - speed);
            if (InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_RIGHT))
                mc.player.setYRot(mc.player.getYRot() + speed);
            if (InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_UP))
                mc.player.setXRot(mc.player.getXRot() - speed);
            if (InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_DOWN))
                mc.player.setXRot(mc.player.getXRot() + speed);
        }

        mc.player.setXRot(Mth.clamp(mc.player.getXRot(), -90, 90));
        cameraPitch = Mth.clamp(cameraPitch, -90, 90);
    }

    // ─── Mode enum ───────────────────────────────────────────────

    public enum Mode {
        Player,
        Camera
    }
}
