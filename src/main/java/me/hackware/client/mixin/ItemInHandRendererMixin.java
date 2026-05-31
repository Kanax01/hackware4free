package me.hackware.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.api.util.IrisCompat;
import me.hackware.client.render.EspShaderCollector;
import me.hackware.client.render.TeeSubmitCollector;
import me.hackware.client.render.postprocess.HandShader;
import me.hackware.client.systems.modules.categories.render.Shaders;
import me.hackware.client.systems.modules.categories.render.ViewModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.joml.Quaternionfc;

/**
 * Captures hand silhouettes for the Hand Shader using a "tee-collector"
 * approach: the normal {@link SubmitNodeCollector} parameter is wrapped
 * so that every geometry submission (model, model-part, item) is
 * forwarded to <em>both</em> the original MC collector <em>and</em> our
 * {@link EspShaderCollector} simultaneously.
 *
 * <p>This eliminates the transform desynchronisation that occurred when
 * re-invoking {@code renderHandsWithItems} in a separate pass — because
 * our outline buffer receives geometry at the exact same PoseStack state
 * and GL context as the normal render.</p>
 *
 * <p>Only active when Iris shaders are in use.  Without Iris, the faster
 * FBO-capture path in {@code GameRendererMixin} is used instead.</p>
 */
@Mixin(ItemInHandRenderer.class)
public class ItemInHandRendererMixin {

    /** The secondary collector capturing outline silhouettes into the HandShader FBO. */
    @Unique
    private EspShaderCollector hackware$handCollector;

    /** Whether a tee-capture is active this invocation. */
    @Unique
    private boolean hackware$captureActive;

    // ─── ViewModel: apply hand transforms ────────────────────────

    @Inject(method = "renderHandsWithItems", at = @At("HEAD"))
    private void hackware$viewModelTransforms(float partialTick, PoseStack poseStack,
                                              SubmitNodeCollector collector,
                                              LocalPlayer player, int light,
                                              CallbackInfo ci) {
        ViewModel vm = ViewModel.get();
        if (vm == null || !vm.isEnabled()) return;
        vm.applyTransforms(poseStack, partialTick);
    }

    @Redirect(method = "renderHandsWithItems",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;mulPose(Lorg/joml/Quaternionfc;)V",
                    ordinal = 0))
    private void hackware$noSwayPitch(PoseStack poseStack, Quaternionfc quaternion) {
        ViewModel vm = ViewModel.get();
        if (vm == null || !vm.noSway()) poseStack.mulPose(quaternion);
    }

    @Redirect(method = "renderHandsWithItems",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;mulPose(Lorg/joml/Quaternionfc;)V",
                    ordinal = 1))
    private void hackware$noSwayYaw(PoseStack poseStack, Quaternionfc quaternion) {
        ViewModel vm = ViewModel.get();
        if (vm == null || !vm.noSway()) poseStack.mulPose(quaternion);
    }

    @Inject(method = "shouldInstantlyReplaceVisibleItem", at = @At("HEAD"), cancellable = true)
    private void hackware$hideSwapAnimation(ItemStack visibleStack, ItemStack currentStack,
                                            CallbackInfoReturnable<Boolean> cir) {
        ViewModel vm = ViewModel.get();
        if (vm != null && vm.hideSwapping()) {
            cir.setReturnValue(true);
        }
    }

    @ModifyExpressionValue(method = "tick",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;getItemSwapScale(F)F"))
    private float hackware$oldEquipProgress(float swapScale) {
        ViewModel vm = ViewModel.get();
        return vm != null && vm.oldAnimations() ? 1.0f : swapScale;
    }

    // ─── ViewModel: Swing subcategory ────────────────────────────

    /** Scale the swing arc rotation angles by the user's Rotation multiplier. */
    @org.spongepowered.asm.mixin.injection.ModifyArg(method = "applyItemArmAttackTransform",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;"))
    private float hackware$swingRotationScale(float degrees) {
        ViewModel vm = ViewModel.get();
        if (vm == null || !vm.swingEnabled()) return degrees;
        return degrees * vm.swingRotation();
    }

    /** Apply the user's Y/Z translation offsets at the start of the swing transform,
     *  and the per-hand X offset (negated for offhand). */
    @Inject(method = "applyItemArmAttackTransform", at = @At("HEAD"))
    private void hackware$swingTranslate(PoseStack poseStack,
                                         net.minecraft.world.entity.HumanoidArm arm,
                                         float swingProgress, CallbackInfo ci) {
        ViewModel vm = ViewModel.get();
        if (vm == null || !vm.isEnabled()) return;

        // Per-hand X offset: mainhand uses positive, offhand uses negative
        float px = vm.getPosX();
        if (px != 0f) {
            net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
            boolean isOffhand = (player != null && arm != player.getMainArm());
            poseStack.translate(isOffhand ? -px : px, 0f, 0f);
        }

        // Swing offsets (only if swing group enabled)
        if (!vm.swingEnabled()) return;
        float yo = vm.swingYOffset();
        float zo = vm.swingZOffset();
        if (yo == 0f && zo == 0f) return;
        // Fade translation with the swing progress so it eases in/out.
        float fade = net.minecraft.util.Mth.sin(net.minecraft.util.Mth.sqrt(swingProgress) * (float) Math.PI);
        poseStack.translate(0.0f, yo * fade, zo * fade);
    }

    /**
     * At method entry, wrap the collector parameter with a
     * {@link TeeSubmitCollector} so the entire method body uses the
     * tee'd version — every submit call goes to both MC and our FBO.
     */
    @ModifyVariable(method = "renderHandsWithItems", at = @At("HEAD"),
            argsOnly = true, ordinal = 0)
    private SubmitNodeCollector hackware$wrapCollector(SubmitNodeCollector original) {
        hackware$captureActive = false;

        // Only use this path when Iris shaders are active.
        if (!IrisCompat.areShadersActive()) return original;

        Shaders module = Shaders.get();
        if (module == null || !module.isEnabled() || !module.isHandShadersEnabled())
            return original;

        HandShader hs = HandShader.get();
        hs.ensureInitialized();
        if (!hs.isReady()) return original;

        hs.beginFrame();
        hs.bindFbo();

        int handColor = module.getHandColor() | 0xFF000000;
        OutlineBufferSource outlineBuf = new OutlineBufferSource();
        hackware$handCollector = new EspShaderCollector(outlineBuf);
        hackware$handCollector.setColor(handColor);
        hackware$captureActive = true;

        return new TeeSubmitCollector(original, hackware$handCollector);
    }

    /**
     * After the method body completes, flush the outline buffer into the
     * HandShader FBO and schedule the deferred composite.
     */
    @Inject(method = "renderHandsWithItems", at = @At("TAIL"))
    private void hackware$flushHandCapture(float partialTick, PoseStack poseStack,
                                           SubmitNodeCollector collector,
                                           LocalPlayer player, int light,
                                           CallbackInfo ci) {
        if (!hackware$captureActive) return;
        hackware$captureActive = false;

        try {
            hackware$handCollector.flush();
        } finally {
            HandShader.get().unbindFbo();
        }

        // Schedule deferred composite with current settings
        Shaders module = Shaders.get();
        if (module == null) return;

        HandShader hs = HandShader.get();
        boolean fillEnabled    = module.isHandFillEnabled();
        boolean outlineEnabled = module.isHandOutlineEnabled();
        float fillOpacity    = fillEnabled    ? module.getHandFillAlpha() / 255.0f : 0.0f;
        float outlineWidth   = outlineEnabled ? (float) module.getHandOutlineWidth() : 0.0f;
        float outlineOpacity = outlineEnabled ? 1.0f : 0.0f;
        int modeOrdinal      = module.getMode();

        hs.requestComposite(outlineWidth, fillOpacity, outlineOpacity,
                fillEnabled, outlineEnabled, modeOrdinal,
                module.getContrast(), module.getScale(), module.getTimeScale(),
                module.getHandColor(),
                module.isGrayscale(),
                module.isGlowEnabled(),
                (float) module.getGlowWidth(),
                module.getGlowAlpha() / 255.0f,
                (float) module.getGlowFalloff(),
                module.getGlowMode().ordinal(),
                (float) module.getGlowInward(),
                module.isGlowSmooth(),
                module.isGlowAdditive(),
                module.getGlowDirCount(),
                module.getGlowStepCount(),
                module.getGlowThreshold());

        hackware$handCollector = null;
    }
}
