package me.hackware.client.systems.modules.settings.groups;

import java.util.function.BooleanSupplier;

import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

public class TracerSettings extends SettingGroup {

    public final NumberSetting<Integer> tracerOpacity = addSettings(new NumberSetting<Integer>("Opacity", "The transparency of the tracer lines", 40).min(0).max(255));

    public final NumberSetting<Integer> tracerRange = addSettings(new NumberSetting<Integer>("Range", "The maximum distance to draw tracers", 384).min(1).max(512));

    public final NumberSetting<Float> tracerWidth = addSettings(new NumberSetting<Float>("Width", "The width of the tracer lines", 1.5f).min(0.5f).max(5.0f).step(0.5f));

    public TracerSettings() {
        super("Tracers", "Settings for storage ESP tracers");
        toggleable(true);
    }

    public TracerSettings visible(BooleanSupplier visible) {
        super.visible(visible);
        return this;
    }



}
