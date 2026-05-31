package me.hackware.client.systems.modules;

import me.hackware.api.event.EventBus;
import me.hackware.api.util.ChatUtils;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.Setting;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public abstract class Module {
    private final String name;
    private final String description;
    private final Category category;
    private boolean enabled = false;
    private final List<Setting<?>> settings = new ArrayList<>();

    // ─── Keybind (persisted in modules.yml, not per-module config) ───
    private final KeybindSetting keybind = new KeybindSetting("Keybind", "Key to toggle or hold this module");

    // ─── Hide Feedback (persisted in modules.yml, not per-module config) ───
    private final BooleanSetting hideFeedback = new BooleanSetting("Hide Feedback", "Suppress toggle feedback", false);

    // ─── GUI state (persisted in modules.yml) ───
    private boolean guiExpanded = false;
    private final Set<String> expandedGroupSlugs = new HashSet<>();

    public Module(String name, String description, Category category) {
        if (name.contains(" ")) {
            throw new IllegalArgumentException("Module name must not contain spaces: \"" + name + "\"");
        }
        this.name = name;
        this.description = description;
        this.category = category;
        keybind.setOwner(this);
    }

    public String getName() { return name; }
    public String getDescription() { return description; }
    public Category getCategory() { return category; }
    public boolean isEnabled() { return enabled || isAlwaysEnabled(); }
    public boolean isAlwaysEnabled() { return false; }
    public List<Setting<?>> getSettings() { return settings; }

    public KeybindSetting getKeybind() { return keybind; }

    public BooleanSetting getHideFeedback() { return hideFeedback; }

    public boolean isGuiExpanded() { return guiExpanded; }
    public void setGuiExpanded(boolean expanded) { this.guiExpanded = expanded; }
    public Set<String> getExpandedGroupSlugs() { return expandedGroupSlugs; }

    /**
     * Registers a setting with this module and returns it.
     * Usage: {@code addSetting(new NumberSetting("Range").defaultValue(4.0).min(1.0).max(6.0).step(0.1))}
     */
    protected <S extends Setting<?>> S addSettings(S setting) {
        setting.setOwner(this);
        settings.add(setting);
        return setting;
    }

    /** Registers multiple settings at once. */
    protected void addSettings(Setting<?>... settings) {
        for (Setting<?> setting : settings) addSettings(setting);
    }

    public void toggle() {
        if (isAlwaysEnabled()) return;
        enabled = !enabled;
        if (enabled) {
            EventBus.get().register(this);
            onEnable();
        } else {
            onDisable();
            EventBus.get().unregister(this);
        }
        ConfigManager.get().saveStates();

        if (!hideFeedback.get()) {
            String state = enabled ? "&aon" : "&coff";
            ChatUtils.sendKeyed("toggle:" + name,
                    prefix() + "Toggled module&7: " + state + "&7.");
        }
    }

    public void setEnabled(boolean enabled) {
        if (this.enabled != enabled) toggle();
    }

    /** Sets enabled state during config loading (no toggle callbacks, no save). */
    public void loadEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Activates a module that was loaded as enabled from config.
     * Registers to the event bus and calls onEnable() without saving config.
     */
    public void activateFromConfig() {
        if (enabled || isAlwaysEnabled()) {
            EventBus.get().register(this);
            onEnable();
        }
    }

    protected void onEnable() {}
    protected void onDisable() {}

    /**
     * Optional module-specific sub-commands invokable as
     * {@code .<module> <verb> [args]}.  Override {@link #getSubCommands()} to
     * list verbs (for tab completion) and {@link #handleSubCommand(String[])}
     * to handle them.  Return {@code true} from the handler when the verb
     * was recognised, so {@code ModuleCommand} doesn't try to resolve it as
     * a setting path.
     */
    public java.util.List<String> getSubCommands() { return java.util.Collections.emptyList(); }

    /** @see #getSubCommands() */
    public boolean handleSubCommand(String[] args) { return false; }

    /**
     * Returns a short info/meta string for this module, displayed in the HUD module list.
     * Override in subclasses to provide live info (e.g., CPS, mode, damage).
     * Return {@code null} to show no info.
     */
    public String getInfoString() { return null; }

    // ─── Chat feedback ────────────────────────────────────────────

    private String prefix() {
        return "&8[&b\u2139&8] &7[&#" + category.getHexColor() + name + "&7] &f";
    }

    /**
     * Sends an informational message to the player's chat with the standard
     * {@code [ℹ] [ModuleName]} prefix. Replaces any previous message with
     * the same module-level key so repeated calls don't spam.
     */
    protected void info(String message) {
        ChatUtils.sendKeyed("info:" + name, prefix() + message);
    }

    /**
     * Sends an informational message with a custom dedup key.
     * Useful when a module needs several independent keyed messages.
     */
    protected void info(String key, String message) {
        ChatUtils.sendKeyed(key, prefix() + message);
    }
}
