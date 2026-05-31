package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress the "Loading terrain" screen.
 */
@Mixin(LevelLoadingScreen.class)
public class LevelLoadingScreenMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void hackware$noLoadingScreen(GuiGraphics graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noLoadingTerrainScreen()) ci.cancel();
    }

    @Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
    private void hackware$noLoadingScreenBg(GuiGraphics graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noLoadingTerrainScreen()) ci.cancel();
    }
}
