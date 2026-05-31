package me.hackware.client.systems.modules.settings;

import java.util.function.BooleanSupplier;

public class BooleanSetting extends Setting<Boolean> {

    public BooleanSetting(String name) {
        super(name);
        defaultValue(false);
    }

    public BooleanSetting(String name, String description) {
        super(name, description);
        defaultValue(false);
    }

    public BooleanSetting(String name, boolean defaultValue) {
        super(name);
        defaultValue(defaultValue);
    }

    public BooleanSetting(String name, String description, boolean defaultValue) {
        super(name, description);
        defaultValue(defaultValue);
    }

    @Override public BooleanSetting displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public BooleanSetting defaultValue(Boolean defaultValue) { super.defaultValue(defaultValue); return this; }
    @Override public BooleanSetting description(String description) { super.description(description); return this; }
    @Override public BooleanSetting group(String group) { super.group(group); return this; }
    @Override public BooleanSetting visible(boolean visible) { super.visible(visible); return this; }
    @Override public BooleanSetting visible(BooleanSupplier visible) { super.visible(visible); return this; }
    @Override public BooleanSetting onChanged(Runnable callback) { super.onChanged(callback); return this; }

    public void toggle() {
        setValue(!get());
    }
}
