package me.hackware.api.util.command;

import java.util.Collections;
import java.util.List;

/**
 * Abstract base class for all hackware commands.
 */
public abstract class CommandUtil {

    private final String name;
    private final String description;
    private final String usage;

    protected CommandUtil(String name, String description, String usage) {
        this.name = name;
        this.description = description;
        this.usage = usage;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getUsage() {
        return usage;
    }

    /**
     * Execute this command with the given arguments.
     * @param args arguments after the command name, split by whitespace
     */
    public abstract void execute(String[] args);

    /**
     * Return tab-completion suggestions for the given partial arguments.
     * @param args the current arguments (may be empty or partial)
     * @return list of suggestion strings
     */
    public List<String> getSuggestions(String[] args) {
        return Collections.emptyList();
    }
}
