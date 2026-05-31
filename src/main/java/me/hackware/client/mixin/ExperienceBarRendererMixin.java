package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.contextualbar.ExperienceBarRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress the experience bar.
 */
@Mixin(ExperienceBarRenderer.class)
public class ExperienceBarRendererMixin {

    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void hackware$noExpBarBg(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noExperience()) ci.cancel();
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void hackware$noExpBar(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noExperience()) ci.cancel();
    }
}
