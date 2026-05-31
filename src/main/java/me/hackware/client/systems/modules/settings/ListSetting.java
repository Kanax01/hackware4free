package me.hackware.client.systems.modules.settings;

import me.hackware.client.systems.config.ConfigManager;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * A generic setting that stores a set of selected items from a list.
 * <p>
 * In normal mode the options are fixed and items are toggled on/off.
 * In <b>editable</b> mode the user can add, edit and remove entries at runtime
 * (the options list itself becomes the data).
 * <p>
 * Usage examples:
 * <pre>{@code
 * // Fixed-option mode
 * ListSetting<String> fruits = new ListSetting<String>("Fruits")
 *     .options(List.of("apple", "banana", "cherry"))
 *     .nameMapper(s -> s)
 *     .idMapper(s -> s)
 *     .limit(3);
 *
 * // Editable free-form mode
 * ListSetting<String> patterns = new ListSetting<String>("Patterns")
 *     .editable(s -> s);
 * }</pre>
 *
 * @param <T> the type of items in the list
 */
public class ListSetting<T> extends Setting<Set<T>> {

    private List<T> options = new ArrayList<>();
    private Function<T, String> nameMapper = Object::toString;
    private Function<T, String> idMapper = Object::toString;
    private Map<String, T> idToItem = new LinkedHashMap<>();
    private int limit = Integer.MAX_VALUE;

    // ─── Editable mode ───
    private boolean editable = false;
    private Function<String, T> entryFactory = null;
    private Runnable listChangedCallback;
    private Runnable selectionChangedCallback;

    public ListSetting(String name) {
        super(name, new LinkedHashSet<>());
    }

    public ListSetting(String name, String description) {
        super(name, description, new LinkedHashSet<>());
    }

    // ─── Fluent configuration ───

    /** Set the available options for this list. */
    public ListSetting<T> options(List<T> options) {
        this.options = new ArrayList<>(options);
        rebuildIdMap();
        return this;
    }

    /** Set the function that converts an item to its user-facing display name. */
    public ListSetting<T> nameMapper(Function<T, String> nameMapper) {
        this.nameMapper = nameMapper;
        return this;
    }

    /** Set the function that converts an item to a unique string id (for serialization). */
    public ListSetting<T> idMapper(Function<T, String> idMapper) {
        this.idMapper = idMapper;
        rebuildIdMap();
        return this;
    }

    /** Sets the default (and initial) selection for this list. Does NOT trigger a save. */
    @Override
    public ListSetting<T> defaultValue(Set<T> defaultValue) {
        super.defaultValue(defaultValue);
        return this;
    }

    @Override
    public ListSetting<T> visible(boolean visible) { super.visible(visible); return this; }

    @Override
    public ListSetting<T> visible(BooleanSupplier visible) { super.visible(visible); return this; }

    @Override
    public ListSetting<T> description(String description) { super.description(description); return this; }

    /** Maximum number of items that may be selected. Defaults to the full list size. */
    public ListSetting<T> limit(int max) {
        this.limit = Math.max(1, max);
        return this;
    }

    /**
     * Enables editable mode, allowing the user to add, edit and remove entries.
     *
     * @param factory converts a serialized string id back into a {@code T} instance
     *                (for {@code ListSetting<String>} this is simply {@code s -> s})
     */
    public ListSetting<T> editable(Function<String, T> factory) {
        this.editable = true;
        this.entryFactory = factory;
        // Ensure value is a mutable LinkedHashSet (defaultValue may assign
        // an immutable Set.of() which would break addEntry/removeEntry).
        if (value != null && !(value instanceof LinkedHashSet)) {
            value = new LinkedHashSet<>(value);
        }
        // Sync options from any default value so entries display on first run
        // (before config is loaded).
        if (value != null && !value.isEmpty() && options.isEmpty()) {
            options.addAll(value);
            rebuildIdMap();
        }
        return this;
    }

    /** Called whenever the list content changes (add/remove/edit) in editable mode. */
    public ListSetting<T> onListChanged(Runnable callback) {
        this.listChangedCallback = callback;
        return this;
    }

    /** Called whenever the selection state changes (toggle, setValue, setFromIds). */
    public ListSetting<T> onSelectionChanged(Runnable callback) {
        this.selectionChangedCallback = callback;
        return this;
    }

    private void rebuildIdMap() {
        this.idToItem = new LinkedHashMap<>();
        for (T item : options) {
            idToItem.put(idMapper.apply(item), item);
        }
    }

    // ─── Getters ───

    public List<T> getOptions()                 { return Collections.unmodifiableList(options); }
    public Function<T, String> getNameMapper()  { return nameMapper; }
    public Function<T, String> getIdMapper()    { return idMapper; }
    public int getLimit()                       { return limit; }
    public boolean isEditable()                 { return editable; }

    public String displayName(T item)           { return nameMapper.apply(item); }
    public String itemId(T item)                { return idMapper.apply(item); }

    /** Resolve an item from its serialized id, or {@code null} if unknown. */
    public T fromId(String id)                  { return idToItem.get(id); }

    // ─── Editable-mode entry management ───

    /** Returns an unmodifiable view of the entries (same as options in editable mode). */
    public List<T> getEntries() { return Collections.unmodifiableList(options); }

    /** Returns the number of entries. */
    public int entryCount() { return options.size(); }

    /** Returns the entry at the given index, or {@code null} if out of range. */
    public T getEntry(int index) {
        return (index >= 0 && index < options.size()) ? options.get(index) : null;
    }

    /** Adds a new entry (editable mode). */
    public void addEntry(T entry) {
        options.add(entry);
        if (value == null) value = new LinkedHashSet<>();
        value.add(entry);
        rebuildIdMap();
        save();
        fireListChanged();
    }

    /** Removes the entry at the given index (editable mode). */
    public void removeEntry(int index) {
        if (index >= 0 && index < options.size()) {
            T removed = options.remove(index);
            if (value != null) value.remove(removed);
            rebuildIdMap();
            save();
            fireListChanged();
        }
    }

    /** Replaces the entry at the given index (editable mode). */
    public void setEntry(int index, T newValue) {
        if (index >= 0 && index < options.size()) {
            T old = options.get(index);
            options.set(index, newValue);
            if (value != null) {
                value.remove(old);
                value.add(newValue);
            }
            rebuildIdMap();
            save();
            fireListChanged();
        }
    }

    private void save() {
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
    }

    private void fireListChanged() {
        if (listChangedCallback != null) {
            listChangedCallback.run();
        }
    }

    // ─── Selection state ───

    public boolean isSelected(T item) {
        return value != null && value.contains(item);
    }

    public boolean isSelectedById(String id) {
        T item = fromId(id);
        return item != null && isSelected(item);
    }

    /** Toggle the selection state of an item and save. */
    public void toggle(T item) {
        if (value == null) value = new LinkedHashSet<>();
        if (value.contains(item)) {
            value.remove(item);
        } else {
            // Single-select mode: deselect previous before adding new
            if (limit == 1) {
                value.clear();
            }
            if (value.size() < limit) {
                value.add(item);
            }
        }
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
        if (selectionChangedCallback != null) {
            selectionChangedCallback.run();
        }
    }

    public int selectedCount() {
        return value != null ? value.size() : 0;
    }

    public Set<T> getSelected() {
        return value != null ? Collections.unmodifiableSet(value) : Collections.emptySet();
    }

    /** Get the selected items as a list of serialized string ids. */
    public List<String> getSelectedIds() {
        List<String> ids = new ArrayList<>();
        if (value != null) {
            for (T item : value) {
                ids.add(idMapper.apply(item));
            }
        }
        return ids;
    }

    @Override
    public void setValue(Set<T> value) {
        this.value = value != null ? new LinkedHashSet<>(value) : new LinkedHashSet<>();
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
        if (selectionChangedCallback != null) {
            selectionChangedCallback.run();
        }
    }

    /** Restore selected items from a list of serialized string ids. */
    public void setFromIds(List<String> ids) {
        if (editable && entryFactory != null) {
            // Editable mode: the ids ARE the entries — rebuild options + value
            options.clear();
            LinkedHashSet<T> set = new LinkedHashSet<>();
            for (String id : ids) {
                T item = entryFactory.apply(id);
                if (item != null) {
                    options.add(item);
                    set.add(item);
                }
            }
            rebuildIdMap();
            this.value = set;
        } else {
            LinkedHashSet<T> set = new LinkedHashSet<>();
            for (String id : ids) {
                T item = fromId(id);
                if (item != null && set.size() < limit) {
                    set.add(item);
                }
            }
            this.value = set;
        }
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
        if (selectionChangedCallback != null) {
            selectionChangedCallback.run();
        }
    }
}
