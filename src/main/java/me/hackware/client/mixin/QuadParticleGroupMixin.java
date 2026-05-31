package me.hackware.client.mixin;

import me.hackware.api.util.HackwareParticle;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.categories.render.Chams;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Queue;

/**
 * Hooks into {@link QuadParticleGroup#extractRenderState} to build a
 * separate {@link QuadParticleRenderState} containing <b>only</b>
 * particles whose types are selected in the Chams "Particles" setting.
 * <p>
 * The filtered state is stored on {@link RenderUtils#chamsParticleRenderState}
 * and later rendered by {@code ParticleFeatureRendererMixin} with
 * GREATER depth-test pipelines so only the selected particles are
 * visible through terrain.
 */
@Mixin(QuadParticleGroup.class)
public class QuadParticleGroupMixin {

    @Unique
    private QuadParticleRenderState hackware$chamsState;

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void hackware$extractChamsParticles(Frustum frustum, Camera camera, float partialTick,
                                                CallbackInfoReturnable<?> cir) {
        Chams chams = Chams.get();
        if (chams == null || !chams.isParticleChamsActive()) {
            RenderUtils.chamsParticleRenderState = null;
            return;
        }
        if (RenderUtils.isIrisShadowPass()) {
            RenderUtils.chamsParticleRenderState = null;
            return;
        }

        if (hackware$chamsState == null) {
            hackware$chamsState = new QuadParticleRenderState();
        }
        hackware$chamsState.clear();

        Vec3 camPos = camera.position();

        @SuppressWarnings("unchecked")
        Queue<SingleQuadParticle> particles =
                ((ParticleGroup<SingleQuadParticle>) (Object) this).particles;

        for (SingleQuadParticle particle : particles) {
            if (!frustum.pointInFrustum(particle.x, particle.y, particle.z)) continue;

            ParticleType<?> type = ((HackwareParticle) particle).hackware$getParticleType();
            if (type == null) continue;

            double dx = particle.x - camPos.x;
            double dz = particle.z - camPos.z;
            double distSq = dx * dx + dz * dz;

            if (!chams.shouldApplyParticle(type, distSq)) continue;

            particle.extract(hackware$chamsState, camera, partialTick);
        }

        RenderUtils.chamsParticleRenderState = hackware$chamsState;
    }
}
