package me.hackware.client.systems.config;

import me.hackware.client.HackwareClient;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import org.lwjgl.glfw.GLFW;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

/**
 * YAML-backed storage for user-defined macros.
 * Saves to {@code <instance>/hackware/macros.yml}.
 *
 * <p>Each macro has a name, a keybind (GLFW key code), and an ordered list of
 * chat messages / commands to execute when the keybind is pressed.
 */
public class MacroConfig {

    private static final MacroConfig INSTANCE = new MacroConfig();

    private final Path configDir;
    private final Path configFile;
    private final List<Macro> macros = new ArrayList<>();

    private MacroConfig() {
        Path gameDir = net.minecraft.client.Minecraft.getInstance().gameDirectory.toPath();
        this.configDir = gameDir.resolve("hackware");
        this.configFile = configDir.resolve("macros.yml");
    }

    public static MacroConfig get() {
        return INSTANCE;
    }

    // ─── Macro entry ───

    public static class Macro {
        private String name;
        private int keyCode;
        private final List<String> commands = new ArrayList<>();

        public Macro(String name, int keyCode, List<String> commands) {
            this.name = name;
            this.keyCode = keyCode;
            if (commands != null) this.commands.addAll(commands);
        }

        public Macro(String name) {
            this(name, GLFW.GLFW_KEY_UNKNOWN, null);
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public int getKeyCode() { return keyCode; }
        public void setKeyCode(int keyCode) { this.keyCode = keyCode; }

        public List<String> getCommands() { return commands; }
        public void setCommands(List<String> commands) {
            this.commands.clear();
            this.commands.addAll(commands);
        }

        public boolean isBound() { return keyCode != GLFW.GLFW_KEY_UNKNOWN; }

        /** Returns a human-readable name for the bound key, or "..." if unbound. */
        public String getKeyName() {
            if (keyCode == GLFW.GLFW_KEY_UNKNOWN) return "...";
            if (KeybindSetting.isMouseButton(keyCode)) {
                int btn = KeybindSetting.toMouseButton(keyCode);
                return switch (btn) {
                    case GLFW.GLFW_MOUSE_BUTTON_LEFT   -> "MOUSE1";
                    case GLFW.GLFW_MOUSE_BUTTON_RIGHT  -> "MOUSE2";
                    case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> "MOUSE3";
                    default -> "MOUSE" + (btn + 1);
                };
            }
            String name = GLFW.glfwGetKeyName(keyCode, 0);
            if (name != null) return name.toUpperCase();
            return KeybindSetting.keyCodeToGlfwName(keyCode)
                    .replace("GLFW_KEY_", "")
                    .replace("GLFW_MOUSE_BUTTON_", "MOUSE");
        }

        /** Returns {@code true} if the bound key/mouse button is currently pressed. */
        public boolean isDown(long windowHandle) {
            if (keyCode == GLFW.GLFW_KEY_UNKNOWN) return false;
            if (KeybindSetting.isMouseButton(keyCode)) {
                return GLFW.glfwGetMouseButton(windowHandle, KeybindSetting.toMouseButton(keyCode)) == GLFW.GLFW_PRESS;
            }
            return GLFW.glfwGetKey(windowHandle, keyCode) == GLFW.GLFW_PRESS;
        }

        /** Transient state for rising-edge detection. */
        private boolean wasDown = false;
        public boolean wasDown() { return wasDown; }
        public void setWasDown(boolean wasDown) { this.wasDown = wasDown; }
    }

    // ─── List access ───

    public List<Macro> getAll() {
        return Collections.unmodifiableList(macros);
    }

    public void add(Macro macro) {
        macros.add(macro);
        save();
    }

    public void remove(Macro macro) {
        macros.remove(macro);
        save();
    }

    /** Replaces an existing macro at the same list index (for edits). */
    public void update(Macro macro) {
        save();
    }

    // ─── Serialization ───

    @SuppressWarnings("unchecked")
    public void load() {
        macros.clear();
        if (!Files.exists(configFile)) return;

        try (Reader reader = Files.newBufferedReader(configFile)) {
            DumperOptions opts = new DumperOptions();
            opts.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            Yaml yaml = new Yaml(opts);
            Map<String, Object> root = yaml.load(reader);
            if (root == null) return;

            Object macrosObj = root.get("macros");
            if (!(macrosObj instanceof List<?> macroList)) return;

            for (Object item : macroList) {
                if (!(item instanceof Map<?, ?> raw)) continue;
                Map<String, Object> map = (Map<String, Object>) raw;

                String name = map.get("name") instanceof String s ? s : "Unnamed";
                int keyCode = GLFW.GLFW_KEY_UNKNOWN;
                Object keyObj = map.get("key");
                if (keyObj instanceof String keyStr) {
                    keyCode = KeybindSetting.keyNameToCode(keyStr);
                } else if (keyObj instanceof Number keyNum) {
                    keyCode = keyNum.intValue();
                }

                List<String> commands = new ArrayList<>();
                Object cmdsObj = map.get("commands");
                if (cmdsObj instanceof List<?> cmdsList) {
                    for (Object c : cmdsList) {
                        commands.add(String.valueOf(c));
                    }
                }

                macros.add(new Macro(name, keyCode, commands));
            }
            HackwareClient.LOGGER.info("[MacroConfig] Loaded {} macros from {}", macros.size(), configFile);
        } catch (Exception e) {
            HackwareClient.LOGGER.error("[MacroConfig] Failed to load macros", e);
        }
    }

    public void save() {
        try {
            Files.createDirectories(configDir);

            List<Map<String, Object>> macroList = new ArrayList<>();
            for (Macro macro : macros) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("name", macro.getName());
                if (macro.isBound()) {
                    entry.put("key", KeybindSetting.keyCodeToGlfwName(macro.getKeyCode()));
                }
                entry.put("commands", new ArrayList<>(macro.getCommands()));
                macroList.add(entry);
            }

            Map<String, Object> root = new LinkedHashMap<>();
            root.put("macros", macroList);

            DumperOptions opts = new DumperOptions();
            opts.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            opts.setPrettyFlow(true);
            opts.setIndent(2);
            Yaml yaml = new Yaml(opts);

            Path temp = Files.createTempFile(configDir, configFile.getFileName().toString(), ".tmp");
            try (Writer writer = Files.newBufferedWriter(temp)) {
                yaml.dump(root, writer);
            }
            try {
                Files.move(temp, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, configFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            HackwareClient.LOGGER.error("[MacroConfig] Failed to save macros", e);
        }
    }
}
