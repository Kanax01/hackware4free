package me.hackware.client.systems.modules.settings;

import java.util.function.BooleanSupplier;

public class StringSetting extends Setting<String> {

    public StringSetting(String name) {
        super(name);
        defaultValue("");
    }

    public StringSetting(String name, String defaultValue) {
        super(name);
        defaultValue(defaultValue);
    }

    @Override public StringSetting displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public StringSetting defaultValue(String defaultValue) { super.defaultValue(defaultValue); return this; }
    @Override public StringSetting description(String description) { super.description(description); return this; }
    @Override public StringSetting group(String group) { super.group(group); return this; }
    @Override public StringSetting visible(boolean visible) { super.visible(visible); return this; }
    @Override public StringSetting visible(BooleanSupplier visible) { super.visible(visible); return this; }
}
