package me.hackware.client.systems.modules.settings.groups;

import java.util.function.BooleanSupplier;

import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

public class ShaderSettings extends SettingGroup {

    public final NumberSetting<Integer> fillAlpha = addSettings(new NumberSetting<Integer>("Fill Opacity", "The transparency of the shader fill", 60).min(0).max(255));

    public final NumberSetting<Float> lineWidth = addSettings(new NumberSetting<Float>("Outline Width", "The width of the shader outline", 1.5f).min(0.0f).max(5.0f).step(0.5f));


    public ShaderSettings() {
        super("Shader Settings", "Settings for shader rendering");
    }

    public ShaderSettings visible(BooleanSupplier visible) {
        super.visible(visible);
        return this;
    }

}
