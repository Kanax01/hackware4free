package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.Ambience;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks {@link SkyRenderer}:
 *   - NoRender: suppress the dark disc rendered below the horizon.
 *   - Ambience (Sky group): always render the dark disc and recolor it from
 *     vanilla black to the user's chosen sky color so the full skybox
 *     (top and bottom hemisphere) matches.
 */
@Mixin(SkyRenderer.class)
public class SkyRendererMixin {

    @Inject(method = "shouldRenderDarkDisc", at = @At("HEAD"), cancellable = true)
    private void hackware$darkDiscOverride(float partialTick, ClientLevel level,
                                            CallbackInfoReturnable<Boolean> cir) {
        Ambience amb = Ambience.get();
        if (amb != null && amb.skyEnabled()) {
            // Force the bottom hemisphere (dark disc) to always render so we
            // can recolor it; otherwise vanilla skips it when above the
            // horizon and the bottom half stays the framebuffer/fog color.
            cir.setReturnValue(true);
            return;
        }
        NoRender nr = NoRender.get();
        if (nr != null && nr.noFog()) {
            cir.setReturnValue(false);
        }
    }

    /**
     * Vanilla {@code renderDarkDisc} calls
     * {@code DynamicUniforms.writeTransform(Matrix4fc, Vector4fc, Vector3fc, Matrix4fc)}
     * with {@code new Vector4f(0,0,0,1)} as the color modulator, which forces
     * the bottom hemisphere to black. When Ambience sky is on, swap that
     * color modulator for the user's sky color.
     */
    @ModifyArg(
        method = "renderDarkDisc",
        at = @At(value = "INVOKE",
                 target = "Lnet/minecraft/client/renderer/DynamicUniforms;writeTransform(Lorg/joml/Matrix4fc;Lorg/joml/Vector4fc;Lorg/joml/Vector3fc;Lorg/joml/Matrix4fc;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"),
        index = 1
    )
    private Vector4fc hackware$darkDiscColor(Vector4fc original) {
        Ambience amb = Ambience.get();
        if (amb != null && amb.skyEnabled()) {
            int rgb = amb.getSkyColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >>  8) & 0xFF) / 255.0f;
            float b = ( rgb        & 0xFF) / 255.0f;
            return new Vector4f(r, g, b, 1.0f);
        }
        return original;
    }
}
