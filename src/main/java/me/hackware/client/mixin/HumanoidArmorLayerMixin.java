package me.hackware.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.blaze3d.vertex.PoseStack;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * Hooks for {@link NoRender}: suppress player armor rendering.
 */
@Mixin(HumanoidArmorLayer.class)
public class HumanoidArmorLayerMixin {

    @Inject(method = "renderArmorPiece", at = @At("HEAD"), cancellable = true)
    private void hackware$noArmor(PoseStack poseStack, SubmitNodeCollector collector,
                                   ItemStack stack, EquipmentSlot slot, int packedLight,
                                   HumanoidRenderState renderState, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noArmor()) ci.cancel();
    }
}
