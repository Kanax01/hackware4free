package me.hackware.api.event.impl.render;

import me.hackware.api.event.Event;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;

/**
 * Fired when {@link net.minecraft.world.item.Item#getTooltipImage} is called,
 * allowing listeners to provide custom tooltip data (e.g. container previews).
 * <p>
 * Set {@link #tooltipData} to a non-null value to inject a custom tooltip
 * component; the mixin will return it as {@code Optional.of(tooltipData)}.
 */
public class TooltipDataEvent extends Event {

    public final ItemStack itemStack;
    public TooltipComponent tooltipData;

    public TooltipDataEvent(ItemStack itemStack) {
        this.itemStack = itemStack;
    }
}
