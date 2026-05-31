package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.client.ViaTweaks;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Swaps the item stack used for model resolution so Via-downgraded items
 * (e.g. a Mace served as Netherite Axe on a 1.20.3 client) render with the
 * model of their original item. Hooks {@code updateForTopItem}, which is the
 * single entry point used by both GUI rendering and held-item rendering, so
 * the swap propagates everywhere a model is shown.
 */
@Mixin(ItemModelResolver.class)
public abstract class ItemModelResolverMixin {

    @ModifyVariable(method = "updateForTopItem", at = @At("HEAD"), argsOnly = true)
    private ItemStack hackware$restoreViaStack(ItemStack stack) {
        ViaTweaks.ensureSwapped(stack);
        return ViaTweaks.maybeRestoreDisplayStack(stack);
    }
}
