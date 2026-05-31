package me.hackware.client.mixin;

import me.hackware.client.render.particle.HackwareParticles;
import me.hackware.client.systems.modules.categories.render.PopEffects;
import me.hackware.client.systems.modules.categories.render.PopEffects.ParticleMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SimpleAnimatedParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TotemParticle;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TotemParticle.class)
public abstract class TotemParticleMixin extends SimpleAnimatedParticle {

    protected TotemParticleMixin(ClientLevel level, double x, double y, double z,
                                 SpriteSet sprites, float scale) {
        super(level, x, y, z, sprites, scale);
    }

    /**
     * Vanilla TotemParticle has one particle type but two internal color branches:
     * a rarer yellow branch and the common green branch.  Either recolor those
     * branches in-place, or — when "Sped Image" mode is on — kill the vanilla
     * particle and spawn a textured replacement at the same position/velocity.
     */
    @Inject(method = "<init>", at = @At("TAIL"))
    private void hackware$customizeTotemColors(ClientLevel level, double x, double y, double z,
                                               double xSpeed, double ySpeed, double zSpeed,
                                               SpriteSet sprites, CallbackInfo ci) {
        PopEffects tp = PopEffects.get();
        if (tp == null || !tp.shouldCustomize(ParticleTypes.TOTEM_OF_UNDYING)) return;

        boolean yellowVariant = this.rCol >= 0.5f && this.gCol >= 0.5f;

        ParticleMode mode = tp.getParticle();
        if (mode != ParticleMode.DEFAULT) {
            // Kill the vanilla particle — zero everything so it's
            // invisible and dies on the first tick.
            this.remove();
            this.lifetime = 0;
            this.alpha = 0f;
            this.quadSize = 0f;
            Minecraft mc = Minecraft.getInstance();
            if (mc.particleEngine == null) return;
            SimpleParticleType customType = switch (mode) {
                case SPED  -> HackwareParticles.SPED;
                case TRANS -> HackwareParticles.TRANS;
                default    -> null;
            };
            if (customType == null) return;
            Particle replacement = mc.particleEngine.createParticle(
                customType, x, y, z, xSpeed, ySpeed, zSpeed);
            if (replacement instanceof SimpleAnimatedParticle sap) {
                sap.setColor(tp.getRgb(yellowVariant));
                sap.scale(tp.getScale(mode));
            }
            return;
        }

        // DEFAULT mode: recolor and scale the vanilla particle in-place.
        int rgb = tp.getRgb(yellowVariant);
        float s = tp.getScale(ParticleMode.DEFAULT);

        this.setColor(rgb);
        this.quadSize *= s;
    }
}
