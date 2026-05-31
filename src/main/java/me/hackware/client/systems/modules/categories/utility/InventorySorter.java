package me.hackware.client.systems.modules.categories.utility;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.combat.AutoTotem;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.rekit.RekitSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashSet;
import java.util.Set;

public class InventorySorter extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Integer> kitId = addSettings(
        new NumberSetting<>("Kit", "Kit id to use for ordering (1-32).", 1).min(1).max(32).step(1)
    );

    /** Programmatically set the selected kit id (used by the Kits tab "Load" action). */
    public void setKitId(int id) {
        kitId.setValue(id);
    }

    private final BooleanSetting matchCustomNames = addSettings(
        new BooleanSetting("Match Names", "Require custom names to match when a kit saved a renamed item.", true)
    );

    private final BooleanSetting chatFeedback = addSettings(
        new BooleanSetting("Chat Feedback", "Send a chat message after sorting.", true)
    );

    private final BooleanSetting autoDisable = addSettings(
        new BooleanSetting("Auto Disable", "Disable the module after attempting to sort.", false)
    );

    public InventorySorter() {
        super("InventorySorter", "Sorts your inventory to match a saved kit layout.", Category.UTILITY);
    }

    @Override
    protected void onEnable() {
        if (mc.player == null) {
            disableIfRequested();
            return;
        }

        RekitSystem.Kit kit = RekitSystem.get().getKit(kitId.get());
        if (kit == null) {
            if (chatFeedback.get()) info("&eNo kit saved for id " + kitId.get() + ".");
            disableIfRequested();
            return;
        }

        int moves = sortInventory(kit);

        if (chatFeedback.get()) {
            if (moves != 0) info("&7Sorted using kit &b" + kitId.get() + " &7with &b" + moves + " &7move" + (moves == 1 ? "" : "s") + ".");
        }

        disableIfRequested();
    }

    private void disableIfRequested() {
        if (autoDisable.get() && isEnabled()) toggle();
    }

    private int sortInventory(RekitSystem.Kit kit) {
        // Clear AutoTotem hotbar tracking to avoid conflicts
        ModuleManager.get().getModule("AutoTotem")
            .map(m -> (AutoTotem) m)
            .filter(Module::isEnabled)
            .ifPresent(AutoTotem::clearHotbarTracking);

        Inventory inv = mc.player.getInventory();
        Set<Integer> lockedTargets = new HashSet<>();
        int moves = 0;

        for (int target = 0; target < 36; target++) {
            RekitSystem.SavedStack desired = kit.slots.get(target);
            if (desired == null) continue;

            Item desiredItem = getItemById(desired.itemId);
            if (desiredItem == Items.AIR) continue;

            ItemStack current = inv.getItem(target);
            if (matches(current, desired, desiredItem)) {
                lockedTargets.add(target);
                continue;
            }

            int source = findSourceSlot(inv, desired, desiredItem, lockedTargets, target);
            if (source == -1) continue;

            // Swap the two slots via the player's inventory menu
            swapSlots(source, target);
            lockedTargets.add(target);
            moves++;
        }

        return moves;
    }

    private int findSourceSlot(Inventory inv, RekitSystem.SavedStack desired, Item desiredItem, Set<Integer> lockedTargets, int target) {
        boolean hasDesiredName = desired.customName != null && !desired.customName.isEmpty();
        boolean requireName = matchCustomNames.get() && hasDesiredName;
        int fallback = -1;

        for (int slot = 0; slot < 36; slot++) {
            if (slot == target || lockedTargets.contains(slot)) continue;

            ItemStack stack = inv.getItem(slot);
            if (stack.isEmpty() || stack.getItem() != desiredItem) continue;

            if (hasDesiredName && nameMatches(stack, desired.customName)) {
                return slot; // Best possible match
            }

            if (requireName) continue;

            if (!hasDesiredName && !isCustomNamed(stack)) return slot;
            if (fallback == -1) fallback = slot;
        }

        return fallback;
    }

    private boolean matches(ItemStack stack, RekitSystem.SavedStack desired, Item desiredItem) {
        if (stack.isEmpty() || stack.getItem() != desiredItem) return false;

        boolean hasDesiredName = desired.customName != null && !desired.customName.isEmpty();
        if (hasDesiredName && matchCustomNames.get()) {
            return nameMatches(stack, desired.customName);
        }

        if (hasDesiredName && nameMatches(stack, desired.customName)) return true;
        return !hasDesiredName;
    }

    /**
     * Swaps two player inventory slots using PICKUP clicks on the player's inventory menu.
     * fromInvSlot and toInvSlot are player inventory indices (0-35).
     */
    private void swapSlots(int fromInvSlot, int toInvSlot) {
        if (mc.player == null || mc.gameMode == null) return;
        int syncId = mc.player.inventoryMenu.containerId;
        int fromContainer = toContainerSlot(fromInvSlot);
        int toContainer = toContainerSlot(toInvSlot);

        mc.gameMode.handleInventoryMouseClick(syncId, fromContainer, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, toContainer, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, fromContainer, 0, ClickType.PICKUP, mc.player);
    }

    /**
     * Converts a player inventory slot index (0-35) to the corresponding
     * container slot index in the player's inventory menu.
     * Hotbar slots 0-8 → container slots 36-44
     * Main slots 9-35 → container slots 9-35
     */
    private static int toContainerSlot(int invSlot) {
        if (invSlot >= 0 && invSlot <= 8) return invSlot + 36;
        return invSlot;
    }

    // ─── Name helpers ────────────────────────────────────────────

    private boolean nameMatches(ItemStack stack, String desiredName) {
        return stack.getHoverName().getString().equals(desiredName);
    }

    private boolean isCustomNamed(ItemStack stack) {
        String display = stack.getHoverName().getString();
        String base = stack.getItem().getName().getString();
        return !display.equals(base);
    }

    private Item getItemById(String id) {
        return RekitSystem.getItemById(id);
    }
}
