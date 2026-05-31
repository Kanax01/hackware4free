package me.hackware.api.util;

import net.minecraft.core.particles.ParticleType;

/**
 * Duck interface mixed into {@link net.minecraft.client.particle.Particle}
 * by {@link ParticleMixin} to store the {@link ParticleType} that created
 * each particle instance.
 * <p>
 * This allows per-particle-type filtering at extraction time so that only
 * selected particle types are rendered through walls by the chams system.
 */
public interface HackwareParticle {
    ParticleType<?> hackware$getParticleType();
    void hackware$setParticleType(ParticleType<?> type);
}
