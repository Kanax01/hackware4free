package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.render.OpenScreenEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.RenderThreadWatchdog;
import me.hackware.client.systems.modules.categories.player.FastUse;
import me.hackware.client.systems.modules.categories.player.Multitask;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link PreTickEvent} at the start and {@link TickEvent} at the end
 * of each client tick. Also fires {@link OpenScreenEvent} when a screen is
 * opened/closed and contains the {@link Multitask} redirects so that
 * attack/interact clicks are processed even while the player is using an item.
 */
@Mixin(Minecraft.class)
public class MinecraftClientMixin {

    @Shadow private int rightClickDelay;

    @Inject(method = "tick", at = @At("HEAD"))
    private void hackware$watchdogHeartbeat(CallbackInfo ci) {
        RenderThreadWatchdog.heartbeat();
        if (Minecraft.getInstance().player != null) {
            EventBus.get().post(new PreTickEvent());
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void hackware$onTick(CallbackInfo ci) {
        if (Minecraft.getInstance().player != null) {
            EventBus.get().post(new TickEvent());
        }
    }

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void hackware$onSetScreen(Screen screen, CallbackInfo ci) {
        OpenScreenEvent event = EventBus.get().post(new OpenScreenEvent(screen));
        if (event.isCancelled()) {
            ci.cancel();
        }
    }

    // ─── Multitask: allow attack/interact while using items ──────

    /**
     * Redirects the first {@code player.isUsingItem()} in handleKeybinds()
     * (the if-else branch that swallows all clicks while using an item).
     * <p>
     * When Multitask is enabled and the use key is still held, returns false
     * so the else-branch runs (allowing attacks while eating). But when the
     * use key is released, returns the real value so vanilla's
     * {@code releaseUsingItem()} path executes normally.
     */
    @Redirect(method = "handleKeybinds",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z",
                       ordinal = 0))
    private boolean hackware$multitaskHandleKeybinds(LocalPlayer player) {
        Multitask mt = Multitask.get();
        if (mt != null && mt.isEnabled()) {
            // If using an item but the use key was released, let vanilla handle
            // the release so eating/drinking/blocking stops properly.
            if (player.isUsingItem() && !Minecraft.getInstance().options.keyUse.isDown()) {
                return true;
            }
            return false;
        }
        return player.isUsingItem();
    }

    /**
     * Redirects {@code player.isUsingItem()} in continueAttack() so
     * held-attack (mining/breaking blocks) works while eating.
     */
    @Redirect(method = "continueAttack",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z"))
    private boolean hackware$multitaskContinueAttack(LocalPlayer player) {
        Multitask mt = Multitask.get();
        if (mt != null && mt.isEnabled()) return false;
        return player.isUsingItem();
    }

    // ─── FastUse: reduce right-click delay after item use ────

    /**
     * Right after {@code startUseItem()} sets {@code rightClickDelay = 4},
     * overwrite it with the value from the FastUse module.
     */
    @Inject(method = "startUseItem",
            at = @At(value = "FIELD",
                     target = "Lnet/minecraft/client/Minecraft;rightClickDelay:I",
                     ordinal = 0,
                     shift = At.Shift.AFTER))
    private void hackware$fastUse(CallbackInfo ci) {
        FastUse fu = FastUse.get();
        if (fu != null && fu.isEnabled()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) {
                this.rightClickDelay = fu.getItemUseCooldown(
                    mc.player.getItemInHand(InteractionHand.MAIN_HAND));
            }
        }
    }
}
