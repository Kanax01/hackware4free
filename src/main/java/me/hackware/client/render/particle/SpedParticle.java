package me.hackware.client.render.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SimpleAnimatedParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.RandomSource;

/**
 * Hackware's totem replacement particle. Renders the {@code sped.png}
 * texture in place of the vanilla totem glitter, with vanilla-style
 * physics (outward fling, gravity-pull, fade) so it visually replaces
 * a totem burst 1-for-1.
 */
public class SpedParticle extends SimpleAnimatedParticle {

    private SpedParticle(ClientLevel level, double x, double y, double z,
                         double xSpeed, double ySpeed, double zSpeed,
                         SpriteSet sprites) {
        super(level, x, y, z, sprites, 1.25f);
        this.friction = 0.6f;
        this.xd = xSpeed;
        this.yd = ySpeed;
        this.zd = zSpeed;
        // sped.png is a full-resolution PNG (much larger than vanilla's 8x8
        // glitter sprite), so shrink the base quad way down to match.
        this.quadSize *= 0.18f;
        this.lifetime = 60 + this.random.nextInt(12);
        setSpriteFromAge(sprites);
    }

    public static class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level,
                                       double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed,
                                       RandomSource random) {
            return new SpedParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, sprites);
        }
    }
}
