package me.hackware.client.systems.modules.settings;

import org.lwjgl.glfw.GLFW;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * A setting that stores a keybind (GLFW key code) and its activation mode.
 * <p>
 * The value is the GLFW key code ({@link GLFW#GLFW_KEY_UNKNOWN} = unbound).
 * The mode determines whether the keybind toggles the module or activates it
 * only while held.
 */
public class KeybindSetting extends Setting<Integer> {

    public enum KeybindMode { TOGGLE, HOLD }

    // ─── Mouse button encoding ───
    // Mouse button N is stored as -(MOUSE_OFFSET + N) so it never collides
    // with GLFW key codes (≥ 32) or GLFW_KEY_UNKNOWN (-1).
    private static final int MOUSE_OFFSET = 100;

    /** Returns {@code true} if the stored code represents a mouse button. */
    public static boolean isMouseButton(int code) { return code <= -MOUSE_OFFSET; }

    /** Encodes a GLFW mouse button (0–7) into the internal code. */
    public static int fromMouseButton(int button) { return -(MOUSE_OFFSET + button); }

    /** Decodes the internal code back to a GLFW mouse button (0–7). */
    public static int toMouseButton(int code) { return -(code + MOUSE_OFFSET); }

    private KeybindMode mode = KeybindMode.TOGGLE;

    /** Transient state for toggle edge detection (not persisted). */
    private boolean wasDown = false;

    public KeybindSetting(String name) {
        super(name);
        defaultValue(GLFW.GLFW_KEY_UNKNOWN);
    }

    public KeybindSetting(String name, String description) {
        super(name, description);
        defaultValue(GLFW.GLFW_KEY_UNKNOWN);
    }

    public KeybindSetting(String name, int defaultKey) {
        super(name);
        defaultValue(defaultKey);
    }

    public KeybindSetting(String name, String description, int defaultKey) {
        super(name, description);
        defaultValue(defaultKey);
    }

    // ─── Fluent configuration ───

    public KeybindSetting mode(KeybindMode mode) { this.mode = mode; return this; }
    @Override public KeybindSetting displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public KeybindSetting defaultValue(Integer defaultValue) { super.defaultValue(defaultValue); return this; }
    @Override public KeybindSetting description(String description) { super.description(description); return this; }
    @Override public KeybindSetting group(String group) { super.group(group); return this; }
    @Override public KeybindSetting visible(boolean visible) { super.visible(visible); return this; }
    @Override public KeybindSetting visible(BooleanSupplier visible) { super.visible(visible); return this; }

    // ─── Getters / setters ───

    public KeybindMode getMode() { return mode; }
    public void setMode(KeybindMode mode) {
        this.mode = mode;
        // Trigger save through owner
        if (getOwner() != null) {
            var configManager = me.hackware.client.systems.config.ConfigManager.get();
            configManager.saveModuleSettings(getOwner());
        }
    }

    public boolean isBound() { return get() != GLFW.GLFW_KEY_UNKNOWN; }

    public void unbind() { setValue(GLFW.GLFW_KEY_UNKNOWN); }

    public boolean wasDown() { return wasDown; }
    public void setWasDown(boolean wasDown) { this.wasDown = wasDown; }

    public void cycleMode() {
        setMode(mode == KeybindMode.TOGGLE ? KeybindMode.HOLD : KeybindMode.TOGGLE);
    }

    /** Returns a human-readable name for the bound key / mouse button, or "..." if unbound. */
    public String getKeyName() {
        int key = get();
        if (key == GLFW.GLFW_KEY_UNKNOWN) return "...";
        // Mouse buttons
        if (isMouseButton(key)) {
            int btn = toMouseButton(key);
            return switch (btn) {
                case GLFW.GLFW_MOUSE_BUTTON_LEFT   -> "MOUSE1";
                case GLFW.GLFW_MOUSE_BUTTON_RIGHT  -> "MOUSE2";
                case GLFW.GLFW_MOUSE_BUTTON_MIDDLE -> "MOUSE3";
                default -> "MOUSE" + (btn + 1);
            };
        }
        String name = GLFW.glfwGetKeyName(key, 0);
        if (name != null) return name.toUpperCase();
        // Fallback for named keys without printable names
        return switch (key) {
            case GLFW.GLFW_KEY_SPACE -> "SPACE";
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "LSHIFT";
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RSHIFT";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "LCTRL";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCTRL";
            case GLFW.GLFW_KEY_LEFT_ALT -> "LALT";
            case GLFW.GLFW_KEY_RIGHT_ALT -> "RALT";
            case GLFW.GLFW_KEY_TAB -> "TAB";
            case GLFW.GLFW_KEY_CAPS_LOCK -> "CAPS";
            case GLFW.GLFW_KEY_ENTER -> "ENTER";
            case GLFW.GLFW_KEY_BACKSPACE -> "BKSP";
            case GLFW.GLFW_KEY_DELETE -> "DEL";
            case GLFW.GLFW_KEY_INSERT -> "INS";
            case GLFW.GLFW_KEY_HOME -> "HOME";
            case GLFW.GLFW_KEY_END -> "END";
            case GLFW.GLFW_KEY_PAGE_UP -> "PGUP";
            case GLFW.GLFW_KEY_PAGE_DOWN -> "PGDN";
            case GLFW.GLFW_KEY_UP -> "UP";
            case GLFW.GLFW_KEY_DOWN -> "DOWN";
            case GLFW.GLFW_KEY_LEFT -> "LEFT";
            case GLFW.GLFW_KEY_RIGHT -> "RIGHT";
            case GLFW.GLFW_KEY_F1 -> "F1";
            case GLFW.GLFW_KEY_F2 -> "F2";
            case GLFW.GLFW_KEY_F3 -> "F3";
            case GLFW.GLFW_KEY_F4 -> "F4";
            case GLFW.GLFW_KEY_F5 -> "F5";
            case GLFW.GLFW_KEY_F6 -> "F6";
            case GLFW.GLFW_KEY_F7 -> "F7";
            case GLFW.GLFW_KEY_F8 -> "F8";
            case GLFW.GLFW_KEY_F9 -> "F9";
            case GLFW.GLFW_KEY_F10 -> "F10";
            case GLFW.GLFW_KEY_F11 -> "F11";
            case GLFW.GLFW_KEY_F12 -> "F12";
            case GLFW.GLFW_KEY_KP_0 -> "KP0";
            case GLFW.GLFW_KEY_KP_1 -> "KP1";
            case GLFW.GLFW_KEY_KP_2 -> "KP2";
            case GLFW.GLFW_KEY_KP_3 -> "KP3";
            case GLFW.GLFW_KEY_KP_4 -> "KP4";
            case GLFW.GLFW_KEY_KP_5 -> "KP5";
            case GLFW.GLFW_KEY_KP_6 -> "KP6";
            case GLFW.GLFW_KEY_KP_7 -> "KP7";
            case GLFW.GLFW_KEY_KP_8 -> "KP8";
            case GLFW.GLFW_KEY_KP_9 -> "KP9";
            case GLFW.GLFW_KEY_KP_DECIMAL -> "KP.";
            case GLFW.GLFW_KEY_KP_DIVIDE -> "KP/";
            case GLFW.GLFW_KEY_KP_MULTIPLY -> "KP*";
            case GLFW.GLFW_KEY_KP_SUBTRACT -> "KP-";
            case GLFW.GLFW_KEY_KP_ADD -> "KP+";
            case GLFW.GLFW_KEY_KP_ENTER -> "KPENTER";
            case GLFW.GLFW_KEY_KP_EQUAL -> "KP=";
            case GLFW.GLFW_KEY_NUM_LOCK -> "NUM";
            case GLFW.GLFW_KEY_PRINT_SCREEN -> "PRNT";
            case GLFW.GLFW_KEY_SCROLL_LOCK -> "SCRL";
            case GLFW.GLFW_KEY_PAUSE -> "PAUSE";
            default -> "KEY" + key;
        };
    }

    // ─── Named key → GLFW code lookup ───

    private static final Map<String, Integer> NAME_TO_CODE = new LinkedHashMap<>();
    static {
        // Populate from the same set used in getKeyName()
        NAME_TO_CODE.put("SPACE", GLFW.GLFW_KEY_SPACE);
        NAME_TO_CODE.put("LSHIFT", GLFW.GLFW_KEY_LEFT_SHIFT);
        NAME_TO_CODE.put("RSHIFT", GLFW.GLFW_KEY_RIGHT_SHIFT);
        NAME_TO_CODE.put("LCTRL", GLFW.GLFW_KEY_LEFT_CONTROL);
        NAME_TO_CODE.put("RCTRL", GLFW.GLFW_KEY_RIGHT_CONTROL);
        NAME_TO_CODE.put("LALT", GLFW.GLFW_KEY_LEFT_ALT);
        NAME_TO_CODE.put("RALT", GLFW.GLFW_KEY_RIGHT_ALT);
        NAME_TO_CODE.put("TAB", GLFW.GLFW_KEY_TAB);
        NAME_TO_CODE.put("CAPS", GLFW.GLFW_KEY_CAPS_LOCK);
        NAME_TO_CODE.put("ENTER", GLFW.GLFW_KEY_ENTER);
        NAME_TO_CODE.put("BKSP", GLFW.GLFW_KEY_BACKSPACE);
        NAME_TO_CODE.put("DEL", GLFW.GLFW_KEY_DELETE);
        NAME_TO_CODE.put("INS", GLFW.GLFW_KEY_INSERT);
        NAME_TO_CODE.put("HOME", GLFW.GLFW_KEY_HOME);
        NAME_TO_CODE.put("END", GLFW.GLFW_KEY_END);
        NAME_TO_CODE.put("PGUP", GLFW.GLFW_KEY_PAGE_UP);
        NAME_TO_CODE.put("PGDN", GLFW.GLFW_KEY_PAGE_DOWN);
        NAME_TO_CODE.put("UP", GLFW.GLFW_KEY_UP);
        NAME_TO_CODE.put("DOWN", GLFW.GLFW_KEY_DOWN);
        NAME_TO_CODE.put("LEFT", GLFW.GLFW_KEY_LEFT);
        NAME_TO_CODE.put("RIGHT", GLFW.GLFW_KEY_RIGHT);
        for (int i = 1; i <= 12; i++) NAME_TO_CODE.put("F" + i, GLFW.GLFW_KEY_F1 + i - 1);
        for (int i = 0; i <= 9; i++) NAME_TO_CODE.put("KP" + i, GLFW.GLFW_KEY_KP_0 + i);
        NAME_TO_CODE.put("KP.", GLFW.GLFW_KEY_KP_DECIMAL);
        NAME_TO_CODE.put("KP/", GLFW.GLFW_KEY_KP_DIVIDE);
        NAME_TO_CODE.put("KP*", GLFW.GLFW_KEY_KP_MULTIPLY);
        NAME_TO_CODE.put("KP-", GLFW.GLFW_KEY_KP_SUBTRACT);
        NAME_TO_CODE.put("KP+", GLFW.GLFW_KEY_KP_ADD);
        NAME_TO_CODE.put("KPENTER", GLFW.GLFW_KEY_KP_ENTER);
        NAME_TO_CODE.put("KP=", GLFW.GLFW_KEY_KP_EQUAL);
        NAME_TO_CODE.put("NUM", GLFW.GLFW_KEY_NUM_LOCK);
        NAME_TO_CODE.put("PRNT", GLFW.GLFW_KEY_PRINT_SCREEN);
        NAME_TO_CODE.put("SCRL", GLFW.GLFW_KEY_SCROLL_LOCK);
        NAME_TO_CODE.put("PAUSE", GLFW.GLFW_KEY_PAUSE);
    }

    /**
     * Resolves a key name string (as produced by {@link #getKeyName()}) back to a GLFW key code.
     * Returns {@link GLFW#GLFW_KEY_UNKNOWN} if the name is unrecognised.
     */
    public static int keyNameToCode(String name) {
        if (name == null || name.equals("...")) return GLFW.GLFW_KEY_UNKNOWN;
        String upper = name.toUpperCase();
        // Check GLFW_MOUSE_BUTTON_ prefix (e.g. from config)
        if (upper.startsWith("GLFW_MOUSE_BUTTON_")) {
            String suffix = upper.substring("GLFW_".length()); // "MOUSE_BUTTON_N"
            Integer code = GLFW_NAME_TO_CODE.get(suffix);
            if (code != null) return code;
        }
        // Check GLFW_KEY_ prefix format first
        if (upper.startsWith("GLFW_KEY_")) {
            String suffix = upper.substring("GLFW_KEY_".length());
            Integer code = GLFW_NAME_TO_CODE.get(suffix);
            if (code != null) return code;
        }
        // Short mouse name: MOUSE1 .. MOUSE8
        if (upper.startsWith("MOUSE") && upper.length() <= 6) {
            try {
                int n = Integer.parseInt(upper.substring(5)); // 1-based
                if (n >= 1 && n <= 8) return fromMouseButton(n - 1);
            } catch (NumberFormatException ignored) {}
        }
        // Check special-name map first
        Integer code = NAME_TO_CODE.get(upper);
        if (code != null) return code;
        // KEYnnn fallback
        if (upper.startsWith("KEY")) {
            try { return Integer.parseInt(upper.substring(3)); } catch (NumberFormatException ignored) {}
        }
        // Single printable character — use glfwGetKeyScancode inverse isn't available,
        // but we can match A-Z / 0-9 to GLFW constants directly
        if (upper.length() == 1) {
            char c = upper.charAt(0);
            if (c >= 'A' && c <= 'Z') return GLFW.GLFW_KEY_A + (c - 'A');
            if (c >= '0' && c <= '9') return GLFW.GLFW_KEY_0 + (c - '0');
        }
        return GLFW.GLFW_KEY_UNKNOWN;
    }

    // ─── GLFW key code → GLFW constant name ───

    private static final Map<Integer, String> CODE_TO_GLFW_NAME = new LinkedHashMap<>();
    private static final Map<String, Integer> GLFW_NAME_TO_CODE = new LinkedHashMap<>();
    static {
        // Letters
        for (int i = 0; i < 26; i++) {
            String name = String.valueOf((char)('A' + i));
            CODE_TO_GLFW_NAME.put(GLFW.GLFW_KEY_A + i, "GLFW_KEY_" + name);
            GLFW_NAME_TO_CODE.put(name, GLFW.GLFW_KEY_A + i);
        }
        // Digits
        for (int i = 0; i <= 9; i++) {
            CODE_TO_GLFW_NAME.put(GLFW.GLFW_KEY_0 + i, "GLFW_KEY_" + i);
            GLFW_NAME_TO_CODE.put(String.valueOf(i), GLFW.GLFW_KEY_0 + i);
        }
        // Function keys
        for (int i = 1; i <= 25; i++) {
            int code = GLFW.GLFW_KEY_F1 + i - 1;
            CODE_TO_GLFW_NAME.put(code, "GLFW_KEY_F" + i);
            GLFW_NAME_TO_CODE.put("F" + i, code);
        }
        // Keypad
        for (int i = 0; i <= 9; i++) {
            CODE_TO_GLFW_NAME.put(GLFW.GLFW_KEY_KP_0 + i, "GLFW_KEY_KP_" + i);
            GLFW_NAME_TO_CODE.put("KP_" + i, GLFW.GLFW_KEY_KP_0 + i);
        }
        // Named keys
        Map.of(
            GLFW.GLFW_KEY_SPACE, "SPACE",
            GLFW.GLFW_KEY_APOSTROPHE, "APOSTROPHE",
            GLFW.GLFW_KEY_COMMA, "COMMA",
            GLFW.GLFW_KEY_MINUS, "MINUS",
            GLFW.GLFW_KEY_PERIOD, "PERIOD",
            GLFW.GLFW_KEY_SLASH, "SLASH",
            GLFW.GLFW_KEY_SEMICOLON, "SEMICOLON",
            GLFW.GLFW_KEY_EQUAL, "EQUAL",
            GLFW.GLFW_KEY_LEFT_BRACKET, "LEFT_BRACKET",
            GLFW.GLFW_KEY_BACKSLASH, "BACKSLASH"
        ).forEach((c, n) -> { CODE_TO_GLFW_NAME.put(c, "GLFW_KEY_" + n); GLFW_NAME_TO_CODE.put(n, c); });
        Map.of(
            GLFW.GLFW_KEY_RIGHT_BRACKET, "RIGHT_BRACKET",
            GLFW.GLFW_KEY_GRAVE_ACCENT, "GRAVE_ACCENT",
            GLFW.GLFW_KEY_ESCAPE, "ESCAPE",
            GLFW.GLFW_KEY_ENTER, "ENTER",
            GLFW.GLFW_KEY_TAB, "TAB",
            GLFW.GLFW_KEY_BACKSPACE, "BACKSPACE",
            GLFW.GLFW_KEY_INSERT, "INSERT",
            GLFW.GLFW_KEY_DELETE, "DELETE",
            GLFW.GLFW_KEY_RIGHT, "RIGHT",
            GLFW.GLFW_KEY_LEFT, "LEFT"
        ).forEach((c, n) -> { CODE_TO_GLFW_NAME.put(c, "GLFW_KEY_" + n); GLFW_NAME_TO_CODE.put(n, c); });
        Map.of(
            GLFW.GLFW_KEY_DOWN, "DOWN",
            GLFW.GLFW_KEY_UP, "UP",
            GLFW.GLFW_KEY_PAGE_UP, "PAGE_UP",
            GLFW.GLFW_KEY_PAGE_DOWN, "PAGE_DOWN",
            GLFW.GLFW_KEY_HOME, "HOME",
            GLFW.GLFW_KEY_END, "END",
            GLFW.GLFW_KEY_CAPS_LOCK, "CAPS_LOCK",
            GLFW.GLFW_KEY_SCROLL_LOCK, "SCROLL_LOCK",
            GLFW.GLFW_KEY_NUM_LOCK, "NUM_LOCK",
            GLFW.GLFW_KEY_PRINT_SCREEN, "PRINT_SCREEN"
        ).forEach((c, n) -> { CODE_TO_GLFW_NAME.put(c, "GLFW_KEY_" + n); GLFW_NAME_TO_CODE.put(n, c); });
        Map.of(
            GLFW.GLFW_KEY_PAUSE, "PAUSE",
            GLFW.GLFW_KEY_LEFT_SHIFT, "LEFT_SHIFT",
            GLFW.GLFW_KEY_LEFT_CONTROL, "LEFT_CONTROL",
            GLFW.GLFW_KEY_LEFT_ALT, "LEFT_ALT",
            GLFW.GLFW_KEY_LEFT_SUPER, "LEFT_SUPER",
            GLFW.GLFW_KEY_RIGHT_SHIFT, "RIGHT_SHIFT",
            GLFW.GLFW_KEY_RIGHT_CONTROL, "RIGHT_CONTROL",
            GLFW.GLFW_KEY_RIGHT_ALT, "RIGHT_ALT",
            GLFW.GLFW_KEY_RIGHT_SUPER, "RIGHT_SUPER",
            GLFW.GLFW_KEY_MENU, "MENU"
        ).forEach((c, n) -> { CODE_TO_GLFW_NAME.put(c, "GLFW_KEY_" + n); GLFW_NAME_TO_CODE.put(n, c); });
        Map.of(
            GLFW.GLFW_KEY_KP_DECIMAL, "KP_DECIMAL",
            GLFW.GLFW_KEY_KP_DIVIDE, "KP_DIVIDE",
            GLFW.GLFW_KEY_KP_MULTIPLY, "KP_MULTIPLY",
            GLFW.GLFW_KEY_KP_SUBTRACT, "KP_SUBTRACT",
            GLFW.GLFW_KEY_KP_ADD, "KP_ADD",
            GLFW.GLFW_KEY_KP_ENTER, "KP_ENTER",
            GLFW.GLFW_KEY_KP_EQUAL, "KP_EQUAL"
        ).forEach((c, n) -> { CODE_TO_GLFW_NAME.put(c, "GLFW_KEY_" + n); GLFW_NAME_TO_CODE.put(n, c); });
        // Unknown
        CODE_TO_GLFW_NAME.put(GLFW.GLFW_KEY_UNKNOWN, "GLFW_KEY_UNKNOWN");
        GLFW_NAME_TO_CODE.put("UNKNOWN", GLFW.GLFW_KEY_UNKNOWN);
        // Mouse buttons (stored as negative offset codes)
        for (int i = 0; i <= 7; i++) {
            int code = fromMouseButton(i);
            String glfwName = "GLFW_MOUSE_BUTTON_" + (i + 1);
            CODE_TO_GLFW_NAME.put(code, glfwName);
            GLFW_NAME_TO_CODE.put("MOUSE_BUTTON_" + (i + 1), code);
        }
    }

    /**
     * Returns the GLFW constant name for a key code (e.g. {@code "GLFW_KEY_L"}).
     * Falls back to {@code "GLFW_KEY_UNKNOWN"} for unmapped codes.
     */
    public static String keyCodeToGlfwName(int keyCode) {
        return CODE_TO_GLFW_NAME.getOrDefault(keyCode, "GLFW_KEY_UNKNOWN");
    }

    // ─── Input polling ───

    /**
     * Polls the current state of this keybind (keyboard key or mouse button).
     * Returns {@code true} if the bound input is currently pressed.
     */
    public boolean isDown(long windowHandle) {
        int code = get();
        if (code == GLFW.GLFW_KEY_UNKNOWN) return false;
        if (isMouseButton(code)) {
            return GLFW.glfwGetMouseButton(windowHandle, toMouseButton(code)) == GLFW.GLFW_PRESS;
        }
        return GLFW.glfwGetKey(windowHandle, code) == GLFW.GLFW_PRESS;
    }
}
