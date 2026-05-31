package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.environment.WaterFogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks for {@link NoRender}: suppress the underwater fog and tint when the
 * liquid overlay is disabled, so the player can see clearly underwater.
 */
@Mixin(WaterFogEnvironment.class)
public class WaterFogEnvironmentMixin {

    @Inject(method = "setupFog", at = @At("TAIL"))
    private void hackware$noWaterFog(FogData fogData, Camera camera, ClientLevel level, float renderDistance, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noLiquidOverlay()) {
            fogData.environmentalStart = -8.0F;
            fogData.environmentalEnd = renderDistance * 2.0F;
        }
    }

    @Inject(method = "getBaseColor", at = @At("HEAD"), cancellable = true)
    private void hackware$noWaterTint(ClientLevel level, Camera camera, int baseColor, float partialTick, CallbackInfoReturnable<Integer> cir) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noLiquidOverlay()) {
            cir.setReturnValue(baseColor);
        }
    }
}
