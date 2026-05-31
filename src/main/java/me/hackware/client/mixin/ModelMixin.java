package me.hackware.client.mixin;

import me.hackware.api.util.RenderUtils;
import net.minecraft.client.model.Model;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optimises chams rendering by skipping redundant {@code resetPose()}
 * calls during the submit phase.
 * <p>
 * In the 4-pass chams system, all passes use the same entity render
 * state and execute sequentially for each entity.  Pass&nbsp;1 already
 * sets the correct bone animation poses; passes 2a, 2b, and 2c would
 * call {@code resetPose()} to zero everything out and then recalculate
 * <em>identical</em> results.  By cancelling {@code resetPose()} during
 * extra chams passes, we eliminate ~75&percnt; of the per-entity
 * animation work in the submit phase.
 */
@Mixin(Model.class)
public class ModelMixin {

    @Inject(method = "resetPose", at = @At("HEAD"), cancellable = true)
    private void hackware$skipRedundantResetPose(CallbackInfo ci) {
        if (RenderUtils.chamsSkipResetPose) {
            ci.cancel();
        }
    }
}
