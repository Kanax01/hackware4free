package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.client.systems.modules.categories.client.ClickGui;

import java.util.Collections;
import java.util.List;

/**
 * ClickGUI maintenance command.
 * Usage: .clickgui reset
 */
public class ClickGuiCommand extends CommandUtil {

    public ClickGuiCommand() {
        super("clickgui", "ClickGUI maintenance (reset appearance, etc.)", "<reset>");
    }

    @Override
    public void execute(String[] args) {
        if (args.length < 1) {
            ChatUtils.send("&8[&b\u2139&8] &7Usage: &b.clickgui reset");
            return;
        }
        String sub = args[0].toLowerCase();
        if (sub.equals("reset")) {
            ClickGui mod = ClickGui.get();
            if (mod == null) {
                ChatUtils.send("&8[&c\u26A0&8] &cClickGui module not loaded.");
                return;
            }
            mod.resetAll();
            ChatUtils.send("&8[&a\u2713&8] &aClickGUI appearance reset to defaults.");
        } else {
            ChatUtils.send("&8[&c\u26A0&8] &cUnknown subcommand: &b" + sub);
        }
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length == 1) return List.of("reset");
        return Collections.emptyList();
    }
}
