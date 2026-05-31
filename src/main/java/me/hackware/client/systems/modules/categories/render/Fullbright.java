package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;

/**
 * Fullbright — various methods to see in the dark.
 * <ul>
 *   <li><b>Gamma</b> — overrides the lightmap gamma input without mutating options.</li>
 *   <li><b>Potion</b> — applies client-side night vision.</li>
 *   <li><b>Luminance</b> — overrides light-engine values for minimum light.</li>
 * </ul>
 */
public class Fullbright extends Module {

    /* ─── singleton accessor (used by mixins) ─── */
    private static Fullbright INSTANCE;

    public static Fullbright get() {
        return INSTANCE;
    }

    /* ─── enums ─── */

    public enum Mode { GAMMA, POTION, LUMINANCE }

    /* ─── settings ─── */

    public final EnumSetting<Mode> mode = addSettings(
            new EnumSetting<Mode>("Mode").defaultValue(Mode.GAMMA));

    public final EnumSetting<LightLayer> lightType = addSettings(
            new EnumSetting<LightLayer>("Light Type")
                    .defaultValue(LightLayer.BLOCK)
                    .visible(() -> mode.get() == Mode.LUMINANCE)
                    .description("Which light layer to override."));

    public final NumberSetting<Integer> minimumLightLevel = addSettings(
            new NumberSetting<Integer>("Min Light Level", "Minimum light value for the luminance mode.", 8)
                    .range(0, 15).step(1)
                    .visible(() -> mode.get() == Mode.LUMINANCE));

    /* ─── internal state ─── */

    private static final Minecraft mc = Minecraft.getInstance();
    private static final double GAMMA_OVERRIDE = 16.0;

    /* ─── constructor ─── */

    public Fullbright() {
        super("Fullbright", "See in the dark", Category.RENDER);
        INSTANCE = this;
    }

    /* ─── lifecycle ─── */

    @Override
    protected void onEnable() {
        if (mode.get() == Mode.LUMINANCE) {
            if (mc.levelRenderer != null) mc.levelRenderer.allChanged();
        }
    }

    @Override
    protected void onDisable() {
        if (mode.get() == Mode.POTION && mc.player != null) {
            mc.player.removeEffect(MobEffects.NIGHT_VISION);
        }
        if (mode.get() == Mode.LUMINANCE && mc.levelRenderer != null) {
            mc.levelRenderer.allChanged();
        }
    }

    /* ─── tick handler ─── */

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (mode.get() == Mode.POTION) {
            if (mc.player == null) return;
            mc.player.addEffect(
                    new MobEffectInstance(MobEffects.NIGHT_VISION, 260, 0, false, false, false));
        }
    }

    /* ─── public accessors (called from mixins) ─── */

    /**
     * Returns the minimum light level to use for the given layer,
     * or {@code -1} if this module should not override lighting.
     */
    public int getLuminance(LightLayer layer) {
        if (!isEnabled() || mode.get() != Mode.LUMINANCE) return -1;
        if (lightType.get() == layer) return minimumLightLevel.get();
        return -1;
    }

    /**
     * Returns a gamma override for Gamma mode, or {@code -1} if
     * this module should not override gamma.
     */
    public double getGamma() {
        if (!isEnabled() || mode.get() != Mode.GAMMA) return -1;
        return GAMMA_OVERRIDE;
    }
}
