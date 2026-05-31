package me.hackware.client.mixin;

import me.hackware.api.util.HackwareParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.ParticleType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Mixes into {@link Particle} to implement the {@link HackwareParticle}
 * duck interface, storing the {@link ParticleType} that created each
 * particle.  Tagged at creation time by {@link ParticleEngineMixin}.
 */
@Mixin(Particle.class)
public class ParticleMixin implements HackwareParticle {

    @Unique
    private ParticleType<?> hackware$particleType;

    @Override
    public ParticleType<?> hackware$getParticleType() {
        return hackware$particleType;
    }

    @Override
    public void hackware$setParticleType(ParticleType<?> type) {
        hackware$particleType = type;
    }
}
