package me.hackware.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.hackware.client.systems.modules.categories.player.AirPlace;
import me.hackware.client.systems.modules.categories.render.Ambience;
import me.hackware.client.systems.modules.categories.render.BlockSelection;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: weather/precipitation and block break overlay.
 * Also cancels vanilla block outline when {@link BlockSelection} or {@link AirPlace} is active.
 */
@Mixin(LevelRenderer.class)
public class LevelRendererMixin {

    @Inject(method = "renderBlockOutline", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelVanillaBlockOutline(CallbackInfo ci) {
        BlockSelection bs = BlockSelection.get();
        if (bs != null && bs.isEnabled()) ci.cancel();
        AirPlace ap = AirPlace.get();
        if (ap != null && ap.isEnabled()) ci.cancel();
    }

    @Inject(method = "addWeatherPass", at = @At("HEAD"), cancellable = true)
    private void hackware$noWeather(CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && (nr.noWeather())) ci.cancel();
    }

    /**
     * Cancel the block break overlay (crack texture) on blocks being mined.
     */
    @Inject(method = "destroyBlockProgress", at = @At("HEAD"), cancellable = true)
    private void hackware$noBlockBreakOverlay(int breakerId, BlockPos pos, int progress, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noBlockBreakOverlay()) {
            ci.cancel();
        }
    }

    // ─── Ambience: cloud color override ──────────────────────────

    /**
     * Override the cloud color argument (int, index=5) passed to addCloudsPass.
     * Argument layout: (FrameGraphBuilder, CloudStatus, Vec3, long, float, int, float).
     */
    @ModifyArg(
            method = "renderLevel",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/client/renderer/LevelRenderer;addCloudsPass(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;Lnet/minecraft/client/CloudStatus;Lnet/minecraft/world/phys/Vec3;JFIF)V"),
            index = 5
    )
    private int hackware$ambienceCloudColor(int original) {
        Ambience amb = Ambience.get();
        if (amb != null && amb.skyEnabled()) return amb.getCloudColor();
        return original;
    }

    // ─── Ambience: sky color override ────────────────────────────

    /**
     * Override SkyRenderState.skyColor reads (used by SkyRenderer.renderSkyDisc).
     */
    @ModifyExpressionValue(
            method = "method_62215",
            at = @At(value = "FIELD",
                     target = "Lnet/minecraft/client/renderer/state/SkyRenderState;skyColor:I")
    )
    private static int hackware$ambienceSkyColor(int original) {
        Ambience amb = Ambience.get();
        if (amb != null && amb.skyEnabled()) return amb.getSkyColor();
        return original;
    }

    /**
     * Override SkyRenderState.sunriseAndSunsetColor reads when user has opted in.
     */
    @ModifyExpressionValue(
            method = "method_62215",
            at = @At(value = "FIELD",
                     target = "Lnet/minecraft/client/renderer/state/SkyRenderState;sunriseAndSunsetColor:I")
    )
    private static int hackware$ambienceSunriseColor(int original) {
        Ambience amb = Ambience.get();
        if (amb != null && amb.skyEnabled() && amb.overrideSunrise()) return amb.getSunriseColor();
        return original;
    }
}
