package me.hackware.client.systems.modules.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import me.hackware.client.systems.modules.Module;

/**
 * A group of settings that extends {@link BooleanSetting}.
 * <p>
 * When <b>toggleable</b>, left-click toggles the enabled state;
 * when <b>non-toggleable</b>, it acts purely as a folder.
 * Right-click always expands / collapses the children.
 * <p>
 * Usage:
 * <pre>{@code
 * SettingGroup targets = addSetting(new SettingGroup("Targets")
 *         .add(new BooleanSetting("Players").defaultValue(true))
 *         .add(new BooleanSetting("Mobs").defaultValue(false)));
 *
 * SettingGroup shield = addSetting(new SettingGroup("Shield Break")
 *         .toggleable()
 *         .defaultValue(true)
 *         .add(new NumberSetting<Double>("Delay").defaultValue(0.5).min(0.0).max(2.0)));
 * }</pre>
 */
public class SettingGroup extends BooleanSetting {

    private boolean toggleable = false;
    private final List<Setting<?>> children = new ArrayList<>();

    public SettingGroup(String name) {
        super(name);
        // non-toggleable groups default to true (always "on")
        super.defaultValue(true);
    }

    public SettingGroup(String name, String description) {
        super(name, description);
        super.defaultValue(true);
    }

    // ─── Fluent configuration ───

    /** Makes this group toggleable (left-click enables / disables). */
    public SettingGroup toggleable() { this.toggleable = true; return this; }
    public SettingGroup toggleable(boolean toggleable) { this.toggleable = toggleable; return this; }

    /** Adds a child setting to this group (fluent, returns the group). */
    public SettingGroup add(Setting<?> child) {
        children.add(child);
        if (getOwner() != null) child.setOwner(getOwner());
        return this;
    }

    /** Adds a child setting and returns the child (for storing a reference). */
    public <S extends Setting<?>> S addSettings(S child) {
        children.add(child);
        if (getOwner() != null) child.setOwner(getOwner());
        return child;
    }

    @Override public SettingGroup displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public SettingGroup defaultValue(Boolean defaultValue) { super.defaultValue(defaultValue); return this; }
    @Override public SettingGroup description(String description) { super.description(description); return this; }
    @Override public SettingGroup group(String group) { super.group(group); return this; }
    @Override public SettingGroup visible(boolean visible) { super.visible(visible); return this; }
    @Override public SettingGroup visible(BooleanSupplier visible) { super.visible(visible); return this; }

    // ─── Ownership propagation ───

    /**
     * When the group is assigned to a module, propagate ownership to all children
     * so that child {@code setValue()} calls trigger config saves.
     */
    @Override
    public void setOwner(Module owner) {
        super.setOwner(owner);
        for (Setting<?> child : children) {
            child.setOwner(owner);
        }
    }

    // ─── Getters ───

    public boolean isToggleable() { return toggleable; }
    public List<Setting<?>> getChildren() { return children; }
}
