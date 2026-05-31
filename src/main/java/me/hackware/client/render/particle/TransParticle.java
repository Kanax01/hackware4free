package me.hackware.client.render.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SimpleAnimatedParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.RandomSource;

/**
 * Trans-flag themed totem replacement particle. Renders the {@code trans.png}
 * texture in place of the vanilla totem glitter, with vanilla-style
 * physics (outward fling, gravity-pull, fade).
 */
public class TransParticle extends SimpleAnimatedParticle {

    private TransParticle(ClientLevel level, double x, double y, double z,
                         double xSpeed, double ySpeed, double zSpeed,
                         SpriteSet sprites) {
        super(level, x, y, z, sprites, 1.25f);
        this.friction = 0.6f;
        this.xd = xSpeed;
        this.yd = ySpeed;
        this.zd = zSpeed;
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
            return new TransParticle(level, x, y, z, xSpeed, ySpeed, zSpeed, sprites);
        }
    }
}
