package me.hackware.client.mixin;

import me.hackware.client.HackwareClient;
import me.hackware.api.util.IForceNearestItem;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.BlitRenderState;
import net.minecraft.client.gui.render.state.GuiItemRenderState;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.renderer.CachedOrthoProjectionMatrixBuffer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix3x2f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;

/**
 * MC 1.21.11 renders GUI items into an atlas, then blits them with
 * {@link FilterMode#NEAREST}. This mixin adds:
 * <ul>
 *   <li>LINEAR filtering for scaled items (thumbnails, HUD)</li>
 *   <li>Pack-resolution-aware atlas cell sizing</li>
 *   <li>A separate high-resolution atlas for nametag items so they remain
 *       crisp at any zoom level (the {@code forceDirectRender} path)</li>
 * </ul>
 */
@Mixin(GuiRenderer.class)
public class GuiRendererMixin {

    @Shadow private int cachedGuiScale;
    @Shadow @Final GuiRenderState renderState;
    @Shadow @Final private MultiBufferSource.BufferSource bufferSource;
    @Shadow @Final private SubmitNodeCollector submitNodeCollector;
    @Shadow @Final private FeatureRenderDispatcher featureRenderDispatcher;
    @Shadow @Final private CachedOrthoProjectionMatrixBuffer itemsProjectionMatrixBuffer;
    @Shadow private GpuTextureView itemsAtlasView;
    @Shadow private GpuTextureView itemsAtlasDepthView;
    @Shadow private GpuTexture itemsAtlas;

    /* ── existing per-blit state ── */

    @Unique private int hackware$cachedPackRes = -1;
    @Unique private boolean hackware$scaledItem = false;
    @Unique private boolean hackware$forceNearest = false;

    /* ── hi-res atlas for nametag items ── */

    @Unique private GpuTexture hackware$hiResAtlas;
    @Unique private GpuTextureView hackware$hiResAtlasView;
    @Unique private GpuTexture hackware$hiResAtlasDepth;
    @Unique private GpuTextureView hackware$hiResAtlasDepthView;
    @Unique private CachedOrthoProjectionMatrixBuffer hackware$hiResProjBuffer;
    @Unique private int hackware$hiResAtlasSize;
    @Unique private int hackware$hiResAllocX;
    @Unique private int hackware$hiResAllocY;
    @Unique private Map<Object, int[]> hackware$hiResCells;

    @Unique
    private Map<Object, int[]> hackware$hiResCells() {
        if (hackware$hiResCells == null) hackware$hiResCells = new HashMap<>();
        return hackware$hiResCells;
    }

    /* ================================================================== */
    /* Linear / Nearest filtering for normal atlas blits                   */
    /* ================================================================== */

    @Inject(method = "submitBlitFromItemAtlas", at = @At("HEAD"), cancellable = true)
    private void hackware$detectAndRedirectBlit(GuiItemRenderState state, float f, float g, int cellSize, int atlasSize, CallbackInfo ci) {
        Matrix3x2f pose = state.pose();
        hackware$scaledItem = Math.abs(pose.m00 - 1.0f) > 0.001f
            || Math.abs(pose.m11 - 1.0f) > 0.001f;
        hackware$forceNearest = ((IForceNearestItem) (Object) state).hackware$isForceNearest();

        /* ── Hi-res redirect for nametag items ── */
        if (((IForceNearestItem) (Object) state).hackware$isForceDirectRender()) {
            ci.cancel();
            hackware$blitFromHiResAtlas(state, cellSize, atlasSize);
        }
    }

    @ModifyArg(
        method = "submitBlitFromItemAtlas",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/SamplerCache;getRepeat(Lcom/mojang/blaze3d/textures/FilterMode;)Lcom/mojang/blaze3d/textures/GpuSampler;"
        ),
        index = 0
    )
    private FilterMode hackware$useLinearForScaledItems(FilterMode original) {
        if (hackware$forceNearest) return FilterMode.NEAREST;
        return hackware$scaledItem ? FilterMode.LINEAR : original;
    }

    /* ================================================================== */
    /* Pack-resolution-aware atlas cell sizing                             */
    /* ================================================================== */

    @Inject(method = "prepareItemElements", at = @At("HEAD"))
    private void hackware$onPrepareItemElements(CallbackInfo ci) {
        /* invalidate main atlas when pack resolution changes */
        int res = hackware$detectPackResolution();
        if (hackware$cachedPackRes > 0 && res != hackware$cachedPackRes) {
            this.cachedGuiScale = -1;
        }
        hackware$cachedPackRes = res;

        /* reset hi-res atlas allocation for this frame */
        hackware$hiResAllocX = 0;
        hackware$hiResAllocY = 0;
        hackware$hiResCells().clear();
    }

    @ModifyConstant(method = "prepareItemElements", constant = @Constant(intValue = 16))
    private int hackware$scaleAtlasCellToPackResolution(int original) {
        int base = hackware$cachedPackRes > 0 ? hackware$cachedPackRes : original;
        return base * 2;
    }

    /* ================================================================== */
    /* Hi-res atlas: render item cell + submit blit                        */
    /* ================================================================== */

    @Unique
    private void hackware$blitFromHiResAtlas(GuiItemRenderState state, int cellSize, int atlasSize) {
        int hiResCellSize = cellSize * 4;

        /* --- look up or allocate a hi-res cell for this model --- */
        TrackingItemStackRenderState itemRenderState = state.itemStackRenderState();
        Object modelId = itemRenderState.getModelIdentity();
        int[] cell = hackware$hiResCells().get(modelId);

        if (cell == null || itemRenderState.isAnimated()) {
            /* ensure texture exists */
            int neededSize = hackware$calculateHiResAtlasSize(hiResCellSize);
            hackware$ensureHiResAtlas(neededSize);

            /* advance allocator */
            if (hackware$hiResAllocX + hiResCellSize > hackware$hiResAtlasSize) {
                hackware$hiResAllocX = 0;
                hackware$hiResAllocY += hiResCellSize;
            }
            if (hackware$hiResAllocY + hiResCellSize > hackware$hiResAtlasSize) {
                /* atlas full – fall back to normal-res blit */
                hackware$submitOriginalBlit(state, cellSize, atlasSize);
                return;
            }

            int cx = hackware$hiResAllocX;
            int cy = hackware$hiResAllocY;
            hackware$hiResAllocX += hiResCellSize;

            /* render item into the hi-res cell */
            hackware$renderItemToHiResCell(itemRenderState, cx, cy, hiResCellSize, atlasSize);

            cell = new int[]{cx, cy};
            hackware$hiResCells().put(modelId, cell);
        }

        /* --- submit blit from hi-res atlas --- */
        int sz = hackware$hiResAtlasSize;
        float u0 = (float) cell[0] / sz;
        float v0 = (float) (sz - cell[1]) / sz;
        float u1 = u0 + (float) hiResCellSize / sz;
        float v1 = v0 - (float) hiResCellSize / sz;

        this.renderState.submitBlitToCurrentLayer(new BlitRenderState(
            RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
            TextureSetup.singleTexture(
                hackware$hiResAtlasView,
                RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR)
            ),
            state.pose(),
            state.x(), state.y(),
            state.x() + 16, state.y() + 16,
            u0, u1, v0, v1,
            -1,
            state.scissorArea(),
            null
        ));
    }

    @Unique
    private void hackware$renderItemToHiResCell(
        TrackingItemStackRenderState itemRenderState,
        int cx, int cy, int hiResCellSize, int origAtlasSize
    ) {
        int sz = hackware$hiResAtlasSize;

        /* save atlas render state */
        GpuTextureView savedColor = RenderSystem.outputColorTextureOverride;
        GpuTextureView savedDepth = RenderSystem.outputDepthTextureOverride;

        /* switch to hi-res atlas */
        RenderSystem.outputColorTextureOverride = hackware$hiResAtlasView;
        RenderSystem.outputDepthTextureOverride = hackware$hiResAtlasDepthView;
        RenderSystem.setProjectionMatrix(
            hackware$hiResProjBuffer.getBuffer(sz, sz), ProjectionType.ORTHOGRAPHIC
        );

        /* clear just this cell */
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
            hackware$hiResAtlas, 0, hackware$hiResAtlasDepth, 1.0,
            cx, sz - cy - hiResCellSize, hiResCellSize, hiResCellSize
        );

        /* render the item model */
        PoseStack poseStack = new PoseStack();
        poseStack.pushPose();
        poseStack.translate(cx + hiResCellSize / 2.0f, cy + hiResCellSize / 2.0f, 0.0f);
        poseStack.scale(hiResCellSize, -hiResCellSize, hiResCellSize);

        boolean flat = !itemRenderState.usesBlockLight();
        Minecraft.getInstance().gameRenderer.getLighting().setupFor(
            flat ? Lighting.Entry.ITEMS_FLAT : Lighting.Entry.ITEMS_3D
        );

        RenderSystem.enableScissorForRenderTypeDraws(
            cx, sz - cy - hiResCellSize, hiResCellSize, hiResCellSize
        );
        itemRenderState.submit(poseStack, this.submitNodeCollector, 15728880, OverlayTexture.NO_OVERLAY, 0);
        this.featureRenderDispatcher.renderAllFeatures();
        this.bufferSource.endBatch();
        RenderSystem.disableScissorForRenderTypeDraws();
        poseStack.popPose();

        /* restore atlas render state */
        RenderSystem.outputColorTextureOverride = savedColor;
        RenderSystem.outputDepthTextureOverride = savedDepth;
        RenderSystem.setProjectionMatrix(
            this.itemsProjectionMatrixBuffer.getBuffer(origAtlasSize, origAtlasSize),
            ProjectionType.ORTHOGRAPHIC
        );
        /* restore 3D lighting (default for the atlas loop) */
        Minecraft.getInstance().gameRenderer.getLighting().setupFor(Lighting.Entry.ITEMS_3D);
    }

    /* ================================================================== */
    /* Hi-res atlas lifecycle                                              */
    /* ================================================================== */

    @Unique
    private int hackware$calculateHiResAtlasSize(int hiResCellSize) {
        /* size the atlas to hold ~64 cells, power-of-two, clamped */
        int side = Mth.smallestEncompassingPowerOfTwo(hiResCellSize * 8);
        return Math.clamp(side, 512, RenderSystem.getDevice().getMaxTextureSize());
    }

    @Unique
    private void hackware$ensureHiResAtlas(int size) {
        if (hackware$hiResAtlas != null && hackware$hiResAtlas.getWidth(0) >= size) return;

        hackware$closeHiResAtlas();

        GpuDevice dev = RenderSystem.getDevice();
        hackware$hiResAtlas = dev.createTexture(
            "Hackware hi-res item atlas", 12, TextureFormat.RGBA8, size, size, 1, 1
        );
        hackware$hiResAtlasView = dev.createTextureView(hackware$hiResAtlas);
        hackware$hiResAtlasDepth = dev.createTexture(
            "Hackware hi-res item atlas depth", 8, TextureFormat.DEPTH32, size, size, 1, 1
        );
        hackware$hiResAtlasDepthView = dev.createTextureView(hackware$hiResAtlasDepth);
        hackware$hiResAtlasSize = size;

        if (hackware$hiResProjBuffer == null) {
            hackware$hiResProjBuffer = new CachedOrthoProjectionMatrixBuffer(
                "hackware-hires-items", -1000.0f, 1000.0f, true
            );
        }

        dev.createCommandEncoder().clearColorAndDepthTextures(
            hackware$hiResAtlas, 0, hackware$hiResAtlasDepth, 1.0
        );
    }

    @Unique
    private void hackware$closeHiResAtlas() {
        if (hackware$hiResAtlasView != null) { hackware$hiResAtlasView.close(); hackware$hiResAtlasView = null; }
        if (hackware$hiResAtlas != null) { hackware$hiResAtlas.close(); hackware$hiResAtlas = null; }
        if (hackware$hiResAtlasDepthView != null) { hackware$hiResAtlasDepthView.close(); hackware$hiResAtlasDepthView = null; }
        if (hackware$hiResAtlasDepth != null) { hackware$hiResAtlasDepth.close(); hackware$hiResAtlasDepth = null; }
    }

    @Unique
    private void hackware$submitOriginalBlit(GuiItemRenderState state, int cellSize, int atlasSize) {
        /* recompute UVs from the normal atlas – the item was already rendered there */
        state.itemStackRenderState();
        /* We don't have the cached UV here, so look it up from the atlas texture coords.
           Since the item WAS rendered to the normal atlas before this method was called,
           we can blit it from whatever position the main atlas placed it. However, in the
           cached path (no renderItemToAtlas call this frame), we don't have the UV at all.
           Safest fallback: just submit a transparent/empty blit or skip. */
        /* Do nothing – item will simply not render on this frame (atlas-full edge case). */
    }

    /* ================================================================== */
    /* Utility                                                             */
    /* ================================================================== */

    @Unique
    private static int hackware$detectPackResolution() {
        try {
            TextureAtlas atlas = (TextureAtlas) Minecraft.getInstance()
                    .getTextureManager()
                    .getTexture(TextureAtlas.LOCATION_BLOCKS);
            TextureAtlasSprite sprite = atlas.getSprite(
                    Identifier.withDefaultNamespace("block/stone"));
            int w = sprite.contents().width();
            if (w > 0) return w;
        } catch (Exception e) { HackwareClient.LOGGER.debug("Pack resolution detection failed", e); }
        return 16;
    }

    /* ================================================================== */
    /* Pipeline text-batch flush                                           */
    /* ================================================================== */

    @Inject(method = "draw(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V", at = @At("RETURN"))
    private void hackware$flushBatchedText(com.mojang.blaze3d.buffers.GpuBufferSlice slice, CallbackInfo ci) {
        me.hackware.api.util.BatchedText.flush();
    }
}
