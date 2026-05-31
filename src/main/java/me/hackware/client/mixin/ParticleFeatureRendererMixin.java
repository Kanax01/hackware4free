package me.hackware.client.mixin;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.RenderTarget;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.categories.render.Chams;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.feature.ParticleFeatureRenderer;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Queue;

/**
 * Adds a behind-walls (GREATER depth test) pass for <b>selected</b>
 * particle types.
 * <p>
 * After the normal particle render completes, this mixin prepares and
 * renders the filtered {@link RenderUtils#chamsParticleRenderState}
 * (populated by {@code QuadParticleGroupMixin} during extraction)
 * with GREATER depth-test particle pipelines.
 * <p>
 * The pipeline swap is handled by {@code QuadParticleRenderStateMixin}
 * which redirects {@link RenderPass#setPipeline} to GREATER variants
 * while {@link RenderUtils#chamsParticleRendering} is set.
 */
@Mixin(ParticleFeatureRenderer.class)
public class ParticleFeatureRendererMixin {

    @Shadow
    private Queue<ParticleFeatureRenderer.ParticleBufferCache> availableBuffers;

    @Shadow
    private List<ParticleFeatureRenderer.ParticleBufferCache> usedBuffers;

    @Shadow
    private void prepareRenderPass(RenderPass renderPass) {
        throw new AssertionError("Shadow");
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void hackware$chamsParticles(SubmitNodeCollection collection, CallbackInfo ci) {
        Chams chams = Chams.get();
        if (chams == null || !chams.isParticleChamsActive()) return;
        if (RenderUtils.isIrisShadowPass()) return;

        QuadParticleRenderState chamsState = RenderUtils.chamsParticleRenderState;
        if (chamsState == null) return;
        // Consume the state so it only renders once per frame — prevents a
        // second pass after the hand (where depth is cleared) from leaking
        // particles through the first-person hand view.
        RenderUtils.chamsParticleRenderState = null;

        /* ── obtain a buffer cache from the pool ── */
        ParticleFeatureRenderer.ParticleBufferCache cache = availableBuffers.poll();
        if (cache == null) cache = new ParticleFeatureRenderer.ParticleBufferCache();
        usedBuffers.add(cache);

        /* ── prepare (builds vertex data from the filtered render state) ── */
        QuadParticleRenderState.PreparedBuffers prepared = chamsState.prepare(cache);
        if (prepared == null) return;

        /* ── render with GREATER depth-test pipelines ── */
        GpuDevice device = RenderSystem.getDevice();
        RenderTarget mainTarget = Minecraft.getInstance().getMainRenderTarget();
        TextureManager textureManager = Minecraft.getInstance().getTextureManager();

        RenderUtils.chamsParticleRendering = true;
        try {
            CommandEncoder encoder = device.createCommandEncoder();
            try (RenderPass pass = encoder.createRenderPass(
                    () -> "hackware_chams_particles",
                    mainTarget.getColorTextureView(),
                    OptionalInt.empty(),
                    mainTarget.getDepthTextureView(),
                    OptionalDouble.empty())) {
                prepareRenderPass(pass);
                chamsState.render(prepared, cache, pass, textureManager, false);
                chamsState.render(prepared, cache, pass, textureManager, true);
            }
        } finally {
            RenderUtils.chamsParticleRendering = false;
        }
    }
}
