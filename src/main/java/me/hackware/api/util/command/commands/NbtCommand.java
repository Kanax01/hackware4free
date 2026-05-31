package me.hackware.api.util.command.commands;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.command.CommandUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * {@code .nbt copy [snbt|json|binary]} — copies the held item's NBT to the
 * system clipboard in the requested format. Defaults to SNBT (the
 * stringified NBT form vanilla uses for {@code /give}).
 */
public class NbtCommand extends CommandUtil {

    private static final List<String> SUBCOMMANDS = List.of("copy");
    private static final List<String> FORMATS = List.of("snbt", "json", "binary");

    public NbtCommand() {
        super("nbt", "Copy the held item's NBT to clipboard", ".nbt copy [snbt|json|binary]");
    }

    @Override
    public void execute(String[] args) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("copy")) {
            ChatUtils.send("&8[&c\u26A0&8] &cUsage: &f" + getUsage());
            return;
        }

        String format = args.length >= 2 ? args[1].toLowerCase() : "snbt";
        if (!FORMATS.contains(format)) {
            ChatUtils.send("&8[&c\u26A0&8] &cUnknown format '&f" + format + "&c'. Use snbt, json or binary.");
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            ChatUtils.send("&8[&c\u26A0&8] &cNot in a world.");
            return;
        }

        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty()) {
            stack = player.getOffhandItem();
        }
        if (stack.isEmpty()) {
            ChatUtils.send("&8[&c\u26A0&8] &cYou aren't holding an item.");
            return;
        }

        // Encode the full ItemStack (id + components) through the registry-aware
        // codec so the resulting tag is round-trippable with /give and friends.
        RegistryOps<Tag> ops = player.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Tag encoded;
        try {
            encoded = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        } catch (Exception e) {
            ChatUtils.send("&8[&c\u26A0&8] &cFailed to encode item: &f" + e.getMessage());
            return;
        }
        if (!(encoded instanceof CompoundTag tag)) {
            ChatUtils.send("&8[&c\u26A0&8] &cEncoded item was not a compound tag.");
            return;
        }

        String payload;
        String label;
        try {
            switch (format) {
                case "snbt" -> {
                    payload = tag.toString();
                    label = "SNBT";
                }
                case "json" -> {
                    JsonElement json = NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag);
                    payload = new GsonBuilder().setPrettyPrinting().create().toJson(json);
                    label = "JSON";
                }
                case "binary" -> {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    try (DataOutputStream out = new DataOutputStream(baos)) {
                        NbtIo.write(tag, out);
                    }
                    payload = Base64.getEncoder().encodeToString(baos.toByteArray());
                    label = "binary (base64)";
                }
                default -> {
                    return;
                }
            }
        } catch (Exception e) {
            ChatUtils.send("&8[&c\u26A0&8] &cFailed to serialize: &f" + e.getMessage());
            return;
        }

        mc.keyboardHandler.setClipboard(payload);
        ChatUtils.send("&8[&b\u2139&8] &7Copied &f" + label + "&7 NBT (&f"
            + payload.length() + "&7 chars) to clipboard.");
    }

    @Override
    public List<String> getSuggestions(String[] args) {
        if (args.length <= 1) {
            String partial = args.length == 1 ? args[0].toLowerCase() : "";
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(partial)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("copy")) {
            String partial = args[1].toLowerCase();
            return FORMATS.stream().filter(s -> s.startsWith(partial)).toList();
        }
        return Collections.emptyList();
    }
}
