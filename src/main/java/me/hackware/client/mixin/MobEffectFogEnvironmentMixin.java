package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.fog.environment.BlindnessFogEnvironment;
import net.minecraft.client.renderer.fog.environment.DarknessFogEnvironment;
import net.minecraft.client.renderer.fog.environment.MobEffectFogEnvironment;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks for {@link NoRender}: suppress blindness and darkness fog effects.
 */
@Mixin(MobEffectFogEnvironment.class)
public class MobEffectFogEnvironmentMixin {

    @Inject(method = "isApplicable", at = @At("HEAD"), cancellable = true)
    private void hackware$noMobEffectFog(FogType fogType, Entity entity, CallbackInfoReturnable<Boolean> cir) {
        NoRender nr = NoRender.get();
        if (nr == null) return;

        if ((Object) this instanceof BlindnessFogEnvironment && nr.noBlindnessOverlay()) {
            cir.setReturnValue(false);
        } else if ((Object) this instanceof DarknessFogEnvironment && nr.noDarkness()) {
            cir.setReturnValue(false);
        }
    }
}
