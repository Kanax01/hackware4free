package me.hackware.api.event.impl.render;

import me.hackware.api.event.Event;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Fired after vanilla gathers tooltip lines for an {@link ItemStack}.
 * Listeners can inspect, add, remove, or reorder lines freely.
 */
public class ItemStackTooltipEvent extends Event {

    private final ItemStack itemStack;
    private List<Component> list;

    public ItemStackTooltipEvent(ItemStack itemStack, List<Component> list) {
        this.itemStack = itemStack;
        this.list = list;
    }

    public ItemStack itemStack() { return itemStack; }
    public List<Component> list() { return list; }

    /** Insert a line right after the item name (index 1, or 0 if empty). */
    public void appendStart(Component text) {
        ensureMutable();
        int index = list.isEmpty() ? 0 : 1;
        list.add(index, text);
    }

    /** Append a line to the very end. */
    public void appendEnd(Component text) {
        ensureMutable();
        list.add(text);
    }

    /** Insert at a specific index. */
    public void insert(int index, Component text) {
        ensureMutable();
        list.add(index, text);
    }

    /** Replace a line at a specific index. */
    public void set(int index, Component text) {
        ensureMutable();
        list.set(index, text);
    }

    /**
     * If the list handed to us was immutable (e.g. {@code List.of(...)}),
     * replace it with a mutable copy so mutations don't throw.
     */
    private void ensureMutable() {
        try {
            list.add(list.size(), null);  // probe mutability
            list.remove(list.size() - 1);
        } catch (UnsupportedOperationException e) {
            list = new ArrayList<>(list);
        }
    }
}
