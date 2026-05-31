package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandHandler;
import me.hackware.api.util.command.CommandUtil;

import java.util.Collections;
import java.util.List;

/**
 * Command to change the command prefix.
 * Usage: .prefix <newprefix>
 */
public class PrefixCommand extends CommandUtil {

    public PrefixCommand() {
        super("prefix", "Change the command prefix", "<newprefix>");
    }

    @Override
    public void execute(String[] args) {
        if (args.length < 1) {
            ChatUtils.send("&8[&b\u2139&8] &7Current prefix: &b" + CommandHandler.get().getPrefix());
            return;
        }
        String newPrefix = args[0];
        CommandHandler.get().setPrefix(newPrefix);
        ChatUtils.send("&8[&b\u2139&8] &7Prefix changed to '&b" + newPrefix + "&7'.");
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        // No meaningful suggestions for prefix
        return Collections.emptyList();
    }
}
