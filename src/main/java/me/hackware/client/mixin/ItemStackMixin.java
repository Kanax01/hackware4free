package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.render.ItemStackTooltipEvent;
import me.hackware.client.systems.modules.categories.client.ViaTweaks;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(ItemStack.class)
public abstract class ItemStackMixin {

    @Inject(method = "getTooltipLines", at = @At("RETURN"))
    private void hackware$modifyTooltipLines(
        Item.TooltipContext context,
        Player player,
        TooltipFlag flag,
        CallbackInfoReturnable<List<Component>> cir
    ) {
        List<Component> lines = cir.getReturnValue();
        EventBus.get().post(new ItemStackTooltipEvent((ItemStack) (Object) this, lines));
    }

    // ViaTweaks: report the upstream item identity so the rest of the
    // game (advanced tooltips, model resolution, inventory comparisons,
    // etc.) sees the real item id instead of the Via placeholder.
    // The underlying `item` field is left alone so outgoing packets
    // serialize through ViaVersion's outbound rewriter unchanged.
    @Inject(method = "getItem", at = @At("HEAD"), cancellable = true)
    private void hackware$swapToUpstreamItem(CallbackInfoReturnable<Item> cir) {
        Item swapped = ViaTweaks.maybeSwapItem((ItemStack) (Object) this);
        if (swapped != null) cir.setReturnValue(swapped);
    }

    // ViaTweaks: when ViaBackwards injected a synthetic CUSTOM_NAME (marked
    // by a "VB|<Protocol>|added_custom_name" key in custom_data), suppress
    // it so the item displays under its native translation key instead of
    // "1.21 Ominous Bottle" etc.
    @Inject(method = "getHoverName", at = @At("HEAD"), cancellable = true)
    private void hackware$stripSyntheticCustomName(CallbackInfoReturnable<Component> cir) {
        Component override = ViaTweaks.maybeOverrideHoverName((ItemStack) (Object) this);
        if (override != null) cir.setReturnValue(override);
    }

    // Vanilla getStyledHoverName forces ITALIC whenever CUSTOM_NAME is set,
    // even when we replace the hover name. Rebuild the styled component
    // without italic when ViaTweaks suppressed the synthetic CUSTOM_NAME.
    @Inject(method = "getStyledHoverName", at = @At("HEAD"), cancellable = true)
    private void hackware$stripSyntheticItalic(CallbackInfoReturnable<Component> cir) {
        ItemStack self = (ItemStack) (Object) this;
        Component override = ViaTweaks.maybeOverrideHoverName(self);
        if (override == null) return;
        net.minecraft.network.chat.MutableComponent styled =
            net.minecraft.network.chat.Component.empty().append(override).withStyle(self.getRarity().color());
        cir.setReturnValue(styled);
    }

    // ViaTweaks: override getItemName() so code that reads the item name
    // directly (bypassing getHoverName) also sees the upstream item's name
    // instead of the placeholder's. This covers the gap where the stack's
    // PatchedDataComponentMap prototype still references the placeholder's
    // ITEM_NAME default between packet arrival and doMaybeSwapItem firing.
    @Inject(method = "getItemName", at = @At("HEAD"), cancellable = true)
    private void hackware$overrideItemName(CallbackInfoReturnable<Component> cir) {
        Component override = ViaTweaks.maybeOverrideHoverName((ItemStack) (Object) this);
        if (override != null) cir.setReturnValue(override);
    }
}
