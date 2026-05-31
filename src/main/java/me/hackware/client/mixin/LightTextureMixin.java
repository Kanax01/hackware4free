package me.hackware.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.Std140Builder;
import me.hackware.client.systems.modules.categories.render.Ambience;
import me.hackware.client.systems.modules.categories.render.NoRender;
import me.hackware.client.systems.modules.categories.render.Fullbright;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LightTexture.class)
public class LightTextureMixin {

    @Inject(method = "calculateDarknessScale", at = @At("HEAD"), cancellable = true)
    private void hackware$noDarknessScale(LivingEntity entity, float gamma, float partialTick, CallbackInfoReturnable<Float> cir) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noDarkness()) {
            cir.setReturnValue(0.0F);
        }
    }

    @ModifyExpressionValue(
            method = "updateLightTexture",
            at = @At(value = "INVOKE", target = "Ljava/lang/Double;floatValue()F", ordinal = 1)
    )
    private float hackware$fullbrightGamma(float original) {
        Fullbright fb = Fullbright.get();
        if (fb == null) return original;

        double gamma = fb.getGamma();
        if (gamma < 0.0) return original;

        // When Ambience lighting tint is active, cap Fullbright's gamma so the
        // tint hue isn't washed out by per-channel saturation in the lightmap
        // shader. Ambience colour takes priority over max brightness.
        Ambience amb = Ambience.get();
        if (amb != null && amb.lightingEnabled()) {
            return (float) Math.min(gamma, 1.0);
        }
        return (float) gamma;
    }

    // ─── Ambience: lightmap tint ─────────────────────────────────

    /**
     * Tint both Vec3 color values written into the lightmap UBO (sky tint
     * vector at ordinal=0, block-light tint vector at ordinal=1). We mix
     * each component toward the user's chosen tint color by the configured
     * strength.
     */
    @WrapOperation(
            method = "updateLightTexture",
            at = @At(value = "INVOKE",
                     target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putVec3(Lorg/joml/Vector3fc;)Lcom/mojang/blaze3d/buffers/Std140Builder;")
    )
    private Std140Builder hackware$ambienceTintLightmap(Std140Builder builder, Vector3fc v, Operation<Std140Builder> original) {
        Ambience amb = Ambience.get();
        if (amb == null || !amb.lightingEnabled()) {
            return original.call(builder, v);
        }
        int rgb = amb.getLightingColor();
        float tr = ((rgb >> 16) & 0xFF) / 255.0f;
        float tg = ((rgb >>  8) & 0xFF) / 255.0f;
        float tb = ( rgb        & 0xFF) / 255.0f;
        float s = (float) amb.getLightingStrength();
        // multiplicative tint mixed by strength: out = lerp(v, v*tint, s)
        float r = v.x() * (1.0f - s + s * tr);
        float g = v.y() * (1.0f - s + s * tg);
        float b = v.z() * (1.0f - s + s * tb);
        return original.call(builder, new Vector3f(r, g, b));
    }
}
