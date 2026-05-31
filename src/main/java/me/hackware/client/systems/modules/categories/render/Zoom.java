package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.input.MouseScrollEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
/**
 * Zoom — adjusts the camera FOV to zoom in.
 * <p>
 * When enabled the FOV is overridden to the configured <b>Default Zoom</b>.
 * If <b>Scroll Zoom</b> is on, the player can scroll to increase or decrease
 * the zoom level while the module is active.
 */
public class Zoom extends Module {

    /* ─── singleton accessor (used by GameRendererMixin) ─── */
    private static Zoom INSTANCE;

    public static Zoom get() { return INSTANCE; }

    /* ─── settings ─── */

    public final NumberSetting<Float> defaultZoom = addSettings(new NumberSetting<Float>("FOV", "FOV when zoom is first activated (degrees).", 30.0f).range(1.0f, 120.0f).step(1.0f));
    public final SettingGroup scrollZoom = addSettings(new SettingGroup("Scroll", "Scroll to adjust zoom level while active.").toggleable().defaultValue(true));
    public final NumberSetting<Float> scrollSensitivity = scrollZoom.addSettings(new NumberSetting<Float>("Sensitivity", "Zoom percentage per scroll tick.", 10.0f).range(1.0f, 50.0f).step(1.0f));

    /* ─── internal state ─── */

    /** Target FOV (degrees), adjusted by scroll. Reset to defaultZoom on enable. */
    private float targetFov;

    /* ─── constructor ─── */

    public Zoom() {
        super("Zoom", "Adjusts camera FOV to zoom in", Category.RENDER);
        INSTANCE = this;
    }

    /* ─── lifecycle ─── */

    @Override
    protected void onEnable() {
        targetFov = defaultZoom.get();
    }

    @Override
    protected void onDisable() {
        // nothing special — GameRendererMixin stops applying override
    }

    /* ─── scroll handling ─── */

    @SubscribeEvent
    private void onScroll(MouseScrollEvent event) {
        if (!scrollZoom.get()) return;
        // No screen open — the player is looking at the world
        if (Minecraft.getInstance().screen != null) return;

        // Exponential zoom: each scroll tick scales FOV by a percentage,
        // so steps get smaller the closer you are to 0.
        float scale = 1.0f - ((float) event.getVertical() * scrollSensitivity.get() * 0.01f);
        float maxFov = Minecraft.getInstance().options.fov().get().floatValue();
        targetFov = Mth.clamp(targetFov * scale, 1.0f, maxFov);
        event.cancel();
    }

    /* ─── FOV provider (called from GameRendererMixin) ─── */

    /**
     * Returns the zoom-modified FOV for the current frame, applying smooth
     * interpolation if enabled.
     *
     * @param vanillaFov the FOV that vanilla would normally use
     * @param partialTick fractional tick for interpolation
     * @return the adjusted FOV
     */
    public float getZoomFov(float vanillaFov, float partialTick) {
        return Math.min(targetFov, vanillaFov);
    }

    /**
     * Whether the zoom is currently overriding the FOV.
     */
    public boolean isActive() {
        return isEnabled();
    }
}
