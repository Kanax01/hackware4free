package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress toast notifications.
 */
@Mixin(ToastManager.class)
public class ToastManagerMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void hackware$noToasts(GuiGraphics graphics, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noToastNotifications()) ci.cancel();
    }
}
