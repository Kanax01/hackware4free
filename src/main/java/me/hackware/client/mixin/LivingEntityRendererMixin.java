package me.hackware.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.api.util.RenderUtils;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks {@link LivingEntityRenderer} for per-entity render context tracking.
 * <ul>
 *     <li>{@code submit} HEAD — sets current rendering entity type + position.</li>
 *     <li>{@code submit} RETURN — clears them.</li>
 * </ul>
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState, M extends EntityModel<? super S>> {

    /* ─── set render context around submit() ─── */

    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V",
            at = @At("HEAD"))
    private void hackware$beforeSubmit(S state, PoseStack poseStack,
                                       SubmitNodeCollector collector,
                                       CameraRenderState camera,
                                       CallbackInfo ci) {
        RenderUtils.currentRenderingEntityType = state.entityType;
        RenderUtils.currentRenderingEntityPos = new net.minecraft.world.phys.Vec3(state.x, state.y, state.z);
    }

    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V",
            at = @At("RETURN"))
    private void hackware$afterSubmit(S state, PoseStack poseStack,
                                      SubmitNodeCollector collector,
                                      CameraRenderState camera,
                                      CallbackInfo ci) {
        RenderUtils.currentRenderingEntityType = null;
        RenderUtils.currentRenderingEntityPos = null;
    }
}
