package me.hackware.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.List;

/**
 * Wraps two {@link SubmitNodeCollector}s ("tee") so that geometry-bearing
 * submissions (model, model-part, item) are forwarded to <em>both</em>
 * collectors simultaneously.
 *
 * <p>This is used by the hand-shader Iris path: the primary collector is
 * MC's normal deferred collector, and the secondary is our
 * {@link EspShaderCollector} that renders outline silhouettes immediately.
 * Because submissions happen at the exact same PoseStack state and within
 * the same GL context, there is no transform desynchronisation between
 * the actual hands and our silhouette.</p>
 *
 * <p>Non-geometry submissions (shadow, nametag, text, flame, leash,
 * block, etc.) are forwarded to the primary only.</p>
 */
public class TeeSubmitCollector implements SubmitNodeCollector {

    private final SubmitNodeCollector primary;
    private final EspShaderCollector secondary;

    public TeeSubmitCollector(SubmitNodeCollector primary, EspShaderCollector secondary) {
        this.primary = primary;
        this.secondary = secondary;
    }

    // ═══════════════════════════════════════════════════════════
    //  order() dispatch — wraps both ordered collectors
    // ═══════════════════════════════════════════════════════════

    @Override
    public OrderedSubmitNodeCollector order(int i) {
        return new TeeOrderedCollector(primary.order(i), secondary.order(i));
    }

    // ═══════════════════════════════════════════════════════════
    //  Geometry (forward to BOTH)
    // ═══════════════════════════════════════════════════════════

    @Override
    public <S> void submitModel(Model<? super S> model, S state,
                                PoseStack poseStack, RenderType renderType,
                                int light, int overlay, int tintColor,
                                TextureAtlasSprite sprite, int outlineColor,
                                ModelFeatureRenderer.CrumblingOverlay crumbling) {
        primary.submitModel(model, state, poseStack, renderType, light, overlay,
                tintColor, sprite, outlineColor, crumbling);
        secondary.submitModel(model, state, poseStack, renderType, light, overlay,
                tintColor, sprite, outlineColor, crumbling);
    }

    @Override
    public void submitModelPart(ModelPart modelPart, PoseStack poseStack,
                                RenderType renderType, int light, int overlay,
                                TextureAtlasSprite sprite, boolean sheeted,
                                boolean hasFoil, int tintedColor,
                                ModelFeatureRenderer.CrumblingOverlay crumbling,
                                int outlineColor) {
        primary.submitModelPart(modelPart, poseStack, renderType, light, overlay,
                sprite, sheeted, hasFoil, tintedColor, crumbling, outlineColor);
        secondary.submitModelPart(modelPart, poseStack, renderType, light, overlay,
                sprite, sheeted, hasFoil, tintedColor, crumbling, outlineColor);
    }

    @Override
    public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext,
                           int light, int overlay, int outlineColor,
                           int[] tintLayers, List<BakedQuad> quads,
                           RenderType renderType,
                           ItemStackRenderState.FoilType foilType) {
        primary.submitItem(poseStack, displayContext, light, overlay, outlineColor,
                tintLayers, quads, renderType, foilType);
        secondary.submitItem(poseStack, displayContext, light, overlay, outlineColor,
                tintLayers, quads, renderType, foilType);
    }

    // ═══════════════════════════════════════════════════════════
    //  Non-geometry (forward to PRIMARY only)
    // ═══════════════════════════════════════════════════════════

    @Override
    public void submitShadow(PoseStack poseStack, float f,
                             List<EntityRenderState.ShadowPiece> pieces) {
        primary.submitShadow(poseStack, f, pieces);
    }

    @Override
    public void submitNameTag(PoseStack poseStack, Vec3 vec, int i,
                              Component component, boolean b, int j,
                              double d, CameraRenderState state) {
        primary.submitNameTag(poseStack, vec, i, component, b, j, d, state);
    }

    @Override
    public void submitText(PoseStack poseStack, float f, float g,
                           FormattedCharSequence text, boolean b,
                           Font.DisplayMode mode, int i, int j, int k, int l) {
        primary.submitText(poseStack, f, g, text, b, mode, i, j, k, l);
    }

    @Override
    public void submitFlame(PoseStack poseStack, EntityRenderState state,
                            Quaternionf quaternion) {
        primary.submitFlame(poseStack, state, quaternion);
    }

    @Override
    public void submitLeash(PoseStack poseStack,
                            EntityRenderState.LeashState state) {
        primary.submitLeash(poseStack, state);
    }

    @Override
    public void submitBlock(PoseStack poseStack, BlockState state,
                            int i, int j, int k) {
        primary.submitBlock(poseStack, state, i, j, k);
    }

    @Override
    public void submitMovingBlock(PoseStack poseStack,
                                  MovingBlockRenderState state) {
        primary.submitMovingBlock(poseStack, state);
    }

    @Override
    public void submitBlockModel(PoseStack poseStack, RenderType renderType,
                                 BlockStateModel model, float f, float g,
                                 float h, int i, int j, int k) {
        primary.submitBlockModel(poseStack, renderType, model, f, g, h, i, j, k);
    }

    @Override
    public void submitCustomGeometry(PoseStack poseStack, RenderType renderType,
                                     SubmitNodeCollector.CustomGeometryRenderer renderer) {
        primary.submitCustomGeometry(poseStack, renderType, renderer);
    }

    @Override
    public void submitParticleGroup(SubmitNodeCollector.ParticleGroupRenderer renderer) {
        primary.submitParticleGroup(renderer);
    }

    // ═══════════════════════════════════════════════════════════
    //  Inner class — wraps order(N) results
    // ═══════════════════════════════════════════════════════════

    private static class TeeOrderedCollector implements OrderedSubmitNodeCollector {

        private final OrderedSubmitNodeCollector primary;
        private final OrderedSubmitNodeCollector secondary;

        TeeOrderedCollector(OrderedSubmitNodeCollector primary,
                            OrderedSubmitNodeCollector secondary) {
            this.primary = primary;
            this.secondary = secondary;
        }

        // Geometry: forward to BOTH

        @Override
        public <S> void submitModel(Model<? super S> model, S state,
                                    PoseStack poseStack, RenderType renderType,
                                    int light, int overlay, int tintColor,
                                    TextureAtlasSprite sprite, int outlineColor,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling) {
            primary.submitModel(model, state, poseStack, renderType, light, overlay,
                    tintColor, sprite, outlineColor, crumbling);
            secondary.submitModel(model, state, poseStack, renderType, light, overlay,
                    tintColor, sprite, outlineColor, crumbling);
        }

        @Override
        public void submitModelPart(ModelPart modelPart, PoseStack poseStack,
                                    RenderType renderType, int light, int overlay,
                                    TextureAtlasSprite sprite, boolean sheeted,
                                    boolean hasFoil, int tintedColor,
                                    ModelFeatureRenderer.CrumblingOverlay crumbling,
                                    int outlineColor) {
            primary.submitModelPart(modelPart, poseStack, renderType, light, overlay,
                    sprite, sheeted, hasFoil, tintedColor, crumbling, outlineColor);
            secondary.submitModelPart(modelPart, poseStack, renderType, light, overlay,
                    sprite, sheeted, hasFoil, tintedColor, crumbling, outlineColor);
        }

        @Override
        public void submitItem(PoseStack poseStack, ItemDisplayContext displayContext,
                               int light, int overlay, int outlineColor,
                               int[] tintLayers, List<BakedQuad> quads,
                               RenderType renderType,
                               ItemStackRenderState.FoilType foilType) {
            primary.submitItem(poseStack, displayContext, light, overlay, outlineColor,
                    tintLayers, quads, renderType, foilType);
            secondary.submitItem(poseStack, displayContext, light, overlay, outlineColor,
                    tintLayers, quads, renderType, foilType);
        }

        // Non-geometry: primary only

        @Override
        public void submitShadow(PoseStack poseStack, float f,
                                 List<EntityRenderState.ShadowPiece> pieces) {
            primary.submitShadow(poseStack, f, pieces);
        }

        @Override
        public void submitNameTag(PoseStack poseStack, Vec3 vec, int i,
                                  Component component, boolean b, int j,
                                  double d, CameraRenderState state) {
            primary.submitNameTag(poseStack, vec, i, component, b, j, d, state);
        }

        @Override
        public void submitText(PoseStack poseStack, float f, float g,
                               FormattedCharSequence text, boolean b,
                               Font.DisplayMode mode, int i, int j, int k, int l) {
            primary.submitText(poseStack, f, g, text, b, mode, i, j, k, l);
        }

        @Override
        public void submitFlame(PoseStack poseStack, EntityRenderState state,
                                Quaternionf quaternion) {
            primary.submitFlame(poseStack, state, quaternion);
        }

        @Override
        public void submitLeash(PoseStack poseStack,
                                EntityRenderState.LeashState state) {
            primary.submitLeash(poseStack, state);
        }

        @Override
        public void submitBlock(PoseStack poseStack, BlockState state,
                                int i, int j, int k) {
            primary.submitBlock(poseStack, state, i, j, k);
        }

        @Override
        public void submitMovingBlock(PoseStack poseStack,
                                      MovingBlockRenderState state) {
            primary.submitMovingBlock(poseStack, state);
        }

        @Override
        public void submitBlockModel(PoseStack poseStack, RenderType renderType,
                                     BlockStateModel model, float f, float g,
                                     float h, int i, int j, int k) {
            primary.submitBlockModel(poseStack, renderType, model, f, g, h, i, j, k);
        }

        @Override
        public void submitCustomGeometry(PoseStack poseStack, RenderType renderType,
                                         SubmitNodeCollector.CustomGeometryRenderer renderer) {
            primary.submitCustomGeometry(poseStack, renderType, renderer);
        }

        @Override
        public void submitParticleGroup(SubmitNodeCollector.ParticleGroupRenderer renderer) {
            primary.submitParticleGroup(renderer);
        }
    }
}
