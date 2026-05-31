package me.hackware.client.mixin;

import me.hackware.api.util.HackwareParticle;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ParticleEngine.class)
public class ParticleEngineMixin {

    @Inject(method = "createParticle", at = @At("HEAD"), cancellable = true)
    private void hackware$noParticles(ParticleOptions options, double x, double y, double z,
                                      double xSpeed, double ySpeed, double zSpeed,
                                      CallbackInfoReturnable<Particle> cir) {
        NoRender nr = NoRender.get();
        if (nr == null) return;

        if (nr.shouldCancelParticle(options.getType())) {
            cir.setReturnValue(null);
            return;
        }

        if (nr.noWeather() && options.getType() == ParticleTypes.RAIN) {
            cir.setReturnValue(null);
        }
    }

    /**
     * Tags every newly-created particle with its {@link ParticleType}
     * so that the chams system can filter by type at extraction time.
     */
    @Inject(method = "createParticle", at = @At("RETURN"))
    private void hackware$tagParticleType(ParticleOptions options, double x, double y, double z,
                                          double xSpeed, double ySpeed, double zSpeed,
                                          CallbackInfoReturnable<Particle> cir) {
        Particle particle = cir.getReturnValue();
        if (particle != null) {
            ((HackwareParticle) particle).hackware$setParticleType(options.getType());
        }
    }
}
