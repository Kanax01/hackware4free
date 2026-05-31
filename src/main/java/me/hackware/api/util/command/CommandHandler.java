package me.hackware.api.util.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import me.hackware.api.util.ChatUtils;
import me.hackware.client.systems.config.ConfigManager;

/**
 * Singleton command manager. Handles dispatching chat input to registered
 * commands and providing tab-completion suggestions.
 */
public class CommandHandler {

    private static final CommandHandler INSTANCE = new CommandHandler();

    private final List<CommandUtil> commands = new ArrayList<>();
    private String prefix;

    private CommandHandler() {
        // Load saved prefix or use default
        Object saved = ConfigManager.get().getClientSetting("command-prefix", ".");
        this.prefix = saved.toString();
    }

    public static CommandHandler get() {
        return INSTANCE;
    }

    // ─── Registration ────────────────────────────────────────────

    public void register(CommandUtil command) {
        commands.add(command);
    }

    public List<CommandUtil> getCommands() {
        return commands;
    }

    // ─── Prefix ──────────────────────────────────────────────────

    public String getPrefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix;
        ConfigManager.get().setClientSetting("command-prefix", prefix);
        ConfigManager.get().saveClientSettings();
    }

    // ─── Dispatch ────────────────────────────────────────────────

    /**
     * Attempt to handle a chat message as a command.
     * @param message the raw chat message (without leading /)
     * @return true if the message was handled as a command, false otherwise
     */
    public boolean dispatch(String message) {
        if (!message.startsWith(prefix)) return false;

        String stripped = message.substring(prefix.length()).trim();
        if (stripped.isEmpty()) return true; // prefix alone → swallow

        String[] parts = stripped.split("\\s+");
        String cmdName = parts[0].toLowerCase();
        String[] args = parts.length > 1 ? Arrays.copyOfRange(parts, 1, parts.length) : new String[0];

        for (CommandUtil cmd : commands) {
            if (cmd.getName().equalsIgnoreCase(cmdName)) {
                cmd.execute(args);
                return true;
            }
        }

        // Unknown command — give feedback
        ChatUtils.send("&8[&c\u26A0&8] &cUnknown command '&f" + cmdName + "&c'.");
        return true;
    }

    // ─── Suggestions ─────────────────────────────────────────────

    /**
     * Get tab-completion suggestions for the current chat input.
     * @param input the full chat input string
     * @return list of full suggestion strings (including prefix)
     */
    public List<String> getSuggestions(String input) {
        List<String> results = new ArrayList<>();
        if (!input.startsWith(prefix)) return results;

        String stripped = input.substring(prefix.length());
        String[] parts = stripped.split("\\s+", -1); // -1 to keep trailing empty

        if (parts.length <= 1) {
            // Completing the command name
            String partial = parts.length == 1 ? parts[0].toLowerCase() : "";
            for (CommandUtil cmd : commands) {
                if (cmd.getName().toLowerCase().startsWith(partial)) {
                    results.add(prefix + cmd.getName());
                }
            }
        } else {
            // Completing arguments for a known command
            String cmdName = parts[0].toLowerCase();
            String[] argParts = Arrays.copyOfRange(parts, 1, parts.length);
            for (CommandUtil cmd : commands) {
                if (cmd.getName().equalsIgnoreCase(cmdName)) {
                    for (String s : cmd.getSuggestions(argParts)) {
                        results.add(prefix + cmd.getName() + " " + s);
                    }
                    break;
                }
            }
        }
        return results;
    }
}
