package me.hackware.client.systems.modules.categories.utility;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ListSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Set;

public class AutoEject extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final ListSetting<Item> items = addSettings(
        new ListSetting<Item>("Items", "Items to automatically drop from your inventory.")
            .options(new ArrayList<>(BuiltInRegistries.ITEM.stream().toList()))
            .nameMapper(item -> item.getName().getString())
            .idMapper(item -> BuiltInRegistries.ITEM.getKey(item).toString()));

    public AutoEject() {
        super("AutoEject", "Automatically drops items from your inventory.", Category.UTILITY);
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.gameMode == null) return;
        if (mc.screen instanceof AbstractContainerScreen<?>) return;

        Set<Item> selected = items.get();
        if (selected == null || selected.isEmpty()) return;

        int size = mc.player.getInventory().getContainerSize();
        int syncId = mc.player.inventoryMenu.containerId;

        for (int i = 0; i < size; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;

            if (selected.contains(stack.getItem())) {
                int containerSlot = toContainerSlot(i);
                // Q-drop the entire stack
                mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, 1, ClickType.THROW, mc.player);
            }
        }
    }

    /**
     * Converts a player inventory slot index (0-35) to the corresponding
     * container slot index in the player's inventory menu.
     * Hotbar 0-8 → container 36-44, main 9-35 → container 9-35.
     */
    private static int toContainerSlot(int invSlot) {
        if (invSlot >= 0 && invSlot <= 8) return invSlot + 36;
        return invSlot;
    }
}
