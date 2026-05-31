package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.contextualbar.ContextualBarRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress the experience level number text.
 */
@Mixin(ContextualBarRenderer.class)
public interface ContextualBarRendererMixin {

    @Inject(method = "renderExperienceLevel", at = @At("HEAD"), cancellable = true)
    private static void hackware$noExpLevel(GuiGraphics graphics, Font font, int level, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noExperience()) ci.cancel();
    }
}
