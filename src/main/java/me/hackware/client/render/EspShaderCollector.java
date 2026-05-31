package me.hackware.client.render;

import me.hackware.client.HackwareClient;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.item.ItemDisplayContext;

import java.util.List;

/**
 * Custom geometry collector for ESP shader mode.
 * <p>
 * Extends {@link SubmitNodeStorage} and overrides the geometry submission
 * methods so that, instead of storing records for later deferred rendering,
 * each model/part/item is rendered <em>immediately</em> through an
 * {@link OutlineBufferSource}. This produces flat-colour silhouettes that
 * preserve texture-alpha information (armour cutouts, item shapes, etc.)
 * because the outline render-type's fragment shader samples the entity
 * texture for alpha testing.
 * <p>
 * Feature renderers call {@code collector.order(N).submitXxx(...)}, where
 * {@code order(N)} normally returns a {@link SubmitNodeCollection}.
 * We override {@link #order(int)} to return a proxy that redirects all
 * geometry-bearing calls back to our rendering logic, ensuring that
 * <em>all</em> entity feature layers (armor, elytra, held items, etc.)
 * are captured.
 */
public class EspShaderCollector extends SubmitNodeStorage {

    private final OutlineBufferSource outlineBufferSource;
    private int color;
    private final SubmitNodeCollection proxy;

    public EspShaderCollector(OutlineBufferSource outlineBufferSource) {
        this.outlineBufferSource = outlineBufferSource;
        this.proxy = new ProxyCollection(this);
    }

    /** Set the ARGB silhouette colour for all subsequent geometry. */
    public void setColor(int color) {
        this.color = color;
    }

    /** Flush all buffered outline geometry to the currently-bound FBO. */
    public void flush() {
        outlineBufferSource.endOutlineBatch();
    }

    // ═══════════════════════════════════════════════════════════
    //  Redirect every order to our proxy so feature renderers
    //  (armor, items, elytra, etc.) go through our rendering.
    // ═══════════════════════════════════════════════════════════

    @Override
    public SubmitNodeCollection order(int order) {
        return proxy;
    }

    // ═══════════════════════════════════════════════════════════
    //  Model geometry (base body + feature-layer models)
    // ═══════════════════════════════════════════════════════════

    @Override
    public <S> void submitModel(Model<? super S> model, S state,
                                PoseStack poseStack, RenderType renderType,
                                int light, int overlay, int tintColor,
                                TextureAtlasSprite sprite, int outlineColor,
                                ModelFeatureRenderer.CrumblingOverlay crumbling) {
        try { model.setupAnim(state); } catch (Exception e) { return; }

        VertexConsumer consumer;
        try {
            outlineBufferSource.setColor(color);
            consumer = outlineBufferSource.getBuffer(renderType);
        } catch (IllegalStateException e) {
            // Render type has no outline variant — skip
            return;
        }

        if (sprite != null) {
            consumer = sprite.wrap(consumer);
        }

        try {
            model.root().render(poseStack, consumer, light, overlay, tintColor);
        } catch (Exception e) { HackwareClient.LOGGER.trace("ESP model render failed", e); }
    }

    // ═══════════════════════════════════════════════════════════
    //  Model-part geometry (individual armor pieces, accessories)
    // ═══════════════════════════════════════════════════════════

    @Override
    public void submitModelPart(ModelPart modelPart, PoseStack poseStack,
                                RenderType renderType, int light, int overlay,
                                TextureAtlasSprite sprite, boolean sheeted,
                                boolean hasFoil, int tintedColor,
                                ModelFeatureRenderer.CrumblingOverlay crumbling,
                                int outlineColor) {
        VertexConsumer consumer;
        try {
            outlineBufferSource.setColor(color);
            consumer = outlineBufferSource.getBuffer(renderType);
        } catch (IllegalStateException e) {
            return;
        }

        if (sprite != null) {
            consumer = sprite.wrap(consumer);
        }

        try {
            modelPart.render(poseStack, consumer, light, overlay, tintedColor);
        } catch (Exception e) { HackwareClient.LOGGER.trace("ESP model part render failed", e); }
    }

    // ═══════════════════════════════════════════════════════════
    //  Item geometry (held items, head blocks, etc.)
    // ═══════════════════════════════════════════════════════════

    @Override
    public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext,
                           int light, int overlay, int outlineColor,
                           int[] tintLayers, List<BakedQuad> quads,
                           RenderType renderType,
                           ItemStackRenderState.FoilType foilType) {
        VertexConsumer consumer;
        try {
            outlineBufferSource.setColor(color);
            consumer = outlineBufferSource.getBuffer(renderType);
        } catch (IllegalStateException e) {
            // Render type has no outline variant — skip item
            return;
        }

        PoseStack.Pose pose = poseStack.last();
        for (BakedQuad quad : quads) {
            // putBulkData pushes position (transformed by pose), UV, color,
            // light, and overlay for all 4 vertices of the quad.
            // EntityOutlineGenerator keeps position + UV, replaces color with
            // the flat outline colour, and discards light/overlay/normal.
            consumer.putBulkData(pose, quad, 1f, 1f, 1f, 1f, light, overlay);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Proxy SubmitNodeCollection — redirects geometry calls
    //  from order-based dispatch back to our rendering.
    // ═══════════════════════════════════════════════════════════

    private static class ProxyCollection extends SubmitNodeCollection {

        private final EspShaderCollector parent;

        ProxyCollection(EspShaderCollector parent) {
            super(parent);
            this.parent = parent;
        }

        @Override
        public <S> void submitModel(Model<? super S> model, S state,
                                    PoseStack poseStack, RenderType renderType,
                                    int light, int overlay, int tintColor,
                                    TextureAtlasSprite sprite, int outlineColor,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling) {
            parent.submitModel(model, state, poseStack, renderType,
                    light, overlay, tintColor, sprite, outlineColor, crumbling);
        }

        @Override
        public void submitModelPart(ModelPart modelPart, PoseStack poseStack,
                                    RenderType renderType, int light, int overlay,
                                    TextureAtlasSprite sprite, boolean sheeted,
                                    boolean hasFoil, int tintedColor,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling,
                                    int outlineColor) {
            parent.submitModelPart(modelPart, poseStack, renderType,
                    light, overlay, sprite, sheeted, hasFoil, tintedColor,
                    crumbling, outlineColor);
        }

        @Override
        public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext,
                               int light, int overlay, int outlineColor,
                               int[] tintLayers, List<BakedQuad> quads,
                               RenderType renderType,
                               ItemStackRenderState.FoilType foilType) {
            parent.submitItem(poseStack, displayContext, light, overlay,
                    outlineColor, tintLayers, quads, renderType, foilType);
        }
    }
}
