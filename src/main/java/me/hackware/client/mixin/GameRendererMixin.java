package me.hackware.client.mixin;

import java.util.Map;

import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.google.common.collect.ImmutableMap;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.render.Render3DLateEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.tooltip.HackwareBannerRenderer;
import me.hackware.client.render.postprocess.BlockOutlineShader;
import me.hackware.client.render.postprocess.EntityShader;
import me.hackware.client.render.postprocess.HandShader;
import me.hackware.client.render.postprocess.WireframeBloom;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.categories.render.NoRender;
import me.hackware.client.systems.modules.categories.render.Shaders;
import me.hackware.client.systems.modules.categories.render.Zoom;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.gui.render.state.pip.PictureInPictureRenderState;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.PerspectiveProjectionMatrixBuffer;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.resources.model.MaterialSet;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Fires {@link Render3DEvent} after the world is rendered and registers the
 * custom {@link HackwareBannerRenderer} so our banner tooltip previews can
 * render through the PiP system with configurable scale.
 */
@Mixin(GameRenderer.class)
public class GameRendererMixin {

    @Shadow @Final private Camera mainCamera;
    @Shadow @Final private GuiRenderer guiRenderer;
    @Shadow private float getFov(Camera camera, float f, boolean bl) { throw new AssertionError(); }
    @Shadow public Matrix4f getProjectionMatrix(float f) { throw new AssertionError(); }
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private PerspectiveProjectionMatrixBuffer levelProjectionMatrixBuffer;

    // ─── Freecam pick redirect: temporarily move entity to camera pos ────

    @Unique private double hackware$savedX, hackware$savedY, hackware$savedZ;
    @Unique private double hackware$savedXo, hackware$savedYo, hackware$savedZo;
    @Unique private double hackware$savedXOld, hackware$savedYOld, hackware$savedZOld;
    @Unique private float hackware$savedYRot, hackware$savedXRot;
    @Unique private float hackware$savedYRotO, hackware$savedXRotO;
    @Unique private boolean hackware$pickActive;
    @Unique private boolean hackware$render3DPostedThisLevelPass;
    @Unique private PoseStack hackware$latePoseStack;
    @Unique private float hackware$latePartialTick;
    @Unique private Frustum hackware$lateFrustum;

    @Inject(method = "pick", at = @At("HEAD"))
    private void hackware$beforePick(float partialTick, CallbackInfo ci) {
        Freecam freecam = Freecam.get();
        if (freecam == null || !freecam.isActive()) {
            hackware$pickActive = false;
            return;
        }
        Entity entity = Minecraft.getInstance().getCameraEntity();
        if (entity == null) { hackware$pickActive = false; return; }

        hackware$pickActive = true;

        // Save the entity's current position and rotation state
        hackware$savedX = entity.getX();
        hackware$savedY = entity.getY();
        hackware$savedZ = entity.getZ();
        hackware$savedXo = entity.xo;
        hackware$savedYo = entity.yo;
        hackware$savedZo = entity.zo;
        hackware$savedXOld = entity.xOld;
        hackware$savedYOld = entity.yOld;
        hackware$savedZOld = entity.zOld;
        hackware$savedYRot = entity.getYRot();
        hackware$savedXRot = entity.getXRot();
        hackware$savedYRotO = entity.yRotO;
        hackware$savedXRotO = entity.xRotO;

        // Move the entity to the freecam camera position.
        // getEyePosition adds eyeHeight, so subtract it from camY.
        double eyeY = freecam.getCamY() - (double) entity.getEyeHeight();
        entity.setPos(freecam.getCamX(), eyeY, freecam.getCamZ());
        entity.xo = freecam.getCamX();
        entity.yo = eyeY;
        entity.zo = freecam.getCamZ();
        entity.xOld = freecam.getCamX();
        entity.yOld = eyeY;
        entity.zOld = freecam.getCamZ();

        entity.setYRot(freecam.getCamYaw());
        entity.setXRot(freecam.getCamPitch());
        entity.yRotO = freecam.getCamYaw();
        entity.xRotO = freecam.getCamPitch();
    }

    @Inject(method = "pick", at = @At("TAIL"))
    private void hackware$afterPick(float partialTick, CallbackInfo ci) {
        if (!hackware$pickActive) return;
        Entity entity = Minecraft.getInstance().getCameraEntity();
        if (entity == null) return;

        // Restore the entity's original position and rotation
        entity.setPos(hackware$savedX, hackware$savedY, hackware$savedZ);
        entity.xo = hackware$savedXo;
        entity.yo = hackware$savedYo;
        entity.zo = hackware$savedZo;
        entity.xOld = hackware$savedXOld;
        entity.yOld = hackware$savedYOld;
        entity.zOld = hackware$savedZOld;
        entity.setYRot(hackware$savedYRot);
        entity.setXRot(hackware$savedXRot);
        entity.yRotO = hackware$savedYRotO;
        entity.xRotO = hackware$savedXRotO;
    }

    // Inject BEFORE the 2nd setProjectionMatrix call, which switches from the
    // world projection (correct FOV + bobHurt/bobView) to the hand projection.
    // At this point: world projection is still active, ModelViewStack = identity,
    // and the camera is valid.  Injecting at TAIL would use the hand projection,
    // causing scale/perspective distortion on our 3D overlays.
    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;setProjectionMatrix(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lcom/mojang/blaze3d/ProjectionType;)V",
            ordinal = 1))
    private void hackware$onRender3D(DeltaTracker deltaTracker, CallbackInfo ci) {
        hackware$postRender3DEvent(deltaTracker);
    }

    // Composite ESP overlay + hand shader AFTER hand rendering returns.
    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderItemInHand(FZLorg/joml/Matrix4f;)V",
            shift = At.Shift.AFTER))
    private void hackware$afterHandRendering(DeltaTracker deltaTracker, CallbackInfo ci) {
        BlockOutlineShader.get().compositeDeferred();
        EntityShader.get().compositeDeferred();
        HandShader.get().compositeDeferred();
        WireframeBloom.get().compositeDeferred();
        hackware$postRender3DLateEvent();
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void hackware$onRenderLevelHead(DeltaTracker deltaTracker, CallbackInfo ci) {
        hackware$render3DPostedThisLevelPass = false;
    }

    @Inject(method = "renderLevel", at = @At("TAIL"))
    private void hackware$onRender3DFallback(DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!hackware$render3DPostedThisLevelPass) {
            hackware$postRender3DEvent(deltaTracker);
        }
    }

    /**
     * Computes the combined bobHurt + bobView transform that vanilla applies
     * to the projection matrix each frame.  The result is stored in
     * {@link RenderUtils#bobMatrix} so that {@code worldToScreen} and the
     * StorageESP shader can account for view bobbing.
     */
    @Unique
    private void hackware$computeBobMatrix(float partialTick) {
        RenderUtils.bobMatrix.identity();

        Entity cameraEntity = minecraft.getCameraEntity();
        if (cameraEntity == null) return;

        PoseStack bobStack = new PoseStack();

        // ─── bobHurt (suppressed by NoRender.noHurtCam or Freecam) ───
        boolean suppressHurt = false;
        NoRender nr = NoRender.get();
        if (nr != null && nr.noHurtCam()) suppressHurt = true;
        Freecam freecam = Freecam.get();
        if (freecam != null && freecam.isActive()) suppressHurt = true;

        if (!suppressHurt && cameraEntity instanceof LivingEntity living) {
            float hurtTime = (float) living.hurtTime - partialTick;
            if (living.isDeadOrDying()) {
                float deathTime = Math.min((float) living.deathTime + partialTick, 20.0f);
                bobStack.mulPose(Axis.ZP.rotationDegrees(
                        40.0f - 8000.0f / (deathTime + 200.0f)));
            }
            if (hurtTime >= 0.0f) {
                hurtTime /= (float) living.hurtDuration;
                hurtTime = Mth.sin(
                        (double) (hurtTime * hurtTime * hurtTime * hurtTime * (float) Math.PI));
                float hurtDir = living.getHurtDir();
                bobStack.mulPose(Axis.YP.rotationDegrees(-hurtDir));
                float tilt = (float) ((double) (-hurtTime) * 14.0
                        * (Double) minecraft.options.damageTiltStrength().get());
                bobStack.mulPose(Axis.ZP.rotationDegrees(tilt));
                bobStack.mulPose(Axis.YP.rotationDegrees(hurtDir));
            }
        }

        // ─── bobView (suppressed by Freecam or when option is off) ───
        boolean suppressBob = false;
        Freecam fc = Freecam.get();
        if (fc != null && fc.isActive()) suppressBob = true;
        if (!(Boolean) minecraft.options.bobView().get()) suppressBob = true;

        if (!suppressBob && cameraEntity instanceof AbstractClientPlayer player) {
            var avatarState = player.avatarState();
            float walkDist = avatarState.getBackwardsInterpolatedWalkDistance(partialTick);
            float bob = avatarState.getInterpolatedBob(partialTick);

            bobStack.translate(
                    Mth.sin((double) (walkDist * (float) Math.PI)) * bob * 0.5f,
                    -Math.abs(Mth.cos((double) (walkDist * (float) Math.PI)) * bob),
                    0.0f);
            bobStack.mulPose(Axis.ZP.rotationDegrees(
                    Mth.sin((double) (walkDist * (float) Math.PI)) * bob * 3.0f));
            bobStack.mulPose(Axis.XP.rotationDegrees(
                    Math.abs(Mth.cos((double) (walkDist * (float) Math.PI - 0.2f)) * bob) * 5.0f));
        }

        RenderUtils.bobMatrix.set(bobStack.last().pose());
    }

    @Unique
    private void hackware$postRender3DEvent(DeltaTracker deltaTracker) {
        // Let the throttle system track frame timing, detect loading→play
        // transitions, and reset the per-frame draw budget.
        RenderUtils.beginFrame();

        // Always update FOV so worldToScreen stays accurate even when
        // draws are suppressed.
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        RenderUtils.lastFov = getFov(mainCamera, partialTick, true);

        // Compute the view-bob transform so worldToScreen, shader
        // post-processing, and 3D vertex rendering all match the
        // bobbed world projection.
        hackware$computeBobMatrix(mainCamera.getPartialTickTime());

        if (RenderUtils.isGizmosSuppressed()) return;

        // Build the view PoseStack with bob baked in:  activePose = bob * camRotConj.
        // This ensures ALL 3D overlays (hitbox ESP, wireframe ESP, break indicators,
        // tracers, etc.) correctly track the view-bobbed world without relying on
        // the GPU projection matrix still carrying bob.
        org.joml.Quaternionf invRot = mainCamera.rotation().conjugate(new org.joml.Quaternionf());
        Matrix4f camRotConj = new Matrix4f().rotation(invRot);

        PoseStack poseStack = new PoseStack();
        poseStack.mulPose(invRot);  // sets pose AND normal to camRotConj
        // Pre-multiply the 4×4 pose by bobMatrix.  The normal matrix stays as
        // camRotConj which is close enough — bob rotations are < 5°.
        poseStack.last().pose().set(new Matrix4f(RenderUtils.bobMatrix).mul(camRotConj));

        // Override the GPU projection with an unbobbed perspective matrix.
        // Bob is now handled by activePose above; this prevents double-bob.
        RenderSystem.setProjectionMatrix(
                levelProjectionMatrixBuffer.getBuffer(getProjectionMatrix(RenderUtils.lastFov)),
                ProjectionType.PERSPECTIVE);

        // Build a frustum for culling (unbobbed — bob doesn't affect culling).
        // Use the max of actual FOV and settings FOV (same as vanilla's
        // getProjectionMatrixForCulling) to avoid popping at screen edges.
        float cullingFov = Math.max(
            RenderUtils.lastFov,
            minecraft.options.fov().get().intValue()
        );
        Matrix4f projMatrix = getProjectionMatrix(cullingFov);
        Frustum frameFrustum = new Frustum(camRotConj, projMatrix);

        // Store view-projection for shader post-process use (actual rendering FOV, not culling FOV).
        // Include the bob transform so StorageESP outlines track the bobbed world.
        new Matrix4f(getProjectionMatrix(RenderUtils.lastFov))
                .mul(RenderUtils.bobMatrix)
                .mul(camRotConj, RenderUtils.viewProjMatrix);
        frameFrustum.prepare(mainCamera.position().x, mainCamera.position().y, mainCamera.position().z);

        var bufferSource = minecraft.renderBuffers().bufferSource();
        RenderUtils.beginRender(bufferSource, poseStack, mainCamera, frameFrustum);
        try {
            EventBus.get().post(new Render3DEvent(poseStack, partialTick, mainCamera));
            hackware$render3DPostedThisLevelPass = true;
            BlockOutlineShader.get().finishFrame();
        } finally {
            RenderUtils.endRender();
        }

        // Stash state for the late render pass (after shader ESP compositing).
        hackware$latePoseStack = poseStack;
        hackware$latePartialTick = partialTick;
        hackware$lateFrustum = frameFrustum;
    }

    /**
     * Fires {@link Render3DLateEvent} after shader ESP compositing and hand
     * rendering, giving overlays like Tracers a chance to render on top.
     */
    @Unique
    private void hackware$postRender3DLateEvent() {
        if (hackware$latePoseStack == null) return;
        if (RenderUtils.isGizmosSuppressed()) {
            hackware$latePoseStack = null;
            return;
        }

        // Restore the unbobbed projection so line rendering matches the
        // same coordinate system used during Render3DEvent.
        RenderSystem.setProjectionMatrix(
                levelProjectionMatrixBuffer.getBuffer(getProjectionMatrix(RenderUtils.lastFov)),
                ProjectionType.PERSPECTIVE);

        var bufferSource = minecraft.renderBuffers().bufferSource();
        RenderUtils.beginRender(bufferSource, hackware$latePoseStack, mainCamera, hackware$lateFrustum);
        try {
            EventBus.get().post(new Render3DLateEvent(
                    hackware$latePoseStack, hackware$latePartialTick, mainCamera));
        } finally {
            RenderUtils.endRender();
        }
        hackware$latePoseStack = null;
    }

    /**
     * Register our custom banner PiP renderer into GuiRenderer's immutable
     * renderer map after vanilla has built it.
     */
    @Inject(method = "<init>", at = @At("TAIL"))
    private void hackware$registerBannerPipRenderer(
            Minecraft minecraft, ItemInHandRenderer iih,
            RenderBuffers renderBuffers, BlockRenderDispatcher brd,
            CallbackInfo ci
    ) {
        MaterialSet materials = minecraft.getAtlasManager();
        HackwareBannerRenderer renderer = new HackwareBannerRenderer(
                renderBuffers.bufferSource(), materials);

        GuiRendererAccessor accessor = (GuiRendererAccessor) this.guiRenderer;
        Map<Class<? extends PictureInPictureRenderState>, PictureInPictureRenderer<?>> oldMap =
                accessor.hackware$getPictureInPictureRenderers();

        ImmutableMap.Builder<Class<? extends PictureInPictureRenderState>, PictureInPictureRenderer<?>> builder =
                ImmutableMap.builder();
        builder.putAll(oldMap);
        builder.put(renderer.getRenderStateClass(), renderer);
        accessor.hackware$setPictureInPictureRenderers(builder.buildOrThrow());
    }

    // ─── NoRender / Freecam bob suppression ──────────────────────

    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void hackware$noHurtCam(PoseStack poseStack, float partialTick, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noHurtCam()) ci.cancel();

        // Suppress hurt bob while Freecam is active — the PoseStack tilt
        // would otherwise be applied on top of the overridden camera position.
        Freecam freecam = Freecam.get();
        if (freecam != null && freecam.isActive()) ci.cancel();
    }

    @Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
    private void hackware$noViewBob(PoseStack poseStack, float partialTick, CallbackInfo ci) {
        // Suppress walk-bob while Freecam is active — residual bob values
        // from the player's walk state cause a visible camera twitch on the
        // frame Freecam is enabled.
        Freecam freecam = Freecam.get();
        if (freecam != null && freecam.isActive()) ci.cancel();
    }

    // ─── Hand shader FBO capture (non-Iris) + Freecam hand hiding ───

    @Unique private static boolean hackware$handCaptureInProgress;

    @Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
    private void hackware$onRenderItemInHand(float partialTick, boolean renderBlockOutline,
                                              Matrix4f projection, CallbackInfo ci) {
        // Recursion guard: skip on the FBO capture re-invocation
        if (hackware$handCaptureInProgress) return;

        // Freecam hand hiding
        Freecam freecam = Freecam.get();
        if (freecam != null && freecam.shouldHideHands()) {
            ci.cancel();
            return;
        }

        // FBO capture path — only when Iris shaders are NOT active.
        // When Iris is active, ItemInHandRendererMixin handles capture instead.
        if (me.hackware.api.util.IrisCompat.areShadersActive()) return;

        Shaders module = Shaders.get();
        if (module == null || !module.isEnabled() || !module.isHandShadersEnabled()) return;

        HandShader hs = HandShader.get();
        hs.ensureInitialized();
        if (!hs.isReady()) return;

        hs.beginFrame();
        hs.bindFbo();

        hackware$handCaptureInProgress = true;
        try {
            ((GameRenderer) (Object) this).renderItemInHand(partialTick, renderBlockOutline, projection);
        } finally {
            hackware$handCaptureInProgress = false;
            hs.unbindFbo();
        }

        // Schedule deferred composite with current settings
        int colorRGB = module.getHandColor();
        boolean fillEnabled    = module.isHandFillEnabled();
        boolean outlineEnabled = module.isHandOutlineEnabled();
        float fillOpacity    = fillEnabled    ? module.getHandFillAlpha() / 255.0f : 0.0f;
        float outlineWidth   = outlineEnabled ? (float) module.getHandOutlineWidth() : 0.0f;
        float outlineOpacity = outlineEnabled ? 1.0f : 0.0f;
        int modeOrdinal      = module.getMode();

        hs.requestComposite(outlineWidth, fillOpacity, outlineOpacity,
                fillEnabled, outlineEnabled, modeOrdinal,
                module.getContrast(), module.getScale(), module.getTimeScale(),
            colorRGB,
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
    }

    // ─── Zoom FOV override ──────────────────────────────────────

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void hackware$zoomFov(Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Float> cir) {
        Zoom zoom = Zoom.get();
        if (zoom != null && zoom.isActive()) {
            cir.setReturnValue(zoom.getZoomFov(cir.getReturnValue(), partialTick));
        }
    }
}
