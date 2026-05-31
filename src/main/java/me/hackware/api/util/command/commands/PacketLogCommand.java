package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;

import java.util.Collections;
import java.util.List;

/**
 * Toggles outgoing packet logging to chat.
 * Usage: .packetlog
 */
public class PacketLogCommand extends CommandUtil {

    /** Read by ConnectionMixin to decide whether to log. */
    public static volatile boolean logging = false;

    public PacketLogCommand() {
        super("packetlog", "Toggle outgoing packet logging to chat", "");
    }

    @Override
    public void execute(String[] args) {
        logging = !logging;
        if (logging) {
            ChatUtils.send("&8[&b\u2139&8] &aPacket logging &2enabled&a.");
        } else {
            ChatUtils.send("&8[&b\u2139&8] &cPacket logging &4disabled&c.");
        }
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        return Collections.emptyList();
    }
}
