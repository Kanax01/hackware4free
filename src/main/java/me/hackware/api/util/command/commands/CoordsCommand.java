package me.hackware.api.util.command.commands;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class CoordsCommand extends CommandUtil {

    public CoordsCommand() {
        super("coords", "Copy your coordinates or whisper them to a player", ".coords [player]");
    }

    @Override
    public void execute(String[] args) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) {
            ChatUtils.send("&8[&c\u26A0&8] &cNot in a world.");
            return;
        }

        int x = player.blockPosition().getX();
        int y = player.blockPosition().getY();
        int z = player.blockPosition().getZ();

        String dim;
        ResourceKey<Level> dimension = level.dimension();
        if (dimension == Level.OVERWORLD) dim = "Overworld";
        else if (dimension == Level.NETHER) dim = "Nether";
        else dim = "The End";

        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.US);
        String coordsText = "XYZ: " + nf.format(x) + " / " + nf.format(y) + " / " + nf.format(z) + " @ " + dim;

        if (args.length == 0) {
            // Copy to clipboard
            mc.keyboardHandler.setClipboard(coordsText);
            ChatUtils.send("&8[&b\u2139&8] &7Coordinates copied to clipboard.");
        } else {
            // Whisper to player
            String target = args[0];
            StringBuilder cmd = new StringBuilder();
            cmd.append("w ").append(target).append(" ").append(coordsText);

            // Append antispam tag if the Chat module has antispam enabled
            Chat chatModule = ModuleManager.get().getModule(Chat.class);
            if (chatModule != null && chatModule.isAntispamEnabled()) {
                cmd.append(" ").append(chatModule.getAntiSpamTag());
            }

            mc.execute(() -> {
                if (mc.player != null) {
                    mc.player.connection.sendCommand(cmd.toString());
                }
            });
            ChatUtils.send("&8[&b\u2139&8] &7Whispered coordinates to &f" + target + "&7.");
        }
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0].toLowerCase() : "";
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return Collections.emptyList();
            List<String> suggestions = new ArrayList<>();
            for (var p : mc.level.players()) {
                String name = p.getName().getString();
                if (name.toLowerCase().startsWith(partial)) {
                    suggestions.add(name);
                }
            }
            return suggestions;
        }
        return Collections.emptyList();
    }
}
