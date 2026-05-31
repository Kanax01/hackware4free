package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.client.systems.rekit.RekitSystem;

import java.util.Collections;
import java.util.List;

/**
 * Saves the current inventory layout into a kit (1-32).
 * Usage: .savekit <id>
 */
public class SaveKitCommand extends CommandUtil {

    public SaveKitCommand() {
        super("savekit", "Saves your current inventory layout into a kit (1-32).", ".savekit <id>");
    }

    @Override
    public void execute(String[] args) {
        if (args.length < 1) {
            ChatUtils.send("&cUsage: .savekit <1-32>");
            return;
        }

        int id;
        try {
            id = Integer.parseInt(args[0]);
        } catch (NumberFormatException e) {
            ChatUtils.send("&cKit id must be a number (1-32).");
            return;
        }

        if (id < 1 || id > 32) {
            ChatUtils.send("&cKit id must be between 1 and 32.");
            return;
        }

        RekitSystem.get().saveKit(id);
        ChatUtils.send("&7Saved kit &b" + id + "&7.");
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0] : "";
            List<String> suggestions = new java.util.ArrayList<>();
            for (int i = 1; i <= 32; i++) {
                String s = String.valueOf(i);
                if (s.startsWith(partial)) suggestions.add(s);
            }
            return suggestions;
        }
        return Collections.emptyList();
    }
}
