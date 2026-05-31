package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.client.screen.RelationsScreen;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.config.RelationsConfig.RelationEntry;
import me.hackware.client.systems.config.RelationsConfig.RelationType;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Command to manage relations (friends/enemies).
 * <pre>
 * .relations                     — open the relations screen
 * .relations add <name> [friend|enemy] — add a relation (default: friend)
 * .relations remove <name>       — remove a relation
 * .friend add <name>             — shortcut to add as friend
 * .enemy add <name>              — shortcut to add as enemy
 * </pre>
 */
public class RelationsCommand extends CommandUtil {

    private final String alias;

    /**
     * @param alias the command name this instance was registered under
     *              ("relations", "friend", or "enemy") — used to infer default type.
     */
    public RelationsCommand(String alias) {
        super(alias, "Manage player relations", "[add <name> [friend|enemy] | remove <name>]");
        this.alias = alias;
    }

    @Override
    public void execute(String[] args) {
        if (args.length == 0) {
            // Open the relations screen on the render thread
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.setScreen(new RelationsScreen(mc.screen)));
            return;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "add" -> {
                if (args.length < 2) {
                    error("Usage: ." + alias + " add <name> [friend|enemy]");
                    return;
                }
                String name = args[1].trim();
                if (name.isEmpty() || name.contains(" ")) {
                    error("Invalid player name.");
                    return;
                }

                RelationType type = resolveType(args.length >= 3 ? args[2] : null);

                // Try to resolve UUID from online players (like v0)
                java.util.UUID onlineUuid = null;
                Minecraft mc2 = Minecraft.getInstance();
                if (mc2.getConnection() != null) {
                    for (net.minecraft.client.multiplayer.PlayerInfo p : mc2.getConnection().getOnlinePlayers()) {
                        if (p.getProfile().name() != null && p.getProfile().name().equalsIgnoreCase(name)) {
                            onlineUuid = p.getProfile().id();
                            name = p.getProfile().name(); // use correct casing
                            break;
                        }
                    }
                }

                RelationEntry entry = onlineUuid != null
                    ? new RelationEntry(name, onlineUuid, type)
                    : new RelationEntry(name, type);
                if (RelationsConfig.get().add(entry)) {
                    String coloredName = relationColor(type) + name;
                    String label = type == RelationType.FRIEND ? "friend" : "enemy";
                    info("Added " + coloredName + "&7 as " + relationColor(type) + label + "&7.");
                    if (type == RelationType.FRIEND) {
                        Chat.notifyFriendAdded(name);
                    }
                } else {
                    error(name + " is already in your relations.");
                }
            }
            case "remove", "rm", "del" -> {
                if (args.length < 2) {
                    error("Usage: ." + alias + " remove <name>");
                    return;
                }
                String name = args[1].trim();
                RelationEntry existing = RelationsConfig.get().get(name);
                if (existing != null) {
                    String coloredName = relationColor(existing.getType()) + name;
                    RelationsConfig.get().remove(existing);
                    info("Removed " + coloredName + "&7 from relations.");
                } else {
                    error("No relation found for '" + name + "'.");
                }
            }
            case "list" -> {
                // Silently open screen instead
                Minecraft mc = Minecraft.getInstance();
                mc.execute(() -> mc.setScreen(new RelationsScreen(mc.screen)));
            }
        }
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            List<String> subs = new ArrayList<>();
            for (String s : List.of("add", "remove", "list")) {
                if (s.startsWith(partial)) subs.add(s);
            }
            return subs;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("add") && args.length == 2) {
            // Suggest online player names
            String partial = args[1].toLowerCase(Locale.ROOT);
            return getOnlinePlayerSuggestions(partial);
        }

        if (sub.equals("add") && args.length == 3) {
            String partial = args[2].toLowerCase(Locale.ROOT);
            List<String> types = new ArrayList<>();
            for (String t : List.of("friend", "enemy")) {
                if (t.startsWith(partial)) types.add(t);
            }
            return types;
        }

        if ((sub.equals("remove") || sub.equals("rm") || sub.equals("del")) && args.length == 2) {
            String partial = args[1].toLowerCase(Locale.ROOT);
            List<String> names = new ArrayList<>();
            for (RelationEntry entry : RelationsConfig.get().getAll()) {
                if (entry.getName().toLowerCase(Locale.ROOT).startsWith(partial)) {
                    names.add(entry.getName());
                }
            }
            return names;
        }

        return Collections.emptyList();
    }

    /**
     * Resolves the RelationType from an explicit argument, falling back to
     * the alias name ("friend" → FRIEND, "enemy" → ENEMY, else FRIEND).
     */
    private RelationType resolveType(String rawType) {
        if (rawType != null) {
            return switch (rawType.toLowerCase(Locale.ROOT)) {
                case "enemy", "enemies" -> RelationType.ENEMY;
                default -> RelationType.FRIEND;
            };
        }
        // Infer from alias
        return switch (alias.toLowerCase(Locale.ROOT)) {
            case "enemy", "enemies" -> RelationType.ENEMY;
            default -> RelationType.FRIEND;
        };
    }

    private void info(String msg) {
        ChatUtils.send("&8[&b\u2139&8] &7" + msg);
    }

    private void error(String msg) {
        ChatUtils.send("&8[&c\u26A0&8] &c" + msg);
    }

    /** Returns the &#RRGGBB color code for the given relation type. */
    private static String relationColor(RelationType type) {
        int rgb = ConfigManager.get().getRelationColor(type) & 0xFFFFFF;
        return "&#" + String.format("%06X", rgb);
    }

    private static List<String> getOnlinePlayerSuggestions(String partial) {
        List<String> names = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener handler = mc.getConnection();
        if (handler == null) return names;
        handler.getOnlinePlayers().forEach(player -> {
            String name = player.getProfile().name();
            if (name != null && name.toLowerCase(Locale.ROOT).startsWith(partial)) {
                names.add(name);
            }
        });
        return names;
    }
}
