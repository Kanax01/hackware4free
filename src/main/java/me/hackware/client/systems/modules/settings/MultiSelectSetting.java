package me.hackware.client.systems.modules.settings;

import me.hackware.client.systems.config.ConfigManager;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A setting that stores a set of selected string identifiers.
 * The {@link Mode} determines the kind of items available for selection (e.g. blocks).
 */
public class MultiSelectSetting extends Setting<Set<String>> {

    public enum Mode { BLOCKS, ENTITIES, BREEDABLE_ENTITIES }

    private final Mode mode;

    public MultiSelectSetting(String name, Mode mode) {
        super(name, new LinkedHashSet<>());
        this.mode = mode;
    }

    public Mode getMode() { return mode; }

    public boolean isSelected(String item) {
        return value != null && value.contains(item);
    }

    /** Toggle the selection state of an item and save. */
    public void toggle(String item) {
        if (value == null) value = new LinkedHashSet<>();
        if (value.contains(item)) {
            value.remove(item);
        } else {
            value.add(item);
        }
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
    }

    public int selectedCount() {
        return value != null ? value.size() : 0;
    }

    public Set<String> getSelected() {
        return value != null ? Collections.unmodifiableSet(value) : Collections.emptySet();
    }

    @Override
    public void setValue(Set<String> value) {
        this.value = value != null ? new LinkedHashSet<>(value) : new LinkedHashSet<>();
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
    }
}
