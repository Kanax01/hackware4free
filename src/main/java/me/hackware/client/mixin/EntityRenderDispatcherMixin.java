package me.hackware.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.categories.render.Chams;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Single-pass chams rendering via {@link EntityRenderDispatcher}.
 * <p>
 * Instead of calling {@code renderer.submit()} three times (once for each
 * chams pass), we call it <b>once</b> with {@link RenderUtils#chamsEntity}
 * set.  {@code SubmitNodeCollectionMixin} detects this flag and, for every
 * {@code submitModel} / {@code submitModelPart} / {@code submitItem} call,
 * inlines one behind-walls geometry clone into order bucket 100&thinsp;000
 * with a GREATER-depth {@code RenderType} wrapper:
 * <ol>
 *   <li><b>Pass 1 (order 0)</b> — vanilla rendering ({@code LEQUAL} depth,
 *       depth write ON, colour ON). Glint/foil suppressed for consistency.</li>
 *   <li><b>Pass 2 (order 100K)</b> — GREATER depth, depth write OFF,
 *       colour ON. This renders only occluded pixels while preserving the
 *       scene depth buffer.</li>
 * </ol>
 * This eliminates extra {@code LivingEntityRenderer} pipeline traversals and
 * avoids the previous depth-seed + colour split, keeping Through Walls close
 * to one extra draw submission per model layer instead of two.
 * <p>
 * Works across all three Iris scenarios (absent, loaded/off, active).
 */
@Mixin(EntityRenderDispatcher.class)
public class EntityRenderDispatcherMixin {

    /**
     * Redirects the single {@code entityRenderer.submit()} call to set chams
     * flags that trigger inline geometry cloning in
     * {@code SubmitNodeCollectionMixin}.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V"))
    private void hackware$chamsDoublePass(EntityRenderer renderer,
                                          EntityRenderState state,
                                          PoseStack poseStack,
                                          SubmitNodeCollector collector,
                                          CameraRenderState camera) {
        // ── Determine chams applicability before any rendering ──
        Chams chams = Chams.get();
        boolean apply = false;
        if (chams != null) {
            double dx = state.x - camera.pos.x;
            double dy = state.y - camera.pos.y;
            double dz = state.z - camera.pos.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (state.entityType == EntityType.END_CRYSTAL) {
                apply = chams.shouldApplyCrystal(distSq);
            } else {
                apply = chams.shouldApply(state.entityType, distSq);
            }
        }

        // ── Single pass: vanilla rendering + inline geometry cloning ──
        // SubmitNodeCollectionMixin detects chamsEntity=true and clones every
        // geometry submission once into a GREATER-depth behind-walls bucket,
        // eliminating redundant renderer.submit() calls entirely.
        if (apply) {
            RenderUtils.chamsEntity = true;
            RenderUtils.chamsCloneFullbright = !chams.isLightingEnabled();
            RenderUtils.chamsCloneSubOrder = 0;
        }
        try {
            renderer.submit(state, poseStack, collector, camera);
        } finally {
            if (apply) {
                RenderUtils.chamsEntity = false;
                RenderUtils.chamsCloneFullbright = false;
            }
        }
    }
}
