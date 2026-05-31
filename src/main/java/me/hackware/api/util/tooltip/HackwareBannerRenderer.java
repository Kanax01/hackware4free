package me.hackware.api.util.tooltip;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.MaterialSet;
import net.minecraft.client.resources.model.ModelBakery;

/**
 * Custom PiP renderer for {@link HackwareBannerRenderState}.
 * Identical to vanilla {@code GuiBannerResultRenderer} except it
 * renders banners in our custom render-state that supports variable scale.
 */
public class HackwareBannerRenderer extends PictureInPictureRenderer<HackwareBannerRenderState> {

    private final MaterialSet materials;

    public HackwareBannerRenderer(MultiBufferSource.BufferSource bufferSource, MaterialSet materials) {
        super(bufferSource);
        this.materials = materials;
    }

    @Override
    public Class<HackwareBannerRenderState> getRenderStateClass() {
        return HackwareBannerRenderState.class;
    }

    @Override
    protected void renderToTexture(HackwareBannerRenderState state, PoseStack poseStack) {
        Minecraft.getInstance().gameRenderer.getLighting().setupFor(Lighting.Entry.ITEMS_FLAT);
        poseStack.translate(0.0F, 0.25F, 0.0F);

        FeatureRenderDispatcher featureRenderDispatcher =
                Minecraft.getInstance().gameRenderer.getFeatureRenderDispatcher();
        SubmitNodeStorage submitNodeStorage = featureRenderDispatcher.getSubmitNodeStorage();

        BannerRenderer.submitPatterns(
                this.materials,
                poseStack,
                submitNodeStorage,
                15728880,                      // fullbright
                OverlayTexture.NO_OVERLAY,
                state.flag(),
                0.0F,                          // phase (no wind animation)
                ModelBakery.BANNER_BASE,
                true,                          // isBanner (not shield)
                state.baseColor(),
                state.resultBannerPatterns(),
                false,                         // no glint
                null,                          // no crumbling overlay
                0
        );
        featureRenderDispatcher.renderAllFeatures();
    }

    @Override
    protected String getTextureLabel() {
        return "hackware banner";
    }
}
