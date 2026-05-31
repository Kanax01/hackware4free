package me.hackware.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: fire overlay, liquid overlay, in-wall overlay,
 * and totem activation animation.
 */
@Mixin(ScreenEffectRenderer.class)
public class ScreenEffectRendererMixin {

    @Inject(method = "renderFire", at = @At("HEAD"), cancellable = true)
    private static void hackware$noFireOverlay(PoseStack poseStack, MultiBufferSource bufferSource, TextureAtlasSprite sprite, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noFireOverlay()) ci.cancel();
    }

    @Inject(method = "renderWater", at = @At("HEAD"), cancellable = true)
    private static void hackware$noLiquidOverlay(Minecraft minecraft, PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noLiquidOverlay()) ci.cancel();
    }

    @Inject(method = "renderTex", at = @At("HEAD"), cancellable = true)
    private static void hackware$noInWallOverlay(TextureAtlasSprite sprite, PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noInWallOverlay()) ci.cancel();
    }

    @Inject(method = "displayItemActivation", at = @At("HEAD"), cancellable = true)
    private void hackware$noTotemAnimation(ItemStack stack, RandomSource random, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noTotemAnimation() && stack.is(Items.TOTEM_OF_UNDYING)) {
            ci.cancel();
        }
    }
}
