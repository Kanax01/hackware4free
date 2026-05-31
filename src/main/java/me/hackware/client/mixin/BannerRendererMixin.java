package me.hackware.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.client.renderer.blockentity.state.BannerRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress or modify banner rendering.
 * <p>
 * When set to {@code None}, cancels the entire banner render.
 * When set to {@code Pillar}, clears the pattern layers so only the plain
 * pole/base color is drawn (no flag patterns).
 */
@Mixin(BannerRenderer.class)
public class BannerRendererMixin {

    @Inject(method = "submit(Lnet/minecraft/client/renderer/blockentity/state/BannerRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V", at = @At("HEAD"), cancellable = true)
    private void hackware$noBanner(BannerRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null) {
            NoRender.BannerRenderMode mode = nr.getBannerRenderMode();
            if (mode == NoRender.BannerRenderMode.None) {
                ci.cancel();
            } else if (mode == NoRender.BannerRenderMode.BackgroundOnly) {
                // Strip all banner pattern layers so only the plain pole renders
                state.patterns = BannerPatternLayers.EMPTY;
            }
        }
    }
}
