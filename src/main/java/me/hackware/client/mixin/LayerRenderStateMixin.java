package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress enchantment glint by forcing foil type to NONE.
 */
@Mixin(ItemStackRenderState.LayerRenderState.class)
public class LayerRenderStateMixin {

    @Inject(method = "setFoilType", at = @At("HEAD"), cancellable = true)
    private void hackware$noEnchantGlint(ItemStackRenderState.FoilType foilType, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noEnchantGlint()) {
            ci.cancel(); // Leaves foilType as NONE (default from clear())
        }
    }
}
