package me.hackware.client.mixin;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes ItemStack's underlying {@code item} field so ViaTweaks can read
 * the raw placeholder identity without re-entering its own {@code getItem}
 * mixin (which would loop), and rewrite it in-place so the stack becomes
 * natively the upstream item once detected.
 */
@Mixin(ItemStack.class)
public interface ItemStackAccessor {

    @Accessor("item")
    Item hackware$getItemField();

    @Accessor("item")
    void hackware$setItemField(Item item);
}
