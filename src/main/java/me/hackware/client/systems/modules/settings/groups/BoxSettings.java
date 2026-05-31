package me.hackware.client.systems.modules.settings.groups;

import java.util.function.BooleanSupplier;

import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

public class BoxSettings extends SettingGroup {

    // Box settings
    public final NumberSetting<Integer> boxFillAlpha = addSettings(new NumberSetting<Integer>("Fill Opacity", "The transparency of the box fill", 60).min(0).max(255));

    public final NumberSetting<Integer> boxLineAlpha = addSettings(new NumberSetting<Integer>("Line Opacity", "The transparency of the box outline", 255).min(0).max(255));

    public final NumberSetting<Float> lineWidth = addSettings(new NumberSetting<Float>("Line Width", "The width of the box outline", 1.5f).min(0.5f).max(5.0f).step(0.5f));

    public BoxSettings() {
        super("Box Settings", "Settings for box rendering");
    }

    public BoxSettings visible(BooleanSupplier visible) {
        super.visible(visible);
        return this;
    }

}
