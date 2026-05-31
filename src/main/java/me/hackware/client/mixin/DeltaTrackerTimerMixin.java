package me.hackware.client.mixin;

import me.hackware.api.util.TimerUtils;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks the tick timer to apply a global timer multiplier from {@link TimerUtils}.
 * When the multiplier is != 1.0, the timer advances faster or slower.
 */
@Mixin(DeltaTracker.Timer.class)
public class DeltaTrackerTimerMixin {

    @Shadow private float msPerTick;

    @Inject(method = "advanceTime(JZ)I", at = @At("HEAD"))
    private void hackware$applyTimerMultiplier(long nanoTime, boolean renderTick, CallbackInfoReturnable<Integer> cir) {
        float mult = TimerUtils.getMultiplier();
        if (mult != 1.0f) {
            this.msPerTick = 50.0f / mult;
        } else {
            this.msPerTick = 50.0f;
        }
    }
}
