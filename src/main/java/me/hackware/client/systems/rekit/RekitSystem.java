package me.hackware.client.systems.rekit;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Manages saved kit layouts for AutoRekit and InventorySorter.
 * Singleton, persists to {@code hackware/inventory.nbt}.
 */
public class RekitSystem {

    private static final RekitSystem INSTANCE = new RekitSystem();
    private static final Minecraft mc = Minecraft.getInstance();

    private final Map<Integer, Kit> kits = new HashMap<>();
    private Path savePath;
    private boolean initialized = false;

    private RekitSystem() {}

    public static RekitSystem get() {
        return INSTANCE;
    }

    // ─── Inner types ─────────────────────────────────────────────

    public static class SavedStack {
        public String itemId;
        public String customName; // empty if none
        public int count;

        public CompoundTag toTag() {
            CompoundTag n = new CompoundTag();
            n.putString("item", itemId);
            if (customName != null && !customName.isEmpty()) n.putString("name", customName);
            n.putInt("count", count);
            return n;
        }

        public static SavedStack fromTag(CompoundTag n) {
            if (n == null) return null;
            var itemOpt = n.getString("item");
            if (itemOpt.isEmpty() || itemOpt.get().isEmpty()) return null;
            SavedStack s = new SavedStack();
            s.itemId = itemOpt.get();
            s.customName = n.getString("name").orElse("");
            s.count = n.getInt("count").orElse(0);
            return s;
        }
    }

    public static class Kit {
        public final Map<Integer, SavedStack> slots = new HashMap<>();

        public CompoundTag toTag() {
            CompoundTag k = new CompoundTag();
            ListTag list = new ListTag();
            for (Map.Entry<Integer, SavedStack> e : slots.entrySet()) {
                CompoundTag entry = new CompoundTag();
                entry.putInt("slot", e.getKey());
                entry.put("stack", e.getValue().toTag());
                list.add(entry);
            }
            k.put("slots", list);
            return k;
        }

        public static Kit fromTag(CompoundTag n) {
            Kit k = new Kit();
            ListTag list = n.getListOrEmpty("slots");
            for (int i = 0; i < list.size(); i++) {
                CompoundTag ce = list.getCompoundOrEmpty(i);
                int slot = ce.getInt("slot").orElse(0);
                var stackTag = ce.getCompound("stack");
                if (stackTag.isPresent()) {
                    SavedStack s = SavedStack.fromTag(stackTag.get());
                    if (s != null) k.slots.put(slot, s);
                }
            }
            return k;
        }
    }

    // ─── Public API ──────────────────────────────────────────────

    public void saveKit(int id) {
        if (mc.player == null) return;
        Kit k = new Kit();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getItem(slot);
            if (stack.isEmpty()) continue;
            SavedStack s = new SavedStack();
            Item item = stack.getItem();
            s.itemId = BuiltInRegistries.ITEM.getKey(item).toString();
            String display = stack.getHoverName().getString();
            String base = item.getName().getString();
            s.customName = (!display.equals(base)) ? display : "";
            s.count = stack.getCount();
            k.slots.put(slot, s);
        }
        kits.put(id, k);
        save();
    }

    public Kit getKit(int id) {
        return kits.get(id);
    }

    public boolean deleteKit(int id) {
        boolean existed = kits.remove(id) != null;
        if (existed) save();
        return existed;
    }

    public Map<Integer, Kit> getKits() {
        return kits;
    }

    /** Resolve an item id string (with or without namespace) to an Item. */
    public static Item getItemById(String id) {
        Identifier ident = id.contains(":")
            ? Identifier.parse(id)
            : Identifier.fromNamespaceAndPath("minecraft", id);
        return BuiltInRegistries.ITEM.getValue(ident);
    }

    // ─── Persistence ─────────────────────────────────────────────

    private void ensureInitialized() {
        if (!initialized) {
            Path gameDir = mc.gameDirectory.toPath();
            Path configDir = gameDir.resolve("hackware");
            this.savePath = configDir.resolve("inventory.nbt");
            this.initialized = true;
        }
    }

    public void save() {
        ensureInitialized();
        try {
            Files.createDirectories(savePath.getParent());
            CompoundTag tag = toTag();
            NbtIo.write(tag, savePath);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void load() {
        ensureInitialized();
        try {
            if (Files.exists(savePath)) {
                CompoundTag tag = NbtIo.read(savePath);
                if (tag != null) fromTag(tag);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        for (Map.Entry<Integer, Kit> e : kits.entrySet()) {
            CompoundTag k = new CompoundTag();
            k.putInt("id", e.getKey());
            k.put("kit", e.getValue().toTag());
            list.add(k);
        }
        tag.put("kits", list);
        return tag;
    }

    private void fromTag(CompoundTag tag) {
        kits.clear();
        ListTag list = tag.getListOrEmpty("kits");
        for (int i = 0; i < list.size(); i++) {
            CompoundTag ce = list.getCompoundOrEmpty(i);
            int id = ce.getInt("id").orElse(0);
            var kitTag = ce.getCompound("kit");
            if (kitTag.isPresent()) {
                Kit k = Kit.fromTag(kitTag.get());
                kits.put(id, k);
            }
        }
    }
}
