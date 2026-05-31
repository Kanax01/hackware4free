package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress sign text rendering.
 */
@Mixin(AbstractSignRenderer.class)
public class AbstractSignRendererMixin {

    @Inject(method = "submitSignText", at = @At("HEAD"), cancellable = true)
    private void hackware$noSignText(CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noSignText()) ci.cancel();
    }
}
