package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.input.MouseClickEvent;
import me.hackware.api.event.impl.input.MouseScrollEvent;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link MouseClickEvent} and {@link MouseScrollEvent} for input handling.
 */
@Mixin(MouseHandler.class)
public class MouseHandlerMixin {

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void hackware$onMouseButton(long window, MouseButtonInfo mouseButtonInfo, int action, CallbackInfo ci) {
        MouseClickEvent.Action eventAction = MouseClickEvent.fromGlfw(action);
        MouseClickEvent event = EventBus.get().post(new MouseClickEvent(
                mouseButtonInfo.button(), eventAction, mouseButtonInfo.modifiers()
        ));
        if (event.isCancelled()) {
            ci.cancel();
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void hackware$onScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        MouseScrollEvent event = EventBus.get().post(new MouseScrollEvent(xOffset, yOffset));
        if (event.isCancelled()) {
            ci.cancel();
        }
    }
}
