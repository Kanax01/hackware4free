package me.hackware.client.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import me.hackware.api.util.RenderUtils;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * During the chams particle pass, replaces the standard particle
 * pipeline ({@code OPAQUE_PARTICLE} / {@code TRANSLUCENT_PARTICLE})
 * with GREATER depth-test variants so that occluded particles
 * become visible through terrain.
 * <p>
 * The redirect intercepts {@link RenderPass#setPipeline(RenderPipeline)}
 * inside {@link QuadParticleRenderState#render}.  When
 * {@link RenderUtils#chamsParticleRendering} is set (by
 * {@code ParticleFeatureRendererMixin}), the pipeline is swapped to a
 * GREATER variant registered with Iris as
 * {@code IrisProgram.PARTICLES} / {@code PARTICLES_TRANSLUCENT}.
 */
@Mixin(QuadParticleRenderState.class)
public class QuadParticleRenderStateMixin {

    @Redirect(method = "render",
              at = @At(value = "INVOKE",
                       target = "Lcom/mojang/blaze3d/systems/RenderPass;setPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V"))
    private void hackware$swapParticlePipeline(RenderPass renderPass, RenderPipeline pipeline) {
        if (RenderUtils.chamsParticleRendering) {
            renderPass.setPipeline(RenderUtils.getGreaterParticlePipeline(pipeline));
        } else {
            renderPass.setPipeline(pipeline);
        }
    }
}
