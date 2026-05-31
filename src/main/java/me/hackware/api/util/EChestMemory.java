package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.ChestMenu;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tracks and persists the player's ender chest contents between sessions.
 * Unlike Meteor's version, this uses a simplified polling approach rather than
 * event-driven tracking.
 */
public class EChestMemory {
    private static final Logger LOG = LoggerFactory.getLogger("EChestMemory");

    public static final NonNullList<ItemStack> ITEMS = NonNullList.withSize(27, ItemStack.EMPTY);
    private static boolean isKnown = false;
    private static boolean saveToDisk;
    private static boolean pendingDiskLoad;
    private static ListTag cachedDiskItems;
    /** True only when items were captured from an actual ender chest screen (not loaded from disk). */
    private static boolean dirty = false;
    private static volatile boolean asyncLoadPending = false;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hackware-echest-io");
        t.setDaemon(true);
        return t;
    });

    private EChestMemory() {}

    public static boolean isKnown() {
        return isKnown;
    }

    public static void setSaveToDisk(boolean enabled) {
        if (saveToDisk == enabled) return;
        saveToDisk = enabled;
        if (enabled) {
            pendingDiskLoad = true;
            cachedDiskItems = null;
            loadFromDisk();
        } else {
            pendingDiskLoad = false;
            cachedDiskItems = null;
            deleteCacheFile();
        }
    }

    public static void ensureDiskCacheLoaded() {
        if (!saveToDisk || isKnown) return;
        pendingDiskLoad = true;
        if (asyncLoadPending) return;
        asyncLoadPending = true;
        IO_EXECUTOR.execute(() -> {
            try {
                loadFromDisk();
            } finally {
                asyncLoadPending = false;
            }
        });
    }

    private static final String ENDER_CHEST_TRANSLATION_KEY = "container.enderchest";

    /**
     * Render-thread safe: applies cached disk items if available, otherwise
     * kicks off an async load.  Never reads from disk on the calling thread.
     */
    private static void applyOrScheduleLoad() {
        if (!saveToDisk) {
            pendingDiskLoad = false;
            cachedDiskItems = null;
            return;
        }

        // If the background thread already loaded the NBT, apply it now
        ListTag cached = cachedDiskItems;
        RegistryAccess lookup = getRegistryLookup();
        if (cached != null && lookup != null) {
            applyDiskItems(cached, lookup);
            cachedDiskItems = null;
            pendingDiskLoad = false;
            return;
        }

        // Otherwise kick off async load if not already running
        if (!asyncLoadPending) {
            asyncLoadPending = true;
            IO_EXECUTOR.execute(() -> {
                try {
                    loadFromDisk();
                } finally {
                    asyncLoadPending = false;
                }
            });
        }
    }

    /**
     * Called each tick to handle ender chest screen detection.
     * Disk I/O is dispatched to IO_EXECUTOR; the render thread only applies
     * cached results when they become available.
     */
    public static void tick() {
        if (pendingDiskLoad) applyOrScheduleLoad();

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        // Detect when an ender chest screen opens (use title check since
        // the client-side container is a SimpleContainer, not the player's
        // ender chest inventory, so identity comparison fails)
        if (mc.screen instanceof ContainerScreen containerScreen) {
            if (isEnderChestTitle(containerScreen.getTitle())) {
                if (containerScreen.getMenu() instanceof ChestMenu chestMenu) {
                    captureInventory(chestMenu);
                }
            }
        }
    }

    private static boolean isEnderChestTitle(Component titleText) {
        if (titleText == null) return false;
        var content = titleText.getContents();
        if (content instanceof TranslatableContents translatable && ENDER_CHEST_TRANSLATION_KEY.equals(translatable.getKey())) return true;
        String normalizedTitle = titleText.getString().strip();
        String localizedDefault = Component.translatable(ENDER_CHEST_TRANSLATION_KEY).getString().strip();
        return !localizedDefault.isEmpty() && normalizedTitle.equalsIgnoreCase(localizedDefault);
    }

    public static void onGameLeft() {
        if (saveToDisk && dirty) saveToDiskIfNeeded();
        clearItems();
        isKnown = false;
        dirty = false;
        pendingDiskLoad = false;
        cachedDiskItems = null;
    }

    private static void clearItems() {
        for (int i = 0; i < ITEMS.size(); i++) {
            ITEMS.set(i, ItemStack.EMPTY);
        }
    }

    private static void captureInventory(ChestMenu container) {
        if (container == null) return;

        Container inv = container.getContainer();
        int maxSlots = Math.min(ITEMS.size(), inv.getContainerSize());
        for (int i = 0; i < maxSlots; i++) {
            // Apply ViaTweaks restoration before caching so the saved stack
            // reflects the original item (e.g. Mace) rather than the Via
            // placeholder (Netherite Axe).
            ItemStack restored = me.hackware.client.systems.modules.categories.client.ViaTweaks.maybeRestoreDisplayStack(inv.getItem(i));
            ITEMS.set(i, restored.copy());
        }
        isKnown = true;
        dirty = true;
        saveToDiskIfNeeded();
    }

    private static void saveToDiskIfNeeded() {
        if (!saveToDisk) return;
        RegistryAccess lookup = getRegistryLookup();
        if (lookup == null) return;

        File saveFile = getSaveFile();
        if (saveFile == null) return;

        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();

        for (int i = 0; i < ITEMS.size(); i++) {
            ItemStack stack = ITEMS.get(i);
            if (stack.isEmpty()) continue;

            try {
                CompoundTag entry = new CompoundTag();
                entry.putByte("Slot", (byte) i);
                Tag encoded = ItemStack.CODEC.encodeStart(lookup.createSerializationContext(NbtOps.INSTANCE), stack).getOrThrow();
                if (encoded instanceof CompoundTag stackTag) {
                    entry.put("Stack", stackTag);
                    list.add(entry);
                }
            } catch (Exception e) {
                LOG.debug("Failed to encode ender chest stack", e);
            }
        }

        tag.put("Items", list);

        try {
            saveFile.getParentFile().mkdirs();
            NbtIo.write(tag, saveFile.toPath());
        } catch (IOException e) {
            LOG.error("Failed to save Ender Chest contents", e);
        }
    }

    private static void loadFromDisk() {
        if (!saveToDisk) {
            pendingDiskLoad = false;
            cachedDiskItems = null;
            return;
        }

        RegistryAccess lookup = getRegistryLookup();
        if (cachedDiskItems != null && lookup != null) {
            applyDiskItems(cachedDiskItems, lookup);
            cachedDiskItems = null;
            pendingDiskLoad = false;
            return;
        }

        File saveFile = getSaveFile();
        if (saveFile == null) {
            clearItems();
            isKnown = false;
            pendingDiskLoad = false;
            cachedDiskItems = null;
            return;
        }

        if (!saveFile.exists()) {
            clearItems();
            isKnown = false;
            pendingDiskLoad = false;
            cachedDiskItems = null;
            return;
        }

        try {
            CompoundTag tag = NbtIo.read(saveFile.toPath());
            if (tag == null) {
                pendingDiskLoad = false;
                return;
            }

            ListTag list = tag.getList("Items").orElse(new ListTag());
            if (lookup == null) {
                cachedDiskItems = list.copy();
                return;
            }

            applyDiskItems(list, lookup);
            cachedDiskItems = null;
            pendingDiskLoad = false;
        } catch (IOException e) {
            LOG.error("Failed to load Ender Chest contents", e);
            pendingDiskLoad = false;
        }
    }

    private static void applyDiskItems(ListTag list, RegistryAccess lookup) {
        clearItems();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompoundOrEmpty(i);
            if (!entry.contains("Stack")) continue;
            int slot = Byte.toUnsignedInt(entry.getByte("Slot").orElse((byte) 0));
            if (slot < 0 || slot >= ITEMS.size()) continue;

            CompoundTag stackTag = entry.getCompound("Stack").orElse(null);
            if (stackTag == null) continue;
            ItemStack stack = ItemStack.CODEC.parse(lookup.createSerializationContext(NbtOps.INSTANCE), stackTag).result().orElse(ItemStack.EMPTY);
            ITEMS.set(slot, stack);
        }
        isKnown = true;
    }

    private static RegistryAccess getRegistryLookup() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) return mc.level.registryAccess();
        if (mc.player != null) return mc.player.registryAccess();
        return null;
    }

    private static void deleteCacheFile() {
        File saveFile = getSaveFile();
        if (saveFile == null) return;
        try {
            Files.deleteIfExists(saveFile.toPath());
        } catch (IOException ignored) {}
    }

    private static File getSaveFile() {
        Minecraft mc = Minecraft.getInstance();
        String serverAddress = getFileWorldName();
        if (serverAddress == null || serverAddress.isBlank()) return null;

        UUID uuid = mc.getUser() != null ? mc.getUser().getProfileId() : null;
        if (uuid == null && mc.player != null) uuid = mc.player.getUUID();
        if (uuid == null) return null;

        File hackwareFolder = new File(mc.gameDirectory, "hackware");
        return new File(hackwareFolder, "servers/" + serverAddress + "/enderchest/" + uuid + ".nbt");
    }

    private static String getFileWorldName() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isLocalServer() && mc.getSingleplayerServer() != null) {
            return mc.getSingleplayerServer().getWorldData().getLevelName();
        }
        if (mc.getCurrentServer() != null) {
            return mc.getCurrentServer().ip;
        }
        return null;
    }
}
