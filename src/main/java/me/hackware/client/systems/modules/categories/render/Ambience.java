package me.hackware.client.systems.modules.categories.render;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

/**
 * Ambience — customise environment colors and atmosphere.
 * <ul>
 *   <li><b>Sky</b> — override sky color, cloud color, sunrise/sunset tint.</li>
 *   <li><b>Lighting</b> — tint the lightmap (block + sky light) with a chosen color.</li>
 *   <li><b>Fog</b> — override fog color and start/end distances.</li>
 * </ul>
 */
public class Ambience extends Module {

    /* ─── singleton accessor (used by mixins) ─── */
    private static Ambience INSTANCE;

    public static Ambience get() { return INSTANCE; }

    /* ─── Sky group ─── */

    private final SettingGroup sky = addSettings(
            new SettingGroup("Sky", "Override sky-related colors.").toggleable().defaultValue(false));

    private final ColorSetting skyColor = sky.addSettings(
            new ColorSetting("Sky Color", "Replacement color for the sky.", 0x78A7FF));

    private final ColorSetting cloudColor = sky.addSettings(
            new ColorSetting("Cloud Color", "Replacement color for clouds.", 0xFFFFFF).alpha().defaultAlpha(0xCC));

    private final ColorSetting sunriseColor = sky.addSettings(
            new ColorSetting("Sunrise/Sunset Color", "Override sunrise/sunset horizon tint.", 0xFFA040).alpha().defaultAlpha(0xFF).toggleable().defaultEnabled(false));

    /* ─── Lighting group ─── */

    private final SettingGroup lighting = addSettings(
            new SettingGroup("Lighting", "Tint the in-world lightmap.").toggleable().defaultValue(false));

    private final ColorSetting lightingColor = lighting.addSettings(
            new ColorSetting("Lighting Color", "Multiplicative tint applied to the lightmap.", 0xFFE0B0));

    private final NumberSetting<Double> lightingStrength = lighting.addSettings(
            new NumberSetting<Double>("Strength", "How strongly the tint is mixed in (0 = none, 1 = full).", 0.75)
                    .range(0.0, 1.0).step(0.05));

    /* ─── Fog group ─── */

    private final SettingGroup fog = addSettings(
            new SettingGroup("Fog", "Custom fog color and distances.").toggleable().defaultValue(false));

    private final ColorSetting fogColor = fog.addSettings(
            new ColorSetting("Fog Color", "Replacement fog color.", 0x202830));

    private final NumberSetting<Double> fogStart = fog.addSettings(
            new NumberSetting<Double>("Fog Start", "Distance (blocks) where fog begins.", 8.0)
                    .range(0.0, 512.0).step(1.0));

    private final NumberSetting<Double> fogEnd = fog.addSettings(
            new NumberSetting<Double>("Fog End", "Distance (blocks) where fog reaches full opacity.", 64.0)
                    .range(1.0, 1024.0).step(1.0));

    public Ambience() {
        super("Ambience", "Customise environment colors and atmosphere.", Category.RENDER);
        INSTANCE = this;
    }

    /* ─── accessors for mixins ─── */

    public boolean skyEnabled()      { return isEnabled() && sky.get(); }
    public boolean lightingEnabled() { return isEnabled() && lighting.get(); }
    public boolean fogEnabled()      { return isEnabled() && fog.get(); }

    public int  getSkyColor()        { return skyColor.get(); }
    public int  getCloudColor()      { return cloudColor.toARGB(); }
    public boolean overrideSunrise() { return sunriseColor.isEnabled(); }
    public int  getSunriseColor()    { return sunriseColor.toARGB(); }

    public int    getLightingColor()    { return lightingColor.get(); }
    public double getLightingStrength() { return lightingStrength.get(); }

    public int    getFogColor() { return fogColor.get(); }
    public float  getFogStart() { return fogStart.get().floatValue(); }
    public float  getFogEnd()   { return fogEnd.get().floatValue(); }
}
