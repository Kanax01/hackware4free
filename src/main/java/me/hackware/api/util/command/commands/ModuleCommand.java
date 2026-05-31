package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.client.systems.modules.Module;
import me.hackware.api.util.EnumNames;
import me.hackware.client.systems.modules.settings.*;

import java.util.*;

/**
 * Per-module command that allows toggling and configuring settings from chat.
 * <p>
 * Syntax:
 * <ul>
 *   <li>{@code .<module>} — toggle module on/off</li>
 *   <li>{@code .<module> <path>} — print current value</li>
 *   <li>{@code .<module> <path> <value>} — set value</li>
 * </ul>
 * Setting paths use camelCase dot notation: {@code targets.players}, {@code throughWalls.range}.
 * <p>
 * Boolean / SettingGroup (toggleable): {@code true}/{@code false}/{@code toggle}<br>
 * Color: {@code #RRGGBB} or {@code #RRGGBBAA}; toggleable colors also accept
 *        {@code true}/{@code false}/{@code toggle}<br>
 * Enum: value name (case-insensitive)<br>
 * Number: numeric value<br>
 * List / MultiSelect / Map: {@code add}/{@code rm}/{@code ls} subcommands
 *        (aliases: {@code remove}/{@code delete} for rm, {@code list} for ls)
 */
public class ModuleCommand extends CommandUtil {

    private final Module module;

    public ModuleCommand(Module module) {
        super(
                module.getName().toLowerCase(),
                "Configure " + module.getName(),
                "<setting> [value]"
        );
        this.module = module;
    }

    // ═════════════════════════════════════════════════════════════
    //  Execute
    // ═════════════════════════════════════════════════════════════

    @Override
    public void execute(String[] args) {
        // No args → toggle the module
        if (args.length == 0) {
            module.toggle();
            return;
        }

        String path = args[0];

        // Module-specific sub-command (e.g. ".logoutspots resend")
        if (module.getSubCommands().stream().anyMatch(c -> c.equalsIgnoreCase(path))) {
            if (module.handleSubCommand(args)) return;
        }

        Setting<?> setting = resolvePath(path);
        if (setting == null) {
            feedbackError("Unknown setting '&f" + path + "&c'.");
            return;
        }

        // No value → print current value
        if (args.length == 1) {
            printValue(setting, path);
            return;
        }

        // Dispatch to type-specific handler
        String valueStr = args[1];

        if (setting instanceof ListSetting<?> ls) {
            handleList(ls, path, args);
        } else if (setting instanceof MultiSelectSetting ms) {
            handleMultiSelect(ms, path, args);
        } else if (setting instanceof MapSetting<?, ?> map) {
            handleMap(map, path, args);
        } else if (setting instanceof ColorSetting cs) {
            handleColor(cs, path, valueStr);
        } else if (setting instanceof SettingGroup sg) {
            handleGroup(sg, path, valueStr);
        } else if (setting instanceof BooleanSetting bs) {
            handleBoolean(bs, path, valueStr);
        } else if (setting instanceof EnumSetting<?> es) {
            handleEnum(es, path, valueStr);
        } else if (setting instanceof NumberSetting<?> ns) {
            handleNumber(ns, path, valueStr);
        } else if (setting instanceof StringSetting ss) {
            String val = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            ss.setValue(val);
            feedback("&f" + path + "&7 set to &b" + val + "&7.");
        } else {
            feedbackError("Cannot set '&f" + path + "&c' from command.");
        }
    }

    // ═════════════════════════════════════════════════════════════
    //  Print value
    // ═════════════════════════════════════════════════════════════

    private void printValue(Setting<?> setting, String path) {
        if (setting instanceof SettingGroup sg) {
            if (sg.isToggleable()) {
                feedback("&f" + path + "&7 = " + boolColor(sg.get()) + "&7.");
            } else {
                List<String> names = new ArrayList<>();
                for (Setting<?> c : sg.getChildren()) names.add(toCamelCase(c.getName()));
                feedback("&f" + path + "&7 children: &b" + String.join("&7, &b", names) + "&7.");
            }
        } else if (setting instanceof BooleanSetting bs) {
            feedback("&f" + path + "&7 = " + boolColor(bs.get()) + "&7.");
        } else if (setting instanceof ColorSetting cs) {
            String hex = "#" + formatColor(cs);
            if (cs.isToggleable()) {
                feedback("&f" + path + "&7 = &b" + hex + " " + boolColor(cs.isEnabled()) + "&7.");
            } else {
                feedback("&f" + path + "&7 = &b" + hex + "&7.");
            }
        } else if (setting instanceof EnumSetting<?> es) {
            List<String> valid = new ArrayList<>();
            for (Object e : es.getValues()) valid.add(EnumNames.of((Enum<?>) e).toLowerCase());
            feedback("&f" + path + "&7 = &b" + EnumNames.of(es.get()).toLowerCase()
                    + "&7. Options: &f" + String.join("&7, &f", valid) + "&7.");
        } else if (setting instanceof NumberSetting<?> ns) {
            StringBuilder sb = new StringBuilder("&f" + path + "&7 = &b" + ns.get());
            if (ns.getMin() != null || ns.getMax() != null) {
                sb.append("&7 (");
                if (ns.getMin() != null) sb.append("min &f").append(ns.getMin());
                if (ns.getMin() != null && ns.getMax() != null) sb.append("&7, ");
                if (ns.getMax() != null) sb.append("max &f").append(ns.getMax());
                sb.append("&7)");
            }
            feedback(sb.append("&7.").toString());
        } else if (setting instanceof ListSetting<?> ls) {
            feedback("&f" + path + "&7: &b" + ls.selectedCount() + "&7 selected. "
                    + "Subcommands: &fadd&7, &frm&7, &fls&7.");
        } else if (setting instanceof MultiSelectSetting ms) {
            feedback("&f" + path + "&7: &b" + ms.selectedCount() + "&7 selected. "
                    + "Subcommands: &fadd&7, &frm&7, &fls&7.");
        } else if (setting instanceof MapSetting<?, ?> map) {
            feedback("&f" + path + "&7: &b" + map.entryCount() + "&7 entries. "
                    + "Subcommands: &fadd&7, &frm&7, &fls&7.");
        } else {
            feedback("&f" + path + "&7 = &b" + setting.get() + "&7.");
        }
    }

    // ═════════════════════════════════════════════════════════════
    //  Type handlers
    // ═════════════════════════════════════════════════════════════

    private void handleBoolean(BooleanSetting bs, String path, String val) {
        if (val.equalsIgnoreCase("toggle")) bs.toggle();
        else bs.setValue(parseBoolean(val));
        feedback("&f" + path + "&7 set to " + boolColor(bs.get()) + "&7.");
    }

    private void handleGroup(SettingGroup sg, String path, String val) {
        if (!sg.isToggleable()) {
            feedbackError("'&f" + path + "&c' is a non-toggleable group.");
            return;
        }
        if (val.equalsIgnoreCase("toggle")) sg.toggle();
        else sg.setValue(parseBoolean(val));
        feedback("&f" + path + "&7 set to " + boolColor(sg.get()) + "&7.");
    }

    private void handleColor(ColorSetting cs, String path, String val) {
        // Toggleable colors accept true/false/toggle
        if (cs.isToggleable() && isToggleWord(val)) {
            if (val.equalsIgnoreCase("toggle")) cs.toggle();
            else cs.setEnabled(parseBoolean(val));
            feedback("&f" + path + "&7 " + boolColor(cs.isEnabled()) + "&7.");
            return;
        }
        String hex = val.startsWith("#") ? val.substring(1) : val;
        try {
            int color = (int) Long.parseLong(hex, 16);
            cs.setValue(color);
            feedback("&f" + path + "&7 set to &b#" + hex.toUpperCase() + "&7.");
        } catch (NumberFormatException e) {
            feedbackError("Invalid color '&f" + val + "&c'. Expected &f#RRGGBB&c or &f#RRGGBBAA&c.");
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void handleEnum(EnumSetting<?> es, String path, String val) {
        for (Object e : es.getValues()) {
            if (EnumNames.of((Enum<?>) e).equalsIgnoreCase(val)) {
                ((EnumSetting) es).setValue((Enum) e);
                feedback("&f" + path + "&7 set to &b" + EnumNames.of((Enum<?>) e).toLowerCase() + "&7.");
                return;
            }
        }
        List<String> valid = new ArrayList<>();
        for (Object e : es.getValues()) valid.add(EnumNames.of((Enum<?>) e).toLowerCase());
        feedbackError("Invalid value '&f" + val + "&c'. Valid: &f" + String.join("&c, &f", valid) + "&c.");
    }

    private void handleNumber(NumberSetting<?> ns, String path, String val) {
        try {
            ns.setFromDouble(Double.parseDouble(val));
            feedback("&f" + path + "&7 set to &b" + ns.get() + "&7.");
        } catch (NumberFormatException e) {
            feedbackError("Invalid number '&f" + val + "&c'.");
        }
    }

    // ─── List / MultiSelect / Map ───────────────────────────────

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void handleList(ListSetting<?> ls, String path, String[] args) {
        String action = args[1].toLowerCase();
        ListSetting raw = ls;

        switch (action) {
            case "ls", "list" -> {
                if (ls.isEditable()) {
                    List<?> entries = ls.getEntries();
                    if (entries.isEmpty()) {
                        feedback("&f" + path + "&7 is empty.");
                    } else {
                        feedback("&f" + path + "&7 entries:");
                        for (int i = 0; i < entries.size(); i++) {
                            feedback("  &7" + i + ". &b" + raw.getIdMapper().apply(entries.get(i)));
                        }
                    }
                } else {
                    Set<?> selected = ls.getSelected();
                    if (selected.isEmpty()) {
                        feedback("&f" + path + "&7 has nothing selected.");
                    } else {
                        List<String> ids = new ArrayList<>();
                        for (Object item : selected) ids.add((String) raw.getIdMapper().apply(item));
                        feedback("&f" + path + "&7 selected: &b" + String.join("&7, &b", ids) + "&7.");
                    }
                }
            }
            case "add" -> {
                if (args.length < 3) { feedbackError("Usage: &f" + path + " add <id>"); return; }
                String id = args[2];
                Object item = raw.fromId(id);
                if (item == null) { feedbackError("Unknown item '&f" + id + "&c'."); return; }
                if (!raw.isSelected(item)) raw.toggle(item);
                feedback("&f" + path + "&7: added &b" + id + "&7.");
            }
            case "rm", "remove", "delete" -> {
                if (ls.isEditable()) {
                    // Editable mode — accept index or id
                    if (args.length < 3) { feedbackError("Usage: &f" + path + " rm <index|id>"); return; }
                    String id = args[2];
                    try {
                        int idx = Integer.parseInt(id);
                        Object entry = ls.getEntry(idx);
                        if (entry == null) { feedbackError("Index out of range."); return; }
                        String label = (String) raw.getIdMapper().apply(entry);
                        ls.removeEntry(idx);
                        feedback("&f" + path + "&7: removed &b" + label + "&7.");
                    } catch (NumberFormatException e) {
                        // Try by id — search entries
                        for (int i = 0; i < ls.entryCount(); i++) {
                            if (raw.getIdMapper().apply(ls.getEntry(i)).equals(id)) {
                                ls.removeEntry(i);
                                feedback("&f" + path + "&7: removed &b" + id + "&7.");
                                return;
                            }
                        }
                        feedbackError("Unknown entry '&f" + id + "&c'.");
                    }
                } else {
                    if (args.length < 3) { feedbackError("Usage: &f" + path + " rm <id>"); return; }
                    String id = args[2];
                    Object item = raw.fromId(id);
                    if (item == null) { feedbackError("Unknown item '&f" + id + "&c'."); return; }
                    if (raw.isSelected(item)) raw.toggle(item);
                    feedback("&f" + path + "&7: removed &b" + id + "&7.");
                }
            }
            default -> feedbackError("Unknown action '&f" + action + "&c'. Use &fadd&c, &frm&c, or &fls&c.");
        }
    }

    private void handleMultiSelect(MultiSelectSetting ms, String path, String[] args) {
        String action = args[1].toLowerCase();

        switch (action) {
            case "ls", "list" -> {
                Set<String> selected = ms.getSelected();
                if (selected.isEmpty()) {
                    feedback("&f" + path + "&7 has nothing selected.");
                } else {
                    feedback("&f" + path + "&7 selected: &b" + String.join("&7, &b", selected) + "&7.");
                }
            }
            case "add" -> {
                if (args.length < 3) { feedbackError("Usage: &f" + path + " add <id>"); return; }
                String id = args[2];
                if (!ms.isSelected(id)) ms.toggle(id);
                feedback("&f" + path + "&7: added &b" + id + "&7.");
            }
            case "rm", "remove", "delete" -> {
                if (args.length < 3) { feedbackError("Usage: &f" + path + " rm <id>"); return; }
                String id = args[2];
                if (ms.isSelected(id)) ms.toggle(id);
                feedback("&f" + path + "&7: removed &b" + id + "&7.");
            }
            default -> feedbackError("Unknown action '&f" + action + "&c'. Use &fadd&c, &frm&c, or &fls&c.");
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void handleMap(MapSetting<?, ?> map, String path, String[] args) {
        String action = args[1].toLowerCase();
        MapSetting raw = map;

        switch (action) {
            case "ls", "list" -> {
                Map<?, ?> entries = map.getEntries();
                if (entries.isEmpty()) {
                    feedback("&f" + path + "&7 is empty.");
                } else {
                    feedback("&f" + path + "&7 entries:");
                    for (Map.Entry<?, ?> e : entries.entrySet()) {
                        String keyId = (String) raw.getIdMapper().apply(e.getKey());
                        String valStr = map.getValueType() == MapSetting.MapValueType.COLOR
                                ? "#" + String.format("%06X", ((Number) e.getValue()).intValue() & 0xFFFFFF)
                                : String.valueOf(e.getValue());
                        feedback("  &b" + keyId + "&7 = &b" + valStr);
                    }
                }
            }
            case "add" -> {
                if (args.length < 3) { feedbackError("Usage: &f" + path + " add <id>"); return; }
                String id = args[2];
                Object key = raw.fromId(id);
                if (key == null) { feedbackError("Unknown key '&f" + id + "&c'."); return; }
                if (!raw.containsKey(key)) raw.toggle(key);
                feedback("&f" + path + "&7: added &b" + id + "&7.");
            }
            case "rm", "remove", "delete" -> {
                if (args.length < 3) { feedbackError("Usage: &f" + path + " rm <id>"); return; }
                String id = args[2];
                Object key = raw.fromId(id);
                if (key == null) { feedbackError("Unknown key '&f" + id + "&c'."); return; }
                raw.remove(key);
                feedback("&f" + path + "&7: removed &b" + id + "&7.");
            }
            case "set" -> {
                if (args.length < 4) { feedbackError("Usage: &f" + path + " set <id> <value>"); return; }
                String id = args[2];
                String val = args[3];
                Object key = raw.fromId(id);
                if (key == null) { feedbackError("Unknown key '&f" + id + "&c'."); return; }
                if (map.getValueType() == MapSetting.MapValueType.COLOR) {
                    String hex = val.startsWith("#") ? val.substring(1) : val;
                    try {
                        int color = (int) Long.parseLong(hex, 16);
                        raw.put(key, color);
                        feedback("&f" + path + "&7: &b" + id + "&7 set to &b#" + hex.toUpperCase() + "&7.");
                    } catch (NumberFormatException e) {
                        feedbackError("Invalid color '&f" + val + "&c'.");
                    }
                } else {
                    feedbackError("Unsupported value type for '&f" + path + "&c'.");
                }
            }
            default -> feedbackError("Unknown action '&f" + action + "&c'. Use &fadd&c, &frm&c, &fls&c, or &fset&c.");
        }
    }

    // ═════════════════════════════════════════════════════════════
    //  Path resolution
    // ═════════════════════════════════════════════════════════════

    /**
     * Resolve a dot-separated camelCase path to a {@link Setting}.
     * Example: {@code "throughWalls.targets.players"} walks
     * SettingGroup(Through Walls) → SettingGroup(Targets) → BooleanSetting(Players).
     */
    private Setting<?> resolvePath(String path) {
        String[] segments = path.split("\\.");
        return resolveInList(module.getSettings(), segments, 0);
    }

    private Setting<?> resolveInList(List<Setting<?>> settings, String[] segments, int depth) {
        String target = segments[depth];
        for (Setting<?> s : settings) {
            if (toCamelCase(s.getName()).equalsIgnoreCase(target)) {
                if (depth == segments.length - 1) return s;
                if (s instanceof SettingGroup sg) {
                    return resolveInList(sg.getChildren(), segments, depth + 1);
                }
                return null; // not a group, can't descend further
            }
        }
        return null;
    }

    // ═════════════════════════════════════════════════════════════
    //  Suggestions
    // ═════════════════════════════════════════════════════════════

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length <= 1) {
            // Suggest setting paths
            String partial = args.length == 1 ? args[0].toLowerCase() : "";
            List<String> paths = new ArrayList<>();
            collectPaths(module.getSettings(), "", paths);
            // Include module-specific sub-commands
            paths.addAll(module.getSubCommands());
            List<String> results = new ArrayList<>();
            for (String p : paths) {
                if (p.toLowerCase().startsWith(partial)) results.add(p);
            }
            return results;
        }

        if (args.length == 2) {
            String path = args[0];
            String partial = args[1].toLowerCase();
            Setting<?> setting = resolvePath(path);
            if (setting == null) return Collections.emptyList();
            return getValueSuggestions(setting, path, partial);
        }

        if (args.length == 3) {
            String path = args[0];
            Setting<?> setting = resolvePath(path);
            if (setting == null) return Collections.emptyList();
            String action = args[1].toLowerCase();
            String partial = args[2].toLowerCase();
            return getItemSuggestions(setting, path, action, partial);
        }

        return Collections.emptyList();
    }

    /** Collect all reachable setting paths (camelCase dot notation). */
    private void collectPaths(List<Setting<?>> settings, String prefix, List<String> out) {
        for (Setting<?> s : settings) {
            if (s instanceof KeybindSetting) continue; // not useful from command
            String key = toCamelCase(s.getName());
            String full = prefix.isEmpty() ? key : prefix + "." + key;
            out.add(full);
            if (s instanceof SettingGroup sg) {
                collectPaths(sg.getChildren(), full, out);
            }
        }
    }

    private List<String> getValueSuggestions(Setting<?> setting, String path, String partial) {
        List<String> results = new ArrayList<>();

        if (setting instanceof ListSetting || setting instanceof MultiSelectSetting) {
            for (String cmd : List.of("add", "rm", "ls")) {
                if (cmd.startsWith(partial)) results.add(path + " " + cmd);
            }
        } else if (setting instanceof MapSetting) {
            for (String cmd : List.of("add", "rm", "ls", "set")) {
                if (cmd.startsWith(partial)) results.add(path + " " + cmd);
            }
        } else if (setting instanceof ColorSetting cs) {
            if (cs.isToggleable()) {
                for (String v : List.of("true", "false", "toggle")) {
                    if (v.startsWith(partial)) results.add(path + " " + v);
                }
            }
            String hex = "#" + formatColor(cs);
            if (hex.toLowerCase().startsWith(partial)) results.add(path + " " + hex);
        } else if (setting instanceof SettingGroup sg) {
            if (sg.isToggleable()) {
                for (String v : List.of("true", "false", "toggle")) {
                    if (v.startsWith(partial)) results.add(path + " " + v);
                }
            }
        } else if (setting instanceof BooleanSetting) {
            for (String v : List.of("true", "false", "toggle")) {
                if (v.startsWith(partial)) results.add(path + " " + v);
            }
        } else if (setting instanceof EnumSetting<?> es) {
            for (Object e : es.getValues()) {
                String name = EnumNames.of((Enum<?>) e).toLowerCase();
                if (name.startsWith(partial)) results.add(path + " " + name);
            }
        } else if (setting instanceof NumberSetting<?> ns) {
            String current = String.valueOf(ns.get());
            if (current.toLowerCase().startsWith(partial)) results.add(path + " " + current);
        }

        return results;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<String> getItemSuggestions(Setting<?> setting, String path, String action, String partial) {
        List<String> results = new ArrayList<>();

        if (setting instanceof ListSetting<?> ls) {
            ListSetting raw = ls;
            if (action.equals("add") || action.equals("rm") || action.equals("remove")
                    || action.equals("delete") || action.equals("toggle")) {
                for (Object item : ls.getOptions()) {
                    String id = (String) raw.getIdMapper().apply(item);
                    if (id.toLowerCase().startsWith(partial)) results.add(path + " " + action + " " + id);
                }
            }
        } else if (setting instanceof MapSetting<?, ?> map) {
            MapSetting raw = map;
            if (action.equals("add") || action.equals("rm") || action.equals("remove")
                    || action.equals("delete") || action.equals("set")) {
                for (Object key : map.getOptions()) {
                    String id = (String) raw.getIdMapper().apply(key);
                    if (id.toLowerCase().startsWith(partial)) results.add(path + " " + action + " " + id);
                }
            }
        }

        return results;
    }

    // ═════════════════════════════════════════════════════════════
    //  Utility
    // ═════════════════════════════════════════════════════════════

    /**
     * Converts a setting display name to camelCase.
     * {@code "Show Health"} → {@code "showHealth"},
     * {@code "Through Walls"} → {@code "throughWalls"}.
     */
    static String toCamelCase(String name) {
        String[] parts = name.split("\\W+");
        if (parts.length == 0) return name.toLowerCase();
        StringBuilder sb = new StringBuilder(parts[0].toLowerCase());
        for (int i = 1; i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                sb.append(Character.toUpperCase(parts[i].charAt(0)));
                if (parts[i].length() > 1) sb.append(parts[i].substring(1).toLowerCase());
            }
        }
        return sb.toString();
    }

    private String formatColor(ColorSetting cs) {
        int v = cs.get();
        return cs.isAlphaEnabled() ? String.format("%08X", v) : String.format("%06X", v & 0xFFFFFF);
    }

    private boolean parseBoolean(String s) {
        return s.equalsIgnoreCase("true") || s.equals("1")
                || s.equalsIgnoreCase("on") || s.equalsIgnoreCase("yes");
    }

    private boolean isToggleWord(String s) {
        return s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false") || s.equalsIgnoreCase("toggle");
    }

    private String boolColor(boolean b) {
        return b ? "&atrue" : "&cfalse";
    }

    private void feedback(String msg) {
        String color = module.getCategory().getHexColor();
        ChatUtils.send("&8[&b\u2139&8] &7[&#" + color + module.getName() + "&7] " + msg);
    }

    private void feedbackError(String msg) {
        String color = module.getCategory().getHexColor();
        ChatUtils.send("&8[&c\u26A0&8] &7[&#" + color + module.getName() + "&7] &c" + msg);
    }
}
