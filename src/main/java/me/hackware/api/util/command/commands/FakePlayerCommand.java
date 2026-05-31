package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.api.util.fakeplayer.FakePlayerManager;
import net.minecraft.client.Minecraft;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Command to spawn / remove client-side fake players.
 * <p>
 * Usage:
 * <ul>
 *   <li>{@code .fakeplayer} — toggle: if any exist, clear all; otherwise spawn one</li>
 *   <li>{@code .fakeplayer add [name]} — spawn a fake player (your name if omitted)</li>
 *   <li>{@code .fakeplayer weak [name]} — spawn a fake player that takes 100× damage</li>
 *   <li>{@code .fakeplayer del <name>} — remove a specific fake player</li>
 *   <li>{@code .fakeplayer clear} — remove all fake players</li>
 *   <li>{@code .fakeplayer list} — list active fake players</li>
 * </ul>
 */
public class FakePlayerCommand extends CommandUtil {

    public FakePlayerCommand() {
        super("fakeplayer", "Manages fake players that you can use for testing", "[add [name] | weak [name] | del <name> | clear | list]");
    }

    @Override
    public void execute(String[] args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        // No args → toggle: clear if any exist, otherwise spawn one
        if (args.length == 0) {
            if (FakePlayerManager.count() > 0) {
                FakePlayerManager.clear();
                info("Cleared all fake players.");
            } else {
                int suffix = ThreadLocalRandom.current().nextInt(100, 1000);
                String name = "FakePlayer" + suffix;
                FakePlayerManager.add(name, 20, true);
                info("Added &b" + name + "&7.");
            }
            return;
        }

        String sub = args[0].toLowerCase();
        switch (sub) {
            case "add" -> {
                String name;
                if (args.length >= 2) {
                    name = args[1];
                } else {
                    name = mc.player.getGameProfile().name();
                }
                FakePlayerManager.add(name, 20, true);
                info("Added &b" + name + "&7.");
            }
            case "weak" -> {
                String name;
                if (args.length >= 2) {
                    name = args[1];
                } else {
                    name = "Weak" + ThreadLocalRandom.current().nextInt(100, 1000);
                }
                FakePlayerManager.add(name, 20, true, true);
                info("Added weak &b" + name + "&7 (takes 100× damage).");
            }
            case "del", "delete", "remove", "rm" -> {
                if (args.length < 2) {
                    error("Usage: .fakeplayer del <name>");
                    return;
                }
                String target = args[1];
                FakePlayerEntity fp = FakePlayerManager.get(target);
                if (fp == null || !FakePlayerManager.contains(fp)) {
                    error("Couldn't find a Fake Player with that name.");
                    return;
                }
                FakePlayerManager.remove(fp);
                info("Removed &b" + fp.getName().getString() + "&7.");
            }
            case "clear" -> {
                FakePlayerManager.clear();
                info("Cleared all fake players.");
            }
            case "list", "ls" -> {
                info("--- Fake Players (&b" + FakePlayerManager.count() + "&7) ---");
                FakePlayerManager.forEach(fp ->
                    ChatUtils.send("&8[&b\u2139&8] &b" + fp.getName().getString())
                );
            }
            default -> error("Unknown subcommand. Usage: .fakeplayer [add|weak|del|clear|list]");
        }
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0].toLowerCase() : "";
            List<String> subs = new ArrayList<>();
            for (String s : List.of("add", "weak", "del", "clear", "list")) {
                if (s.startsWith(partial)) subs.add(s);
            }
            return subs;
        }

        String sub = args[0].toLowerCase();
        if ((sub.equals("del") || sub.equals("delete") || sub.equals("remove") || sub.equals("rm")) && args.length == 2) {
            String partial = args[1].toLowerCase();
            List<String> names = new ArrayList<>();
            FakePlayerManager.forEach(fp -> {
                String name = fp.getName().getString().toLowerCase();
                if (name.startsWith(partial)) names.add(sub + " " + fp.getName().getString());
            });
            return names;
        }

        return Collections.emptyList();
    }

    private void info(String msg) {
        ChatUtils.send("&8[&b\u2139&8] &7" + msg);
    }

    private void error(String msg) {
        ChatUtils.send("&8[&c\u26A0&8] &c" + msg);
    }
}
