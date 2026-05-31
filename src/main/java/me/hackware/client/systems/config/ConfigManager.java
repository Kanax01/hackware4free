package me.hackware.client.systems.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import me.hackware.api.util.EnumNames;
import me.hackware.client.HackwareClient;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.MapSetting;
import me.hackware.client.systems.modules.settings.MultiSelectSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.Setting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;

/**
 * YAML-backed configuration manager split into two layers:
 * <ul>
 *   <li>{@code hackware/modules.yml} – module <b>state</b> (enabled, future keybinds, …)</li>
 *   <li>{@code hackware/modules/<name>.yml} – per-module <b>settings</b> (one file each)</li>
 * </ul>
 */
public class ConfigManager {

    private static final ConfigManager INSTANCE = new ConfigManager();

    /** Root hackware config directory */
    private Path configDir;
    /** hackware/modules.yml – module states */
    private Path statesFile;
    /** hackware/client.yml – client-level settings */
    private Path clientFile;
    /** hackware/hud.yml – HUD settings */
    private Path hudFile;
    /** hackware/modules/ – per-module setting files */
    private Path modulesDir;
    private boolean initialized = false;

    /** True while {@link #load()} is running – suppresses config saves triggered by {@code setValue()}. */
    private boolean loading = false;

    /** Panel positions (category slug → [x, y]), merged into modules.yml on save. */
    private final Map<String, int[]> panelPositions = new LinkedHashMap<>();

    /** Client-level settings (key → value), merged into modules.yml on save. */
    private final Map<String, Object> clientSettings = new LinkedHashMap<>();

    /** HUD settings (key → value), persisted to hud.yml. */
    private final Map<String, Object> hudSettings = new LinkedHashMap<>();

    private ConfigManager() {}

    public static ConfigManager get() {
        return INSTANCE;
    }

    /**
     * Lazily resolves config paths from the Minecraft game directory.
     * Must be called after Minecraft is available.
     */
    private void ensureInitialized() {
        if (!initialized) {
            Path gameDir = net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath();
            this.configDir  = gameDir.resolve("hackware");
            this.statesFile = configDir.resolve("modules.yml");
            this.clientFile = configDir.resolve("client.yml");
            this.hudFile    = configDir.resolve("hud.yml");
            this.modulesDir = configDir.resolve("modules");
            this.initialized = true;
        }
    }

    // ─── Filename helpers ───

    /**
     * Converts a module name into a slug: lowercase, non-alphanumeric replaced
     * with hyphens, collapsed and trimmed.  e.g. "KillAura" → "kill-aura".
     */
    public static String slug(String name) {
        return name
                // insert hyphen before each uppercase run preceded by a lowercase letter
                .replaceAll("([a-z])([A-Z])", "$1-$2")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
    }

    /** Derives a config filename from a module name, e.g. "KillAura" → "kill-aura.yml" */
    private static String moduleFileName(Module module) {
        return slug(module.getName()) + ".yml";
    }

    // ─── State serialization (modules.yml) ───

    @SuppressWarnings("unchecked")
    private Map<String, Object> serializeStates() {
        Map<String, Object> root = new LinkedHashMap<>();

        for (Module module : ModuleManager.get().getModules()) {
            String categorySlug = slug(module.getCategory().getDisplayName());
            Map<String, Object> categoryMap = (Map<String, Object>) root
                    .computeIfAbsent(categorySlug, k -> new LinkedHashMap<>());

            // Inject panel position at category level (before modules key)
            if (!categoryMap.containsKey("x")) {
                int[] pos = panelPositions.get(categorySlug);
                if (pos != null) {
                    categoryMap.put("x", pos[0]);
                    categoryMap.put("y", pos[1]);
                }
            }

            Map<String, Object> modulesMap = (Map<String, Object>) categoryMap
                    .computeIfAbsent("modules", k -> new LinkedHashMap<>());

            Map<String, Object> entry = new LinkedHashMap<>();
            if (module.isEnabled()) entry.put("enabled", true);
            if (module.isGuiExpanded()) entry.put("expanded", true);
            serializeExpandedGroups(entry, module.getSettings(), module.getExpandedGroupSlugs(), "");
            // Keybind (omit entirely when unbound with default toggle mode)
            KeybindSetting kb = module.getKeybind();
            if (kb.isBound() || kb.getMode() == KeybindSetting.KeybindMode.HOLD) {
                Map<String, Object> keybindMap = new LinkedHashMap<>();
                keybindMap.put("key", KeybindSetting.keyCodeToGlfwName(kb.get()));
                if (kb.getMode() == KeybindSetting.KeybindMode.HOLD) {
                    keybindMap.put("hold", true);
                }
                entry.put("keybind", keybindMap);
            }
            if (module.getHideFeedback().get()) entry.put("hide-feedback", true);
            if (!entry.isEmpty()) modulesMap.put(slug(module.getName()), entry);
        }

        return root;
    }

    @SuppressWarnings("unchecked")
    private void deserializeStates(Map<String, Object> root) {
        if (root == null) return;

        for (Map.Entry<?, ?> catEntry : root.entrySet()) {
            if (!(catEntry.getKey() instanceof String catSlug)) continue;
            if (!(catEntry.getValue() instanceof Map<?, ?> categoryRaw)) continue;
            Map<String, Object> categoryMap = (Map<String, Object>) categoryRaw;

            // Read panel position from category level
            Object xObj = categoryMap.get("x");
            Object yObj = categoryMap.get("y");
            if (xObj instanceof Number xn && yObj instanceof Number yn) {
                panelPositions.put(catSlug, new int[]{xn.intValue(), yn.intValue()});
            }

            // Read modules from nested 'modules' key
            Object modulesObj = categoryMap.get("modules");
            if (!(modulesObj instanceof Map<?, ?> modulesMap)) continue;

            for (Map.Entry<?, ?> modEntry : modulesMap.entrySet()) {
                if (!(modEntry.getKey() instanceof String slugKey)) continue;
                if (!(modEntry.getValue() instanceof Map<?, ?> raw)) continue;
                Map<String, Object> entry = (Map<String, Object>) raw;

                Optional<Module> opt = ModuleManager.get().getModules().stream()
                        .filter(m -> slug(m.getName()).equals(slugKey))
                        .findFirst();
                if (opt.isEmpty()) {
                    HackwareClient.LOGGER.warn("[ConfigManager] Unknown module '{}' in states file, skipping", slugKey);
                    continue;
                }

                Module module = opt.get();

                Object enabledObj = entry.get("enabled");
                if (enabledObj instanceof Boolean enabled) {
                    module.loadEnabled(enabled);
                }

                Object expandedObj = entry.get("expanded");
                if (expandedObj instanceof Boolean exp) {
                    module.setGuiExpanded(exp);
                }

                module.getExpandedGroupSlugs().clear();
                deserializeExpandedGroups(entry, module, "");

                // Restore keybind
                Object keybindObj = entry.get("keybind");
                if (keybindObj instanceof Map<?, ?> keybindRaw) {
                    Map<String, Object> keybindMap = (Map<String, Object>) keybindRaw;
                    Object keyObj = keybindMap.get("key");
                    if (keyObj instanceof Number keyNum) {
                        module.getKeybind().setValue(keyNum.intValue());
                    } else if (keyObj instanceof String keyStr) {
                        // Legacy: accept string key names
                        module.getKeybind().setValue(KeybindSetting.keyNameToCode(keyStr));
                    }
                    Object holdObj = keybindMap.get("hold");
                    module.getKeybind().setMode(
                            (holdObj instanceof Boolean hold && hold)
                                    ? KeybindSetting.KeybindMode.HOLD
                                    : KeybindSetting.KeybindMode.TOGGLE);
                }

                // Restore hide-feedback
                Object hfObj = entry.get("hide-feedback");
                if (hfObj instanceof Boolean hf) {
                    module.getHideFeedback().setValue(hf);
                }
            }
        }
    }

    // ─── Expanded-group tree helpers ───

    /**
     * Writes each expanded SettingGroup as a nested map entry:
     * {@code group-slug: { expanded: true, child-group: { expanded: … } }}
     */
    private void serializeExpandedGroups(Map<String, Object> parent,
                                         List<Setting<?>> settings,
                                         Set<String> expandedSlugs,
                                         String prefix) {
        for (Setting<?> setting : settings) {
            if (setting instanceof SettingGroup sg) {
                String path = prefix.isEmpty()
                        ? slug(sg.getName())
                        : prefix + "." + slug(sg.getName());
                boolean selfExpanded = expandedSlugs.contains(path);
                // Recurse children first to discover any expanded descendants
                Map<String, Object> childEntries = new LinkedHashMap<>();
                serializeExpandedGroups(childEntries, sg.getChildren(), expandedSlugs, path);
                // Only emit an entry if this group or a descendant is expanded
                if (selfExpanded || !childEntries.isEmpty()) {
                    Map<String, Object> groupEntry = new LinkedHashMap<>();
                    if (selfExpanded) groupEntry.put("expanded", true);
                    groupEntry.putAll(childEntries);
                    parent.put(slug(sg.getName()), groupEntry);
                }
            }
        }
    }

    /**
     * Reads back the nested expanded-group structure written by
     * {@link #serializeExpandedGroups}.
     */
    @SuppressWarnings("unchecked")
    private void deserializeExpandedGroups(Map<String, Object> map,
                                           Module module,
                                           String prefix) {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String key = e.getKey();
            if (key.equals("enabled") || key.equals("expanded")) continue;
            if (e.getValue() instanceof Map<?, ?> raw) {
                Map<String, Object> groupMap = (Map<String, Object>) raw;
                String path = prefix.isEmpty() ? key : prefix + "." + key;
                Object exp = groupMap.get("expanded");
                if (exp instanceof Boolean b && b) {
                    module.getExpandedGroupSlugs().add(path);
                }
                deserializeExpandedGroups(groupMap, module, path);
            }
        }
    }

    // ─── Per-module settings serialization (modules/<name>.yml) ───

    @SuppressWarnings("unchecked")
    private Map<String, Object> serializeSettings(Module module) {
        String moduleSlug = slug(module.getName());
        Map<String, Object> moduleMap = new LinkedHashMap<>();

        for (Setting<?> setting : module.getSettings()) {
            String key = slug(setting.getName());

            if (setting instanceof SettingGroup sg) {
                moduleMap.put(key, serializeGroupRecursive(sg));
            } else {
                String group = setting.getGroup();
                if (group != null) {
                    String groupSlug = slug(group);
                    Map<String, Object> groupMap = (Map<String, Object>) moduleMap
                            .computeIfAbsent(groupSlug, k -> new LinkedHashMap<>());
                    groupMap.put(key, settingValue(setting));
                } else {
                    moduleMap.put(key, settingValue(setting));
                }
            }
        }

        Map<String, Object> root = new LinkedHashMap<>();
        root.put(moduleSlug, moduleMap);
        return root;
    }

    /** Recursively serializes a SettingGroup and all its children (including nested groups). */
    private Map<String, Object> serializeGroupRecursive(SettingGroup sg) {
        Map<String, Object> groupMap = new LinkedHashMap<>();
        if (sg.isToggleable()) {
            groupMap.put("enabled", sg.get());
        }
        for (Setting<?> child : sg.getChildren()) {
            if (child instanceof SettingGroup childGroup) {
                groupMap.put(slug(child.getName()), serializeGroupRecursive(childGroup));
            } else {
                groupMap.put(slug(child.getName()), settingValue(child));
            }
        }
        return groupMap;
    }

    /**
     * Builds a map from setting slug → description for a module's settings,
     * including children of groups (keyed as "groupSlug.childSlug").
     */
    private Map<String, String> buildDescriptionMap(Module module) {
        Map<String, String> descriptions = new LinkedHashMap<>();
        for (Setting<?> setting : module.getSettings()) {
            String key = slug(setting.getName());
            if (!setting.getDescription().isEmpty()) {
                descriptions.put(key, setting.getDescription());
            }
            if (setting instanceof SettingGroup sg) {
                buildDescriptionMapRecursive(descriptions, sg.getChildren(), key);
            }
        }
        return descriptions;
    }

    /** Recursively adds descriptions for all children (including nested groups). */
    private void buildDescriptionMapRecursive(Map<String, String> descriptions,
                                              List<Setting<?>> children, String prefix) {
        for (Setting<?> child : children) {
            String childKey = prefix + "." + slug(child.getName());
            if (!child.getDescription().isEmpty()) {
                descriptions.put(childKey, child.getDescription());
            }
            if (child instanceof SettingGroup childGroup) {
                buildDescriptionMapRecursive(descriptions, childGroup.getChildren(), childKey);
            }
        }
    }

    /**
     * Writes a YAML map to a StringBuilder with optional comments from descriptions.
     * @param sb        output builder
     * @param data      the map to write
     * @param indent    current indentation level
     * @param pathPrefix dot-separated path prefix for looking up descriptions
     * @param descriptions map of dotted-path → comment text
     */
    @SuppressWarnings("unchecked")
    private void writeCommentedYaml(StringBuilder sb, Map<String, Object> data,
                                    int indent, String pathPrefix,
                                    Map<String, String> descriptions) {
        String pad = " ".repeat(indent);
        for (Map.Entry<String, Object> entry : data.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            String path = pathPrefix.isEmpty() ? key : pathPrefix + "." + key;

            // Comment from description
            String desc = descriptions.get(path);

            // Add a blank line above every comment
            if (desc != null) {
                sb.append('\n');
            }
            if (desc != null) {
                sb.append(pad).append("# ").append(desc).append('\n');
            }

            if (value instanceof Map<?, ?> map) {
                sb.append(pad).append(key).append(":\n");
                writeCommentedYaml(sb, (Map<String, Object>) map, indent + 2, path, descriptions);
            } else {
                sb.append(pad).append(key).append(": ").append(formatYamlValue(value)).append('\n');
            }
        }
    }

    /** Formats a scalar value for YAML output. */
    private String formatYamlValue(Object value) {
        if (value instanceof String s) {
            return quoteYamlString(s);
        }
        if (value instanceof Boolean || value instanceof Number) {
            return value.toString();
        }
        if (value instanceof List<?> list) {
            if (list.isEmpty()) return "[]";
            StringJoiner sj = new StringJoiner(", ", "[", "]");
            for (Object item : list) {
                sj.add(item instanceof String s ? quoteYamlString(s) : String.valueOf(item));
            }
            return sj.toString();
        }
        return String.valueOf(value);
    }

    /** Single-quotes a string if it contains YAML-special characters. */
    private static String quoteYamlString(String s) {
        if (s.isEmpty() || needsYamlQuoting(s)) {
            return "'" + s.replace("'", "''") + "'";
        }
        return s;
    }

    /** Returns {@code true} when the string could be misinterpreted by a YAML parser. */
    private static boolean needsYamlQuoting(String s) {
        char first = s.charAt(0);
        char last  = s.charAt(s.length() - 1);
        // Leading or trailing whitespace
        if (first == ' ' || first == '\t' || last == ' ' || last == '\t') return true;
        // Leading YAML indicator / reserved characters
        if ("#>|!%@`&*?-{[,".indexOf(first) >= 0) return true;
        // Inline characters that break YAML scalars
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ':' || c == '#' || c == '"' || c == '\'' || c == '\\'
                    || c == '\n' || c == '\r' || c == '[' || c == ']'
                    || c == '{' || c == '}' || c == ',') return true;
        }
        // YAML boolean / null look-alikes (parsers treat these as non-string)
        String lower = s.toLowerCase(Locale.ROOT);
        return lower.equals("true") || lower.equals("false")
                || lower.equals("yes") || lower.equals("no")
                || lower.equals("on") || lower.equals("off")
                || lower.equals("null") || lower.equals("~");
    }

    @SuppressWarnings("unchecked")
    private void deserializeSettings(Module module, Map<String, Object> root) {
        if (root == null) return;

        String moduleSlug = slug(module.getName());
        Object moduleObj = root.get(moduleSlug);
        if (!(moduleObj instanceof Map<?, ?> moduleMap)) return;

        for (Setting<?> setting : module.getSettings()) {
            String key = slug(setting.getName());

            if (setting instanceof SettingGroup sg) {
                Object groupObj = moduleMap.get(key);
                if (groupObj instanceof Map<?, ?> groupMap) {
                    deserializeGroupRecursive(sg, (Map<String, Object>) groupMap);
                }
            } else {
                String group = setting.getGroup();
                Object value;

                if (group != null) {
                    String groupSlug = slug(group);
                    Object groupObj = moduleMap.get(groupSlug);
                    if (!(groupObj instanceof Map<?, ?> groupMap)) continue;
                    value = groupMap.get(key);
                } else {
                    value = moduleMap.get(key);
                }

                if (value == null) continue;
                applySetting(setting, value);
            }
        }
    }

    /** Recursively deserializes a SettingGroup and all its children (including nested groups). */
    @SuppressWarnings("unchecked")
    private void deserializeGroupRecursive(SettingGroup sg, Map<String, Object> groupMap) {
        if (sg.isToggleable()) {
            Object enabledObj = groupMap.get("enabled");
            if (enabledObj instanceof Boolean b) {
                sg.setValue(b);
            }
        }
        for (Setting<?> child : sg.getChildren()) {
            String childKey = slug(child.getName());
            Object childVal = groupMap.get(childKey);
            if (childVal == null) continue;
            if (child instanceof SettingGroup childGroup) {
                if (childVal instanceof Map<?, ?> childMap) {
                    deserializeGroupRecursive(childGroup, (Map<String, Object>) childMap);
                }
            } else {
                applySetting(child, childVal);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void applySetting(Setting<?> setting, Object value) {
        try {
            if (setting instanceof ColorSetting cs) {
                if (value instanceof Map<?, ?> map) {
                    applyColorSetting(cs, (Map<String, Object>) map);
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for color setting '{}' (expected map, got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof BooleanSetting bs) {
                if (value instanceof Boolean b) {
                    bs.setValue(b);
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for boolean setting '{}' (got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof NumberSetting<?> ns) {
                if (value instanceof Number n) {
                    ns.setFromDouble(n.doubleValue());
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for number setting '{}' (got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof EnumSetting<?> es) {
                if (value instanceof String s) {
                    applyEnumSetting(es, s);
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for enum setting '{}' (got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof StringSetting ss) {
                if (value instanceof String s) {
                    ss.setValue(s);
                } else {
                    ss.setValue(String.valueOf(value));
                }
            } else if (setting instanceof MultiSelectSetting ms) {
                if (value instanceof List<?> list) {
                    java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
                    for (Object item : list) {
                        set.add(String.valueOf(item));
                    }
                    ms.setValue(set);
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for multi-select setting '{}' (expected list, got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof ListSetting<?> ls) {
                if (value instanceof List<?> list) {
                    java.util.List<String> ids = new java.util.ArrayList<>();
                    for (Object item : list) {
                        ids.add(String.valueOf(item));
                    }
                    ls.setFromIds(ids);
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for list setting '{}' (expected list, got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof MapSetting<?, ?> ms) {
                if (value instanceof Map<?, ?> map) {
                    Map<String, Object> typed = (Map<String, Object>) map;
                    ms.setFromIdMap(typed);
                } else {
                    HackwareClient.LOGGER.warn("[ConfigManager] Skipping incompatible value for map setting '{}' (expected map, got {}), resetting to default",
                            setting.getName(), value.getClass().getSimpleName());
                }
            } else if (setting instanceof KeybindSetting ks) {
                if (value instanceof Number n) {
                    ks.setValue(n.intValue());
                } else if (value instanceof String s) {
                    ks.setValue(KeybindSetting.keyNameToCode(s));
                }
            }
        } catch (Exception e) {
            HackwareClient.LOGGER.warn("[ConfigManager] Failed to apply setting '{}', resetting to default: {}", setting.getName(), e.getMessage());
        }
    }

    private void applyColorSetting(ColorSetting setting, Map<String, Object> map) {
        // Restore enabled state
        if (setting.isToggleable()) {
            Object enabledObj = map.get("enabled");
            if (enabledObj instanceof Boolean b) {
                setting.setEnabled(b);
            }
        }

        int rgb = -1;
        // Try hex first
        Object hexObj = map.get("hex");
        if (hexObj instanceof String hexStr) {
            String raw = hexStr.startsWith("#") ? hexStr.substring(1) : hexStr;
            try { rgb = Integer.parseUnsignedInt(raw, 16) & 0xFFFFFF; } catch (NumberFormatException ignored) {}
        }
        // Try rgb:
        if (rgb == -1) {
            Object rgbObj = map.get("rgb");
            if (rgbObj instanceof String rgbStr) {
                String[] parts = rgbStr.split(",");
                if (parts.length == 3) {
                    try {
                        int r = Integer.parseInt(parts[0].trim());
                        int g = Integer.parseInt(parts[1].trim());
                        int b = Integer.parseInt(parts[2].trim());
                        rgb = ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        // Try hsl:
        if (rgb == -1) {
            Object hslObj = map.get("hsl");
            if (hslObj instanceof String hslStr) {
                String[] parts = hslStr.replace("%", "").split(",");
                if (parts.length == 3) {
                    try {
                        float h = Float.parseFloat(parts[0].trim());
                        float s = Float.parseFloat(parts[1].trim()) / 100f;
                        float l = Float.parseFloat(parts[2].trim()) / 100f;
                        rgb = hslToRgb(h, s, l);
                    } catch (NumberFormatException ignored) {}
                }
            }
        }

        if (rgb == -1) {
            HackwareClient.LOGGER.warn("[ConfigManager] No valid color format for setting '{}'", setting.getName());
            return;
        }

        if (setting.isAlphaEnabled()) {
            int alpha = 0xFF;
            Object alphaObj = map.get("alpha");
            if (alphaObj instanceof Number n) {
                alpha = Math.clamp(n.intValue(), 0, 255);
            }
            // Store as 0xRRGGBBAA
            setting.setValue((rgb << 8) | alpha);
        } else {
            setting.setValue(rgb);
        }

        // Rainbow fields
        Object rsObj = map.get("rainbowSpeed");
        if (rsObj instanceof Number n) setting.setRainbowSpeed(n.intValue());
        Object ratObj = map.get("rainbowSaturation");
        if (ratObj instanceof Number n) setting.setRainbowSaturation(n.intValue());
        Object rlObj = map.get("rainbowLightness");
        if (rlObj instanceof Number n) setting.setRainbowLightness(n.intValue());
        Object rbObj = map.get("rainbow");
        if (rbObj instanceof Boolean b) setting.setRainbow(b);
    }

    /** Converts HSL to packed 0xRRGGBB. h=0-360, s/l=0-1. */
    private static int hslToRgb(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s;
        float hPrime = (((h % 360) + 360) % 360) / 60f;
        float x = c * (1 - Math.abs(hPrime % 2 - 1));
        float r1, g1, b1;
        if (hPrime < 1)      { r1 = c; g1 = x; b1 = 0; }
        else if (hPrime < 2) { r1 = x; g1 = c; b1 = 0; }
        else if (hPrime < 3) { r1 = 0; g1 = c; b1 = x; }
        else if (hPrime < 4) { r1 = 0; g1 = x; b1 = c; }
        else if (hPrime < 5) { r1 = x; g1 = 0; b1 = c; }
        else                 { r1 = c; g1 = 0; b1 = x; }
        float m = l - c / 2;
        int r = Math.clamp(Math.round((r1 + m) * 255), 0, 255);
        int g = Math.clamp(Math.round((g1 + m) * 255), 0, 255);
        int b = Math.clamp(Math.round((b1 + m) * 255), 0, 255);
        return (r << 16) | (g << 8) | b;
    }

    private <E extends Enum<E>> void applyEnumSetting(EnumSetting<E> setting, String slugValue) {
        for (E constant : setting.getValues()) {
            if (slug(EnumNames.of(constant)).equals(slugValue)) {
                setting.setValue(constant);
                return;
            }
        }
        HackwareClient.LOGGER.warn("[ConfigManager] Invalid enum value '{}' for setting '{}'", slugValue, setting.getName());
    }

    /** Returns the YAML-safe value for a setting (slugs enums, formats colors). */
    private Object settingValue(Setting<?> setting) {
        if (setting instanceof ColorSetting cs) {
            Map<String, Object> colorMap = new LinkedHashMap<>();
            if (cs.isToggleable()) {
                colorMap.put("enabled", cs.isEnabled());
            }
            if (cs.isAlphaEnabled()) {
                int rgba = cs.get();
                int rgb = (rgba >>> 8) & 0xFFFFFF;
                int alpha = rgba & 0xFF;
                colorMap.put("hex", String.format("#%06X", rgb));
                colorMap.put("alpha", alpha);
            } else {
                int rgb = cs.get() & 0xFFFFFF;
                colorMap.put("hex", String.format("#%06X", rgb));
            }
            if (cs.isRainbow()) {
                colorMap.put("rainbow", true);
            }
            colorMap.put("rainbowSpeed", cs.getRainbowSpeed());
            colorMap.put("rainbowSaturation", cs.getRainbowSaturation());
            colorMap.put("rainbowLightness", cs.getRainbowLightness());
            return colorMap;
        }
        if (setting instanceof MultiSelectSetting ms) {
            return new ArrayList<>(ms.getSelected());
        }
        if (setting instanceof ListSetting<?> ls) {
            return new ArrayList<>(ls.getSelectedIds());
        }
        if (setting instanceof MapSetting<?, ?> ms) {
            return ms.serializeEntries();
        }
        Object val = setting.get();
        if (val instanceof Enum<?> e) return slug(EnumNames.of(e));
        return val;
    }

    // ─── YAML helpers ───

    private Yaml createYaml() {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        return new Yaml(options);
    }

    /** Writes a map to a file atomically (temp → move). */
    private void writeYaml(Path target, Map<String, Object> data) throws IOException {
        Path dir = target.getParent();
        Files.createDirectories(dir);

        Path temp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try (Writer writer = Files.newBufferedWriter(temp)) {
            createYaml().dump(data, writer);
        }

        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Reads a YAML file into a map, or returns null if the file doesn't exist. */
    private Map<String, Object> readYaml(Path file) {
        if (!Files.exists(file)) return null;

        try (Reader reader = Files.newBufferedReader(file)) {
            return createYaml().load(reader);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[ConfigManager] Failed to read {}", file, e);
            return null;
        }
    }

    /** Loads the bundled default HUD layout from the jar resource, or null on failure. */
    private Map<String, Object> loadBundledDefaultHud() {
        try (java.io.InputStream is = getClass().getResourceAsStream("/assets/hackware/default/hud.yml")) {
            if (is == null) return null;
            try (Reader reader = new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8)) {
                return createYaml().load(reader);
            }
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[ConfigManager] Failed to load bundled default HUD", e);
            return null;
        }
    }

    // ─── Public API ───

    /**
     * Saves module states to {@code hackware/modules.yml} and each module's
    /**
     * Saves module states (enabled, future keybinds) to {@code hackware/modules.yml}.
     */
    public void saveStates() {
        ensureInitialized();
        if (loading) return;
        try {
            Map<String, Object> wrapper = new LinkedHashMap<>();
            wrapper.put("categories", serializeStates());
            writeYaml(statesFile, wrapper);
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ConfigManager] Failed to save module states", e);
        }
    }

    /**
     * Saves client-level settings to {@code hackware/client.yml}.
     */
    public void saveClientSettings() {
        ensureInitialized();
        try {
            if (!clientSettings.isEmpty()) {
                writeYaml(clientFile, new LinkedHashMap<>(clientSettings));
            }
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ConfigManager] Failed to save client settings", e);
        }
    }

    /**
     * Saves HUD settings to {@code hackware/hud.yml} in structured format.
     */
    public void saveHudSettings() {
        ensureInitialized();
        try {
            if (!hudSettings.isEmpty()) {
                writeYaml(hudFile, buildStructuredHud());
            }
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ConfigManager] Failed to save HUD settings", e);
        }
    }

    // ─── Structured HUD YAML helpers ───

    /** Global config keys (stored under the {@code config:} root in hud.yml). */
    private static final Set<String> HUD_CONFIG_KEYS = Set.of(
        "textScale", "fractionalScaling", "snapping", "snapDistance", "screenMargin"
    );

    /** Internal flat-map keys that don't appear directly in the structured YAML. */
    private static final Set<String> HUD_INTERNAL_KEYS = Set.of("groups", "userElements");

    /** Built-in elements: YAML type name → internal element ID. */
    private static final Map<String, String> BUILT_IN_ELEMENTS = Map.of(
            "HOTBAR_CLUSTER", "hotbar-cluster",
            "BOSS_BAR", "boss-bar",
            "XAERO_MINIMAP", "xaero-minimap");

    /** Convert the flat {@code hudSettings} map into the structured {@code config + elements} format. */
    private Map<String, Object> buildStructuredHud() {
        Map<String, Object> result = new LinkedHashMap<>();

        // 1. Config section
        Map<String, Object> config = new LinkedHashMap<>();
        for (String key : HUD_CONFIG_KEYS) {
            Object val = hudSettings.get("hud." + key);
            if (val != null) config.put(key, val);
        }
        result.put("config", config);

        // 1b. Theme section (HudTheme) — keys live as `hud.theme.<prop>` in the flat map.
        Map<String, Object> theme = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : hudSettings.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("hud.theme.")) continue;
            theme.put(key.substring("hud.theme.".length()), entry.getValue());
        }
        if (!theme.isEmpty()) result.put("theme", theme);

        // 2. Collect element type map: id → type
        Map<String, String> elementTypes = new LinkedHashMap<>();
        for (var bi : BUILT_IN_ELEMENTS.entrySet()) {
            elementTypes.put(bi.getValue(), bi.getKey());
        }
        Object rawUserElements = hudSettings.get("hud.userElements");
        if (rawUserElements instanceof List<?> list) {
            for (Object entry : list) {
                if (entry instanceof Map<?, ?> map) {
                    if (map.get("type") instanceof String type && map.get("id") instanceof String id) {
                        elementTypes.put(id, type);
                    }
                }
            }
        }

        // 3. Collect per-element data from flat keys (hud.<id>.<prop>)
        Map<String, Map<String, Object>> elementData = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : hudSettings.entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("hud.")) continue;
            String rest = key.substring(4);
            int dot = rest.indexOf('.');
            if (dot < 0) continue; // global/internal key, already handled
            String elemId = rest.substring(0, dot);
            String prop = rest.substring(dot + 1);
            if (HUD_CONFIG_KEYS.contains(elemId) || HUD_INTERNAL_KEYS.contains(elemId)) continue;
            if (!elementTypes.containsKey(elemId)) continue;
            elementData.computeIfAbsent(elemId, k -> new LinkedHashMap<>()).put(prop, entry.getValue());
        }

        // 4. Find which elements live inside groups
        Set<String> groupedIds = new HashSet<>();
        Object rawGroups = hudSettings.get("hud.groups");
        if (rawGroups instanceof List<?> groups) {
            collectGroupedIds(groups, groupedIds);
        }

        // 5. Build elements array
        List<Object> elements = new ArrayList<>();

        // 5a. Free-standing elements (not inside any group)
        for (Map.Entry<String, String> et : elementTypes.entrySet()) {
            String id = et.getKey();
            if (groupedIds.contains(id)) continue;
            Map<String, Object> obj = new LinkedHashMap<>();
            obj.put("type", et.getValue());
            Map<String, Object> data = elementData.get(id);
            if (data != null) obj.putAll(data);
            elements.add(obj);
        }

        // 5b. Root groups with children inlined
        if (rawGroups instanceof List<?> groups) {
            for (Object g : groups) {
                Map<String, Object> groupObj = serializeGroupToStructured(g, elementTypes, elementData);
                if (groupObj != null) elements.add(groupObj);
            }
        }

        result.put("elements", elements);
        return result;
    }

    /** Recursively collect element IDs that appear inside groups. */
    private void collectGroupedIds(List<?> groups, Set<String> ids) {
        for (Object g : groups) {
            if (!(g instanceof Map<?, ?> map)) continue;
            if (map.get("elements") instanceof List<?> elems) {
                for (Object e : elems) {
                    if (e instanceof String s) ids.add(s);
                }
            }
            if (map.get("groups") instanceof List<?> childGroups) {
                collectGroupedIds(childGroups, ids);
            }
        }
    }

    /** Convert an internal group map into the structured YAML format with inlined children. */
    private Map<String, Object> serializeGroupToStructured(Object rawGroup,
                                                            Map<String, String> elementTypes,
                                                            Map<String, Map<String, Object>> elementData) {
        if (!(rawGroup instanceof Map<?, ?> map)) return null;
        Map<String, Object> result = new LinkedHashMap<>();
        boolean isList = Boolean.TRUE.equals(map.get("list"));
        result.put("type", isList ? "LIST" : "GROUP");

        if (isList) {
            if (map.get("gap") instanceof Number n && n.intValue() != 0) result.put("gap", n.intValue());
            if (Boolean.TRUE.equals(map.get("horizontal"))) result.put("horizontal", true);
            if (map.get("hAlign") instanceof String s) result.put("hAlign", s);
            if (map.get("vAlign") instanceof String s) result.put("vAlign", s);
            if (map.get("expandAnchorX") instanceof String s) result.put("expandAnchorX", s);
            if (map.get("expandAnchorY") instanceof String s) result.put("expandAnchorY", s);

            // List placement comes from the first element — promote anchor to list
            if (map.get("elements") instanceof List<?> firstElems && !firstElems.isEmpty()) {
                for (Object fe : firstElems) {
                    if (fe instanceof String firstId) {
                        Map<String, Object> firstData = elementData.get(firstId);
                        if (firstData != null) {
                            if (firstData.get("anchor") != null) result.put("anchor", firstData.get("anchor"));
                        }
                        break;
                    }
                }
            }
        }

        List<Object> children = new ArrayList<>();
        List<?> groupsList = map.get("groups") instanceof List<?> g ? g : List.of();

        // Use childOrder for correct interleaving; fall back to elements-then-groups
        List<?> order;
        if (map.get("childOrder") instanceof List<?> co) {
            order = co;
        } else {
            List<Object> fallback = new ArrayList<>();
            if (map.get("elements") instanceof List<?> elems) {
                for (Object e : elems) if (e instanceof String) fallback.add(e);
            }
            for (int i = 0; i < groupsList.size(); i++) fallback.add(i);
            order = fallback;
        }

        for (Object entry : order) {
            if (entry instanceof String id) {
                Map<String, Object> child = new LinkedHashMap<>();
                child.put("type", elementTypes.getOrDefault(id, id));
                Map<String, Object> data = elementData.get(id);
                if (data != null) {
                    if (isList) {
                        for (var e : data.entrySet()) {
                            String key = e.getKey();
                            if (key.equals("anchor") || key.equals("ox") || key.equals("oy")) continue;
                            child.put(key, e.getValue());
                        }
                    } else {
                        child.putAll(data);
                    }
                }
                children.add(child);
            } else if (entry instanceof Number idx) {
                int i = idx.intValue();
                if (i >= 0 && i < groupsList.size()) {
                    Map<String, Object> childGroup = serializeGroupToStructured(groupsList.get(i), elementTypes, elementData);
                    if (childGroup != null) children.add(childGroup);
                }
            }
        }

        if (!children.isEmpty()) result.put("children", children);
        return result;
    }

    /** Counter for auto-generating element IDs when none are specified. */
    private int autoIdCounter = 0;

    /** Generate an ID for an element that has no explicit ID. */
    private String generateElementId(String type) {
        return type.toLowerCase() + "_" + System.nanoTime() + (autoIdCounter++);
    }

    /** Load the new structured YAML format into the flat {@code hudSettings} map. */
    private void loadStructuredHud(Map<String, Object> data) {
        hudSettings.clear();
        autoIdCounter = 0;

        // 1. Config section → flat keys
        if (data.get("config") instanceof Map<?, ?> config) {
            for (var entry : config.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    hudSettings.put("hud." + key, entry.getValue());
                }
            }
        }

        // 1b. Theme section → flat `hud.theme.<prop>` keys
        if (data.get("theme") instanceof Map<?, ?> theme) {
            for (var entry : theme.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    hudSettings.put("hud.theme." + key, entry.getValue());
                }
            }
        }

        // 2. Elements section → flat keys + internal group/userElement lists
        List<Map<String, Object>> groupsList = new ArrayList<>();
        List<Map<String, String>> userElementsList = new ArrayList<>();

        if (data.get("elements") instanceof List<?> elements) {
            for (Object rawElem : elements) {
                if (!(rawElem instanceof Map<?, ?> elemMap)) continue;
                String type = elemMap.get("type") instanceof String t ? t : null;
                if (type == null) continue;

                if (type.equalsIgnoreCase("group") || type.equalsIgnoreCase("list")) {
                    Map<String, Object> internalGroup = convertGroupToInternal(elemMap, userElementsList);
                    if (internalGroup != null) groupsList.add(internalGroup);
                } else {
                    String builtInId = BUILT_IN_ELEMENTS.get(type.toUpperCase());
                    String id = elemMap.get("id") instanceof String i ? i
                              : builtInId != null ? builtInId
                              : generateElementId(type);
                    flattenElementToSettings(elemMap, id);
                    if (builtInId == null && !BUILT_IN_ELEMENTS.containsValue(id)) {
                        Map<String, String> entry = new LinkedHashMap<>();
                        entry.put("type", type);
                        entry.put("id", id);
                        userElementsList.add(entry);
                    }
                }
            }
        }

        hudSettings.put("hud.groups", groupsList);
        hudSettings.put("hud.userElements", userElementsList);
    }

    /** Flatten a single element's properties into the flat {@code hudSettings} map. */
    private void flattenElementToSettings(Map<?, ?> elemMap, String id) {
        for (var entry : elemMap.entrySet()) {
            if (!(entry.getKey() instanceof String key)) continue;
            if (key.equals("type") || key.equals("id") || key.equals("children")) continue;
            hudSettings.put("hud." + id + "." + key, entry.getValue());
        }
    }

    /** Convert a structured group element into the internal group format. */
    private Map<String, Object> convertGroupToInternal(Map<?, ?> groupMap,
                                                       List<Map<String, String>> userElementsList) {
        Map<String, Object> internal = new LinkedHashMap<>();
        String type = groupMap.get("type") instanceof String t ? t.toUpperCase() : "GROUP";
        if (type.equals("LIST")) {
            internal.put("list", true);
            if (groupMap.get("gap") instanceof Number n) internal.put("gap", n.intValue());
            if (Boolean.TRUE.equals(groupMap.get("horizontal"))) internal.put("horizontal", true);
            if (groupMap.get("hAlign") instanceof String s) internal.put("hAlign", s);
            if (groupMap.get("vAlign") instanceof String s) internal.put("vAlign", s);
            if (groupMap.get("expandAnchorX") instanceof String s) internal.put("expandAnchorX", s);
            if (groupMap.get("expandAnchorY") instanceof String s) internal.put("expandAnchorY", s);
            // List-level anchor — will be applied to all children
            internal.put("listAnchor", groupMap.get("anchor"));
        }

        List<String> elementIds = new ArrayList<>();
        List<Map<String, Object>> childGroups = new ArrayList<>();
        List<Object> childOrder = new ArrayList<>();

        if (groupMap.get("children") instanceof List<?> children) {
            for (Object rawChild : children) {
                if (!(rawChild instanceof Map<?, ?> childMap)) continue;
                String childType = childMap.get("type") instanceof String ct ? ct : null;
                if (childType == null) continue;

                if (childType.equalsIgnoreCase("group") || childType.equalsIgnoreCase("list")) {
                    Map<String, Object> childGroup = convertGroupToInternal(childMap, userElementsList);
                    if (childGroup != null) {
                        childOrder.add(childGroups.size());
                        childGroups.add(childGroup);
                    }
                } else {
                    String builtInChildId = BUILT_IN_ELEMENTS.get(childType.toUpperCase());
                    String childId = childMap.get("id") instanceof String ci ? ci
                                   : builtInChildId != null ? builtInChildId
                                   : generateElementId(childType);
                    flattenElementToSettings(childMap, childId);
                    elementIds.add(childId);
                    childOrder.add(childId);
                    if (builtInChildId == null && !BUILT_IN_ELEMENTS.containsValue(childId)) {
                        Map<String, String> entry = new LinkedHashMap<>();
                        entry.put("type", childType);
                        entry.put("id", childId);
                        userElementsList.add(entry);
                    }
                }
            }
        }

        internal.put("elements", elementIds);
        internal.put("groups", childGroups);
        internal.put("childOrder", childOrder);

        // Apply list-level anchor to all children
        if (type.equals("LIST")) {
            Object listAnchor = internal.get("listAnchor");
            for (String id : elementIds) {
                if (listAnchor != null && !hudSettings.containsKey("hud." + id + ".anchor"))
                    hudSettings.put("hud." + id + ".anchor", listAnchor);
            }
            internal.remove("listAnchor");
        }

        return (elementIds.isEmpty() && childGroups.isEmpty()) ? null : internal;
    }

    /** Check whether YAML data uses the new structured format (has {@code config} or {@code elements} root keys). */
    private static boolean isStructuredHudFormat(Map<String, Object> data) {
        return data.containsKey("config") || data.containsKey("elements");
    }

    /**
     * Saves a single module's settings to {@code hackware/modules/<name>.yml}
     * with description comments above each property.
     */
    public void saveModuleSettings(Module module) {
        ensureInitialized();
        if (loading) return;
        if (module.getSettings().isEmpty()) return;
        try {
            Path settingsFile = modulesDir.resolve(moduleFileName(module));
            Map<String, Object> data = serializeSettings(module);
            Map<String, String> descriptions = buildDescriptionMap(module);

            // Build commented YAML
            StringBuilder sb = new StringBuilder();
            String moduleSlug = slug(module.getName());
            // Write root key (module slug) then its children with comments
            sb.append(moduleSlug).append(":\n");
            Object moduleData = data.get(moduleSlug);
            if (moduleData instanceof Map<?, ?>) {
                @SuppressWarnings("unchecked")
                Map<String, Object> moduleMap = (Map<String, Object>) moduleData;
                writeCommentedYaml(sb, moduleMap, 2, "", descriptions);
            }

            // Write atomically
            Path dir = settingsFile.getParent();
            Files.createDirectories(dir);
            Path temp = Files.createTempFile(dir, settingsFile.getFileName().toString(), ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp)) {
                writer.write(sb.toString());
            }
            try {
                Files.move(temp, settingsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, settingsFile, StandardCopyOption.REPLACE_EXISTING);
            }

            HackwareClient.LOGGER.debug("[ConfigManager] Saved settings for {} to {}", module.getName(), settingsFile);
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[ConfigManager] Failed to save settings for {}", module.getName(), e);
        }
    }

    /**
     * Saves everything (states + all module settings). Convenience for bulk operations.
     */
    public void save() {
        saveStates();
        saveClientSettings();
        for (Module module : ModuleManager.get().getModules()) {
            saveModuleSettings(module);
        }
    }

    /**
     * Loads module states from {@code hackware/modules.yml} and each module's
     * settings from {@code hackware/modules/<name>.yml}.
     * Must be called after modules have been registered.
     */
    public void load() {
        ensureInitialized();
        loading = true;
        try {

        // Purge leftover .tmp files from failed atomic writes
        purgeTmpFiles();

        // 1. Module states
        Map<String, Object> states = readYaml(statesFile);
        if (states != null) {
            // Unwrap 'categories' root key; fall back to raw map for legacy files
            Object categoriesObj = states.get("categories");
            @SuppressWarnings("unchecked")
            Map<String, Object> categoryMap = categoriesObj instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : states;
            deserializeStates(categoryMap);
            HackwareClient.LOGGER.info("[ConfigManager] Loaded module states from {}", statesFile);
        } else {
            HackwareClient.LOGGER.debug("[ConfigManager] No states file at {}, using defaults", statesFile);
        }

        // 2. Client-level settings from client.yml
        Map<String, Object> clientData = readYaml(clientFile);
        if (clientData != null) {
            clientSettings.clear();
            clientData.forEach((k, v) -> { if (k instanceof String s) clientSettings.put(s, v); });
            HackwareClient.LOGGER.info("[ConfigManager] Loaded client settings from {}", clientFile);
        } else {
            // Legacy: migrate client section from modules.yml
            if (states != null) {
                Object clientObj = states.get("client");
                if (clientObj instanceof Map<?, ?> clientMap) {
                    clientSettings.clear();
                    clientMap.forEach((k, v) -> { if (k instanceof String s) clientSettings.put(s, v); });
                    HackwareClient.LOGGER.info("[ConfigManager] Migrated client settings from modules.yml");
                }
            }
        }

        // 2b. HUD settings from hud.yml (with migration from client.yml and legacy flat format)
        Map<String, Object> hudData = readYaml(hudFile);
        if (hudData != null) {
            if (isStructuredHudFormat(hudData)) {
                loadStructuredHud(hudData);
                HackwareClient.LOGGER.info("[ConfigManager] Loaded structured HUD settings from {}", hudFile);
            } else {
                // Legacy flat format
                hudSettings.clear();
                hudData.forEach((k, v) -> { if (k instanceof String s) hudSettings.put(s, v); });
                HackwareClient.LOGGER.info("[ConfigManager] Loaded legacy HUD settings from {}", hudFile);
            }
        } else {
            // First launch or no hud.yml – load bundled default HUD layout
            Map<String, Object> defaultHud = loadBundledDefaultHud();
            if (defaultHud != null) {
                loadStructuredHud(defaultHud);
                HackwareClient.LOGGER.info("[ConfigManager] Loaded bundled default HUD layout");
            }
        }

        // 3. Per-module settings
        for (Module module : ModuleManager.get().getModules()) {
            if (module.getSettings().isEmpty()) continue;
            Path settingsFile = modulesDir.resolve(moduleFileName(module));
            Map<String, Object> data = readYaml(settingsFile);
            if (data != null) {
                deserializeSettings(module, data);
                HackwareClient.LOGGER.debug("[ConfigManager] Loaded settings for {} from {}", module.getName(), settingsFile);
            }
        }

        } finally {
            loading = false;
        }
    }

    /**
     * Deletes leftover {@code .tmp} files in the hackware config directory
     * and the modules subdirectory, which can be left behind when an atomic
     * write is interrupted (crash, forced exit, etc.).
     */
    private void purgeTmpFiles() {
        purgeTmpFilesIn(configDir);
        if (Files.isDirectory(modulesDir)) {
            purgeTmpFilesIn(modulesDir);
        }
    }

    private void purgeTmpFilesIn(Path dir) {
        try (var stream = Files.list(dir)) {
            stream.filter(p -> p.getFileName().toString().endsWith(".tmp"))
                  .forEach(p -> {
                      try {
                          Files.deleteIfExists(p);
                          HackwareClient.LOGGER.debug("[ConfigManager] Purged stale tmp file: {}", p.getFileName());
                      } catch (IOException e) {
                          HackwareClient.LOGGER.warn("[ConfigManager] Failed to delete tmp file: {}", p, e);
                      }
                  });
        } catch (IOException e) {
            HackwareClient.LOGGER.warn("[ConfigManager] Failed to list dir for tmp cleanup: {}", dir, e);
        }
    }

    // ─── Panel position helpers ───

    /**
     * Updates stored panel positions (will be written on next {@link #saveStates()}).
     * @param positions map of category slug → [x, y]
     */
    public void setPanelPositions(Map<String, int[]> positions) {
        panelPositions.clear();
        panelPositions.putAll(positions);
    }

    /**
     * Returns the panel positions loaded from {@code modules.yml}.
     * @return map of category slug → [x, y], empty if none saved
     */
    public Map<String, int[]> getPanelPositions() {
        return panelPositions;
    }

    // ─── Client settings helpers ───

    public void setClientSetting(String key, Object value) {
        clientSettings.put(key, value);
    }

    public Object getClientSetting(String key, Object defaultValue) {
        return clientSettings.getOrDefault(key, defaultValue);
    }

    public void setHudSetting(String key, Object value) {
        hudSettings.put(key, value);
    }

    public void removeHudSetting(String key) {
        hudSettings.remove(key);
    }

    public Object getHudSetting(String key, Object defaultValue) {
        return hudSettings.getOrDefault(key, defaultValue);
    }

    // ─── Relation color helpers ───

    /** Default friend color (cyan ARGB). */
    private static final int DEFAULT_FRIEND_COLOR = 0xFF00FFFF;
    /** Default enemy color (red ARGB). */
    private static final int DEFAULT_ENEMY_COLOR  = 0xFFFF0000;

    public int getFriendColor() {
        Object val = getClientSetting("friend-color", null);
        if (val instanceof String s) { try { return (int) Long.parseLong(s, 16); } catch (NumberFormatException ignored) {} }
        return DEFAULT_FRIEND_COLOR;
    }

    public void setFriendColor(int color) {
        setClientSetting("friend-color", String.format("%08X", color));
        saveClientSettings();
    }

    public int getEnemyColor() {
        Object val = getClientSetting("enemy-color", null);
        if (val instanceof String s) { try { return (int) Long.parseLong(s, 16); } catch (NumberFormatException ignored) {} }
        return DEFAULT_ENEMY_COLOR;
    }

    public void setEnemyColor(int color) {
        setClientSetting("enemy-color", String.format("%08X", color));
        saveClientSettings();
    }

    /** Returns the ARGB color for the given relation type. */
    public int getRelationColor(RelationsConfig.RelationType type) {
        return type == RelationsConfig.RelationType.ENEMY ? getEnemyColor() : getFriendColor();
    }

    // ─── Profile snapshot helpers ───

    /**
     * Creates a snapshot of all module states and settings.
     * Used by the profile system to save/restore configurations.
     *
     * @return map with "states" (module enabled/keybind) and "settings" (all module settings)
     */
    public Map<String, Object> createProfileSnapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();

        // Module states: enabled, keybind
        Map<String, Object> states = new LinkedHashMap<>();
        for (Module module : ModuleManager.get().getModules()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("enabled", module.isEnabled() && !module.isAlwaysEnabled());
            KeybindSetting kb = module.getKeybind();
            if (kb.isBound()) {
                Map<String, Object> keybindMap = new LinkedHashMap<>();
                keybindMap.put("key", KeybindSetting.keyCodeToGlfwName(kb.get()));
                if (kb.getMode() == KeybindSetting.KeybindMode.HOLD) {
                    keybindMap.put("hold", true);
                }
                entry.put("keybind", keybindMap);
            }
            states.put(slug(module.getName()), entry);
        }
        snapshot.put("states", states);

        // Module settings
        Map<String, Object> allSettings = new LinkedHashMap<>();
        for (Module module : ModuleManager.get().getModules()) {
            if (module.getSettings().isEmpty()) continue;
            Map<String, Object> serialized = serializeSettings(module);
            String moduleSlug = slug(module.getName());
            Object moduleData = serialized.get(moduleSlug);
            if (moduleData != null) {
                allSettings.put(moduleSlug, moduleData);
            }
        }
        snapshot.put("settings", allSettings);

        return snapshot;
    }

    /**
     * Restores module states and settings from a profile snapshot.
     *
     * @param snapshot map with "states" and "settings" keys (as produced by {@link #createProfileSnapshot()})
     */
    @SuppressWarnings("unchecked")
    public void loadProfileSnapshot(Map<String, Object> snapshot) {
        if (snapshot == null) return;
        loading = true;
        try {
            // Restore states
            Object statesObj = snapshot.get("states");
            if (statesObj instanceof Map<?, ?> statesMap) {
                for (Module module : ModuleManager.get().getModules()) {
                    String moduleSlug = slug(module.getName());
                    Object entryObj = statesMap.get(moduleSlug);
                    if (!(entryObj instanceof Map<?, ?> entryMap)) continue;

                    Object enabledObj = entryMap.get("enabled");
                    if (enabledObj instanceof Boolean enabled) {
                        if (module.isEnabled() != enabled && !module.isAlwaysEnabled()) {
                            module.toggle();
                        }
                    }

                    Object keybindObj = entryMap.get("keybind");
                    if (keybindObj instanceof Map<?, ?> keybindRaw) {
                        Map<String, Object> keybindMap = (Map<String, Object>) keybindRaw;
                        Object keyObj = keybindMap.get("key");
                        if (keyObj instanceof String keyStr) {
                            module.getKeybind().setValue(KeybindSetting.keyNameToCode(keyStr));
                        }
                        Object holdObj = keybindMap.get("hold");
                        module.getKeybind().setMode(
                                (holdObj instanceof Boolean hold && hold)
                                        ? KeybindSetting.KeybindMode.HOLD
                                        : KeybindSetting.KeybindMode.TOGGLE);
                    } else {
                        module.getKeybind().unbind();
                    }
                }
            }

            // Restore settings
            Object settingsObj = snapshot.get("settings");
            if (settingsObj instanceof Map<?, ?> settingsMap) {
                for (Module module : ModuleManager.get().getModules()) {
                    if (module.getSettings().isEmpty()) continue;
                    String moduleSlug = slug(module.getName());
                    Object moduleData = settingsMap.get(moduleSlug);
                    if (moduleData == null) continue;

                    // Wrap into the format deserializeSettings expects
                    Map<String, Object> wrapped = new LinkedHashMap<>();
                    wrapped.put(moduleSlug, moduleData);
                    deserializeSettings(module, wrapped);
                }
            }
        } finally {
            loading = false;
        }

        // Save the restored state to disk
        saveStates();
        for (Module module : ModuleManager.get().getModules()) {
            saveModuleSettings(module);
        }
    }

    /**
     * Creates a snapshot containing only the modules in the given category.
     * The result has the same shape as {@link #createProfileSnapshot()} (states + settings),
     * plus a {@code scope} marker and {@code target} (the category display name).
     */
    public Map<String, Object> createCategorySnapshot(Category category) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("scope", "category");
        snapshot.put("target", category.getDisplayName());

        Map<String, Object> states = new LinkedHashMap<>();
        Map<String, Object> allSettings = new LinkedHashMap<>();
        for (Module module : ModuleManager.get().getModules()) {
            if (module.getCategory() != category) continue;
            appendModuleSnapshot(module, states, allSettings);
        }
        snapshot.put("states", states);
        snapshot.put("settings", allSettings);
        return snapshot;
    }

    /**
     * Creates a snapshot containing only a single module's state and settings.
     */
    public Map<String, Object> createModuleSnapshot(Module module) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("scope", "module");
        snapshot.put("target", module.getName());

        Map<String, Object> states = new LinkedHashMap<>();
        Map<String, Object> allSettings = new LinkedHashMap<>();
        appendModuleSnapshot(module, states, allSettings);
        snapshot.put("states", states);
        snapshot.put("settings", allSettings);
        return snapshot;
    }

    private void appendModuleSnapshot(Module module, Map<String, Object> states, Map<String, Object> allSettings) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("enabled", module.isEnabled() && !module.isAlwaysEnabled());
        KeybindSetting kb = module.getKeybind();
        if (kb.isBound()) {
            Map<String, Object> keybindMap = new LinkedHashMap<>();
            keybindMap.put("key", KeybindSetting.keyCodeToGlfwName(kb.get()));
            if (kb.getMode() == KeybindSetting.KeybindMode.HOLD) {
                keybindMap.put("hold", true);
            }
            entry.put("keybind", keybindMap);
        }
        String moduleSlug = slug(module.getName());
        states.put(moduleSlug, entry);

        if (!module.getSettings().isEmpty()) {
            Map<String, Object> serialized = serializeSettings(module);
            Object moduleData = serialized.get(moduleSlug);
            if (moduleData != null) {
                allSettings.put(moduleSlug, moduleData);
            }
        }
    }

    /**
     * Restores ONLY modules listed in the snapshot's states/settings maps. Other modules are
     * left untouched. Used for per-category and per-module imports.
     *
     * @return number of modules touched
     */
    @SuppressWarnings("unchecked")
    public int loadPartialSnapshot(Map<String, Object> snapshot) {
        if (snapshot == null) return 0;
        Object statesObj = snapshot.get("states");
        Object settingsObj = snapshot.get("settings");
        if (!(statesObj instanceof Map<?, ?> statesMap) && !(settingsObj instanceof Map<?, ?>)) return 0;

        // Build slug -> Module lookup once.
        Map<String, Module> bySlug = new LinkedHashMap<>();
        for (Module m : ModuleManager.get().getModules()) {
            bySlug.put(slug(m.getName()), m);
        }

        int touched = 0;
        loading = true;
        try {
            // Restore states (only for modules in the snapshot).
            if (statesObj instanceof Map<?, ?> sm) {
                for (Map.Entry<?, ?> e : sm.entrySet()) {
                    Module module = bySlug.get(String.valueOf(e.getKey()));
                    if (module == null) continue;
                    if (!(e.getValue() instanceof Map<?, ?> entryMap)) continue;

                    Object enabledObj = entryMap.get("enabled");
                    if (enabledObj instanceof Boolean enabled) {
                        if (module.isEnabled() != enabled && !module.isAlwaysEnabled()) {
                            module.toggle();
                        }
                    }
                    Object keybindObj = entryMap.get("keybind");
                    if (keybindObj instanceof Map<?, ?> keybindRaw) {
                        Map<String, Object> keybindMap = (Map<String, Object>) keybindRaw;
                        Object keyObj = keybindMap.get("key");
                        if (keyObj instanceof String keyStr) {
                            module.getKeybind().setValue(KeybindSetting.keyNameToCode(keyStr));
                        }
                        Object holdObj = keybindMap.get("hold");
                        module.getKeybind().setMode(
                                (holdObj instanceof Boolean hold && hold)
                                        ? KeybindSetting.KeybindMode.HOLD
                                        : KeybindSetting.KeybindMode.TOGGLE);
                    }
                    touched++;
                }
            }

            // Restore settings (only for modules in the snapshot).
            if (settingsObj instanceof Map<?, ?> sm) {
                for (Map.Entry<?, ?> e : sm.entrySet()) {
                    String moduleSlug = String.valueOf(e.getKey());
                    Module module = bySlug.get(moduleSlug);
                    if (module == null || module.getSettings().isEmpty()) continue;
                    Map<String, Object> wrapped = new LinkedHashMap<>();
                    wrapped.put(moduleSlug, e.getValue());
                    deserializeSettings(module, wrapped);
                }
            }
        } finally {
            loading = false;
        }

        saveStates();
        for (Module module : ModuleManager.get().getModules()) {
            if (bySlug.containsValue(module)) saveModuleSettings(module);
        }
        return touched;
    }

    /** Returns the root hackware config directory path. */
    public Path getConfigDir() {
        ensureInitialized();
        return configDir;
    }
}
