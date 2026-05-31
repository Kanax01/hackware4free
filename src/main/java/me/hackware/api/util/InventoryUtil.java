package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.inventory.ClickType;

import java.util.function.Predicate;

/**
 * Inventory search and manipulation utilities.
 */
public class InventoryUtil {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── FindItemResult ──────────────────────────────────────────

    public record FindItemResult(int slot, int count) {
        public boolean found() { return slot != -1; }

        public boolean isMainHand() {
            return mc.player != null && slot == mc.player.getInventory().getSelectedSlot();
        }

        public boolean isOffhand() {
            return slot == Inventory.SLOT_OFFHAND;
        }

        public boolean isHotbar() {
            return slot >= 0 && slot <= 8;
        }

        public boolean isInventory() {
            return slot >= 9 && slot <= 35;
        }
    }

    // ─── Find methods ────────────────────────────────────────────

    /** Finds an item anywhere in the player's inventory (hotbar + main). */
    public static FindItemResult find(Item item) {
        return find(stack -> stack.is(item));
    }

    /** Finds an item matching a predicate anywhere in the inventory. */
    public static FindItemResult find(Predicate<ItemStack> predicate) {
        if (mc.player == null) return new FindItemResult(-1, 0);
        Inventory inv = mc.player.getInventory();

        // Search entire inventory (0-35: hotbar 0-8, main 9-35)
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && predicate.test(stack)) {
                return new FindItemResult(i, stack.getCount());
            }
        }
        return new FindItemResult(-1, 0);
    }

    /** Finds an item only in the hotbar (slots 0-8). */
    public static FindItemResult findInHotbar(Item item) {
        return findInHotbar(stack -> stack.is(item));
    }

    /** Finds an item matching a predicate only in the hotbar. */
    public static FindItemResult findInHotbar(Predicate<ItemStack> predicate) {
        if (mc.player == null) return new FindItemResult(-1, 0);
        Inventory inv = mc.player.getInventory();

        int selectedSlot = inv.getSelectedSlot();
        if (selectedSlot >= 0 && selectedSlot <= 8) {
            ItemStack selectedStack = inv.getItem(selectedSlot);
            if (!selectedStack.isEmpty() && predicate.test(selectedStack)) {
                return new FindItemResult(selectedSlot, selectedStack.getCount());
            }
        }

        for (int i = 0; i <= 8; i++) {
            if (i == selectedSlot) continue;
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && predicate.test(stack)) {
                return new FindItemResult(i, stack.getCount());
            }
        }
        return new FindItemResult(-1, 0);
    }

    // ─── Swap methods ────────────────────────────────────────────

    /**
     * Swaps the given hotbar slot to the player's selected slot.
     * Returns true if the swap was performed.
     */
    public static boolean swap(int slot) {
        if (mc.player == null || slot < 0 || slot > 8) return false;
        mc.player.getInventory().setSelectedSlot(slot);
        return true;
    }

    /**
     * Silently moves an item from the main inventory (slot 9-35) into a hotbar slot
     * using inventory container clicks. Returns the hotbar slot it was moved to, or -1 on failure.
     * The item at the target hotbar slot is swapped into the original inventory slot.
     */
    public static int moveToHotbar(int invSlot, int hotbarSlot) {
        if (mc.player == null || mc.gameMode == null) return -1;
        if (invSlot < 9 || invSlot > 35) return -1;
        if (hotbarSlot < 0 || hotbarSlot > 8) hotbarSlot = mc.player.getInventory().getSelectedSlot();
        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot(invSlot), hotbarSlot, ClickType.SWAP, mc.player);
        return hotbarSlot;
    }

    /**
     * Reverses a previous moveToHotbar by swapping the hotbar slot back with the
     * original inventory slot.
     */
    public static void moveBackFromHotbar(int invSlot, int hotbarSlot) {
        if (mc.player == null || mc.gameMode == null) return;
        if (invSlot < 9 || invSlot > 35 || hotbarSlot < 0 || hotbarSlot > 8) return;
        int syncId = mc.player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot(invSlot), hotbarSlot, ClickType.SWAP, mc.player);
    }

    // ─── Chest piece swap utilities ──────────────────────────────

    /**
     * Silently equips a chestplate from the inventory using slot clicks.
     * Returns false if already wearing a chestplate or none found.
     */
    public static boolean silentSwapEquipChestplate() {
        if (mc.player == null || mc.gameMode == null) return false;

        Item current = mc.player.getItemBySlot(EquipmentSlot.CHEST).getItem();
        if (current == Items.DIAMOND_CHESTPLATE || current == Items.NETHERITE_CHESTPLATE) {
            return false;
        }

        int syncId = mc.player.inventoryMenu.containerId;

        // Try hotbar first
        FindItemResult hotbarResult = findInHotbar(
            stack -> stack.is(Items.NETHERITE_CHESTPLATE) || stack.is(Items.DIAMOND_CHESTPLATE)
        );
        if (hotbarResult.found()) {
            mc.gameMode.handleInventoryMouseClick(syncId, 6, hotbarResult.slot(), ClickType.SWAP, mc.player);
            return true;
        }

        // Search full inventory
        FindItemResult invResult = find(
            stack -> stack.is(Items.NETHERITE_CHESTPLATE) || stack.is(Items.DIAMOND_CHESTPLATE)
        );
        if (!invResult.found()) return false;

        // Find a hotbar slot that isn't a totem
        FindItemResult hotbarSlot = findInHotbar(stack -> !stack.is(Items.TOTEM_OF_UNDYING));
        int hSlot = hotbarSlot.found() ? hotbarSlot.slot() : 0;

        // Move chestplate to hotbar → equip → move old item back
        mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot(invResult.slot()), hSlot, ClickType.SWAP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, 6, hSlot, ClickType.SWAP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot(invResult.slot()), hSlot, ClickType.SWAP, mc.player);
        return true;
    }

    /**
     * Silently equips an elytra from the inventory using slot clicks.
     * Returns false if already wearing an elytra or none found.
     */
    public static boolean silentSwapEquipElytra() {
        if (mc.player == null || mc.gameMode == null) return false;

        if (mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            return false;
        }

        int syncId = mc.player.inventoryMenu.containerId;

        // Try hotbar first
        FindItemResult hotbarResult = findInHotbar(Items.ELYTRA);
        if (hotbarResult.found()) {
            mc.gameMode.handleInventoryMouseClick(syncId, 6, hotbarResult.slot(), ClickType.SWAP, mc.player);
            return true;
        }

        // Search full inventory
        FindItemResult invResult = find(Items.ELYTRA);
        if (!invResult.found()) return false;

        FindItemResult hotbarSlot = findInHotbar(stack -> !stack.is(Items.TOTEM_OF_UNDYING));
        int hSlot = hotbarSlot.found() ? hotbarSlot.slot() : 0;

        mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot(invResult.slot()), hSlot, ClickType.SWAP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, 6, hSlot, ClickType.SWAP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, toContainerSlot(invResult.slot()), hSlot, ClickType.SWAP, mc.player);
        return true;
    }

    /**
     * Converts a player inventory slot index (0-35) to the corresponding
     * container slot index in the player's inventory menu.
     * Hotbar slots 0-8 → container slots 36-44
     * Main slots 9-35 → container slots 9-35
     */
    public static int toContainerSlot(int invSlot) {
        if (invSlot >= 0 && invSlot <= 8) return invSlot + 36;
        return invSlot;
    }
}
