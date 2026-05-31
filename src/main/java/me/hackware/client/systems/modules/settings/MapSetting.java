package me.hackware.client.systems.modules.settings;

import me.hackware.client.systems.config.ConfigManager;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A setting that stores a map of selected items to values from a fixed list of keys.
 * <p>
 * This is like {@link ListSetting} but each selected key also has an associated value.
 * For example, a {@code MapSetting<EntityType<?>, Integer>} with {@code valueType(MapValueType.COLOR)}
 * would show each selected entity type with a color picker instead of a boolean toggle.
 * <p>
 * Usage example:
 * <pre>{@code
 * MapSetting<EntityType<?>, Integer> entityColors = new MapSetting<EntityType<?>, Integer>("Entity Colors")
 *     .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
 *     .nameMapper(e -> e.getDescription().getString())
 *     .idMapper(e -> BuiltInRegistries.ENTITY_TYPE.getKey(e).toString())
 *     .valueType(MapValueType.COLOR)
 *     .defaultEntryValue(0xFFFFFF);
 * }</pre>
 *
 * @param <K> the type of keys in the map (e.g., EntityType)
 * @param <V> the type of values in the map (e.g., Integer for colors)
 */
public class MapSetting<K, V> extends Setting<Map<K, V>> {

    /** The type of value editor to display per entry. */
    public enum MapValueType {
        /** Color picker (V should be Integer: 0xRRGGBB or 0xRRGGBBAA with alpha). */
        COLOR
    }

    private List<K> options = new ArrayList<>();
    private Supplier<List<K>> optionsSupplier;
    private Function<K, String> nameMapper = Object::toString;
    private Function<K, String> idMapper = Object::toString;
    private Map<String, K> idToItem = new LinkedHashMap<>();
    private MapValueType valueType = MapValueType.COLOR;
    private V defaultEntryValue;
    private boolean alphaEnabled = false;

    public MapSetting(String name) {
        super(name, new LinkedHashMap<>());
    }

    public MapSetting(String name, String description) {
        super(name, description, new LinkedHashMap<>());
    }

    // ─── Fluent configuration ───

    /** Set the available key options for this map. */
    public MapSetting<K, V> options(List<K> options) {
        this.options = new ArrayList<>(options);
        this.optionsSupplier = null;
        rebuildIdMap();
        return this;
    }

    /** Set a dynamic supplier for key options (re-evaluated on {@link #refreshOptions()}). */
    public MapSetting<K, V> options(Supplier<List<K>> supplier) {
        this.optionsSupplier = supplier;
        refreshOptions();
        return this;
    }

    /** Re-evaluate the dynamic options supplier, if set. */
    public void refreshOptions() {
        if (optionsSupplier != null) {
            this.options = new ArrayList<>(optionsSupplier.get());
            rebuildIdMap();
        }
    }

    /** Set the function that converts a key to its user-facing display name. */
    public MapSetting<K, V> nameMapper(Function<K, String> nameMapper) {
        this.nameMapper = nameMapper;
        return this;
    }

    /** Set the function that converts a key to a unique string id (for serialization). */
    public MapSetting<K, V> idMapper(Function<K, String> idMapper) {
        this.idMapper = idMapper;
        rebuildIdMap();
        return this;
    }

    /** Set the type of value editor to show per entry. */
    public MapSetting<K, V> valueType(MapValueType valueType) {
        this.valueType = valueType;
        return this;
    }

    /** Set the default value assigned when a new key is added to the map. */
    public MapSetting<K, V> defaultEntryValue(V defaultEntryValue) {
        this.defaultEntryValue = defaultEntryValue;
        return this;
    }

    /** Enable alpha channel for color values (applicable when valueType is COLOR). */
    public MapSetting<K, V> alpha() {
        this.alphaEnabled = true;
        return this;
    }

    private void rebuildIdMap() {
        this.idToItem = new LinkedHashMap<>();
        for (K item : options) {
            idToItem.put(idMapper.apply(item), item);
        }
    }

    // ─── Fluent overrides ───

    @Override public MapSetting<K, V> displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public MapSetting<K, V> description(String description) { super.description(description); return this; }
    @Override public MapSetting<K, V> group(String group) { super.group(group); return this; }
    @Override public MapSetting<K, V> visible(boolean visible) { super.visible(visible); return this; }
    @Override public MapSetting<K, V> visible(BooleanSupplier visible) { super.visible(visible); return this; }

    // ─── Getters ───

    public List<K> getOptions()                 { return Collections.unmodifiableList(options); }
    public Function<K, String> getNameMapper()  { return nameMapper; }
    public Function<K, String> getIdMapper()    { return idMapper; }
    public MapValueType getValueType()          { return valueType; }
    public V getDefaultEntryValue()             { return defaultEntryValue; }
    public boolean isAlphaEnabled()             { return alphaEnabled; }

    public String displayName(K item)           { return nameMapper.apply(item); }
    public String itemId(K item)                { return idMapper.apply(item); }

    /** Resolve a key from its serialized id, or {@code null} if unknown. */
    public K fromId(String id)                  { return idToItem.get(id); }

    // ─── Map operations ───

    /** Check if a key is in the map. */
    public boolean containsKey(K key) {
        return value != null && value.containsKey(key);
    }

    /** Check if a key is in the map by its string id. */
    public boolean containsKeyById(String id) {
        K key = fromId(id);
        return key != null && containsKey(key);
    }

    /** Get the value for a key, or {@code null} if not present. */
    public V getEntry(K key) {
        return value != null ? value.get(key) : null;
    }

    /** Get the value for a key by id, or {@code null} if not present. */
    public V getEntryById(String id) {
        K key = fromId(id);
        return key != null ? getEntry(key) : null;
    }

    /** Put a key-value pair into the map and save. */
    public void put(K key, V val) {
        if (value == null) value = new LinkedHashMap<>();
        value.put(key, val);
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
    }

    /** Remove a key from the map and save. */
    public void remove(K key) {
        if (value != null) {
            value.remove(key);
            if (getOwner() != null) {
                ConfigManager.get().saveModuleSettings(getOwner());
            }
        }
    }

    /** Toggle: if key exists, remove it; if not, add it with the default value. */
    public void toggle(K key) {
        if (value == null) value = new LinkedHashMap<>();
        if (value.containsKey(key)) {
            value.remove(key);
        } else {
            value.put(key, defaultEntryValue);
        }
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
    }

    /** Number of entries in the map. */
    public int entryCount() {
        return value != null ? value.size() : 0;
    }

    /** Get the map as an unmodifiable view. */
    public Map<K, V> getEntries() {
        return value != null ? Collections.unmodifiableMap(value) : Collections.emptyMap();
    }

    // ─── Serialization helpers ───

    /** Get a serializable map of string ids to values. */
    public Map<String, V> getSerializableEntries() {
        Map<String, V> result = new LinkedHashMap<>();
        if (value != null) {
            for (Map.Entry<K, V> entry : value.entrySet()) {
                result.put(idMapper.apply(entry.getKey()), entry.getValue());
            }
        }
        return result;
    }

    /** Restore map entries from serialized string id → value map. */
    public void setFromIdMap(Map<String, Object> map) {
        LinkedHashMap<K, V> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            K key = fromId(entry.getKey());
            if (key != null) {
                V val = deserializeValue(entry.getValue());
                if (val != null) {
                    result.put(key, val);
                }
            }
        }
        this.value = result;
    }

    @SuppressWarnings("unchecked")
    private V deserializeValue(Object raw) {
        if (valueType == MapValueType.COLOR) {
            if (raw instanceof Number n) {
                return (V) Integer.valueOf(n.intValue());
            }
            if (raw instanceof String s) {
                try {
                    String hex = s.startsWith("#") ? s.substring(1) : s;
                    return (V) Integer.valueOf(Integer.parseUnsignedInt(hex, 16));
                } catch (NumberFormatException ignored) {}
            }
        }
        return null;
    }

    /** Serialize the map for config storage. */
    public Map<String, Object> serializeEntries() {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value != null) {
            for (Map.Entry<K, V> entry : value.entrySet()) {
                String id = idMapper.apply(entry.getKey());
                result.put(id, serializeValue(entry.getValue()));
            }
        }
        return result;
    }

    private Object serializeValue(V val) {
        if (valueType == MapValueType.COLOR && val instanceof Integer color) {
            if (alphaEnabled) {
                int rgb = (color >>> 8) & 0xFFFFFF;
                int alpha = color & 0xFF;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("hex", String.format("#%06X", rgb));
                m.put("alpha", alpha);
                return m;
            } else {
                return String.format("#%06X", color & 0xFFFFFF);
            }
        }
        return val;
    }

    @Override
    public void setValue(Map<K, V> value) {
        this.value = value != null ? new LinkedHashMap<>(value) : new LinkedHashMap<>();
        if (getOwner() != null) {
            ConfigManager.get().saveModuleSettings(getOwner());
        }
    }

    // ─── Color helpers (only when valueType == COLOR) ───

    /** Get the color for a key as ARGB (for rendering). Only valid when valueType is COLOR. */
    public int getColorARGB(K key) {
        if (valueType != MapValueType.COLOR) return 0xFFFFFFFF;
        Integer color = (Integer) getEntry(key);
        if (color == null) color = (Integer) defaultEntryValue;
        if (color == null) return 0xFFFFFFFF;
        if (alphaEnabled) {
            int r = (color >>> 24) & 0xFF;
            int g = (color >>> 16) & 0xFF;
            int b = (color >>> 8) & 0xFF;
            int a = color & 0xFF;
            return (a << 24) | (r << 16) | (g << 8) | b;
        } else {
            return 0xFF000000 | (color & 0xFFFFFF);
        }
    }

    /** Get the red component of a color entry (0–255). */
    public int getRed(K key) {
        Integer c = (Integer) getEntry(key);
        if (c == null) c = (Integer) defaultEntryValue;
        if (c == null) return 255;
        return alphaEnabled ? (c >>> 24) & 0xFF : (c >>> 16) & 0xFF;
    }

    /** Get the green component of a color entry (0–255). */
    public int getGreen(K key) {
        Integer c = (Integer) getEntry(key);
        if (c == null) c = (Integer) defaultEntryValue;
        if (c == null) return 255;
        return alphaEnabled ? (c >>> 16) & 0xFF : (c >>> 8) & 0xFF;
    }

    /** Get the blue component of a color entry (0–255). */
    public int getBlue(K key) {
        Integer c = (Integer) getEntry(key);
        if (c == null) c = (Integer) defaultEntryValue;
        if (c == null) return 255;
        return alphaEnabled ? (c >>> 8) & 0xFF : c & 0xFF;
    }

    /** Get the alpha component of a color entry (0–255). */
    public int getAlpha(K key) {
        if (!alphaEnabled) return 0xFF;
        Integer c = (Integer) getEntry(key);
        if (c == null) c = (Integer) defaultEntryValue;
        if (c == null) return 0xFF;
        return c & 0xFF;
    }
}
