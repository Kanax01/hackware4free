package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.render.TooltipDataEvent;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

@Mixin(Item.class)
public abstract class ItemMixin {

    @Inject(method = "getTooltipImage", at = @At("HEAD"), cancellable = true)
    private void hackware$onTooltipData(ItemStack stack, CallbackInfoReturnable<Optional<TooltipComponent>> cir) {
        TooltipDataEvent event = new TooltipDataEvent(stack);
        EventBus.get().post(event);

        if (event.tooltipData != null) {
            cir.setReturnValue(Optional.of(event.tooltipData));
        }
    }
}
