package me.hackware.client.systems.modules.settings;

import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.Module;

import java.util.function.BooleanSupplier;

public abstract class Setting<T> {
    private final String name;
    private String displayName;
    private String description = "";
    private String group;
    private T defaultValue;
    protected T value;
    private Module owner;
    private BooleanSupplier visible = () -> true;
    private Runnable onChanged;

    protected Setting(String name) {
        this.name = name;
    }

    protected Setting(String name, String description) {
        this.name = name;
        this.description = description != null ? description : "";
    }

    protected Setting(String name, T defaultValue) {
        this.name = name;
        this.defaultValue = defaultValue;
        this.value = defaultValue;
    }

    protected Setting(String name, String description, T defaultValue) {
        this.name = name;
        this.description = description != null ? description : "";
        this.defaultValue = defaultValue;
        this.value = defaultValue;
    }

    // ─── Fluent configuration ───

    public Setting<T> displayName(String displayName) { this.displayName = displayName; return this; }
    public Setting<T> description(String description) { this.description = description; return this; }
    public Setting<T> group(String group) { this.group = group; return this; }
    public Setting<T> defaultValue(T defaultValue) { this.defaultValue = defaultValue; this.value = defaultValue; return this; }
    public Setting<T> visible(boolean visible) { this.visible = () -> visible; return this; }
    public Setting<T> visible(BooleanSupplier visible) { this.visible = visible; return this; }
    public Setting<T> onChanged(Runnable callback) { this.onChanged = callback; return this; }

    // ─── Getters ───

    public String getName() { return name; }
    public String getDisplayName() { return displayName != null ? displayName : name; }
    public String getDescription() { return description; }
    public String getGroup() { return group; }
    public T getDefaultValue() { return defaultValue; }
    public T get() { return value; }
    public boolean isVisible() { return visible.getAsBoolean(); }

    public void setValue(T value) {
        this.value = value;
        if (onChanged != null) onChanged.run();
        if (owner != null) {
            ConfigManager.get().saveModuleSettings(owner);
        }
    }

    public Module getOwner() { return owner; }
    public void setOwner(Module owner) { this.owner = owner; }
}
