package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;
import net.minecraft.world.item.ItemStack;

/**
 * Fired when a container/inventory slot is updated by the server.
 */
public class InventoryEvent extends Event {

    private final int containerId;
    private final int slot;
    private final ItemStack itemStack;

    public InventoryEvent(int containerId, int slot, ItemStack itemStack) {
        this.containerId = containerId;
        this.slot = slot;
        this.itemStack = itemStack;
    }

    /** The container ID (0 = player inventory). */
    public int getContainerId() {
        return containerId;
    }

    /** The slot index that changed. */
    public int getSlot() {
        return slot;
    }

    /** The new item stack in the slot. */
    public ItemStack getItemStack() {
        return itemStack;
    }
}
