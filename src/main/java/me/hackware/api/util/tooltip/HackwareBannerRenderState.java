package me.hackware.api.util.tooltip;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.state.pip.PictureInPictureRenderState;
import net.minecraft.client.model.object.banner.BannerFlagModel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import org.jspecify.annotations.Nullable;

/**
 * Custom PiP render state for banners with a configurable scale.
 * Vanilla's {@code GuiBannerResultRenderState} hardcodes {@code scale()} to
 * {@code 16.0F}. This record lets the tooltip system pick any scale.
 */
public record HackwareBannerRenderState(
    BannerFlagModel flag,
    DyeColor baseColor,
    BannerPatternLayers resultBannerPatterns,
    int x0,
    int y0,
    int x1,
    int y1,
    float customScale,
    @Nullable ScreenRectangle scissorArea,
    @Nullable ScreenRectangle bounds
) implements PictureInPictureRenderState {

    /** Convenience constructor that auto-computes {@code bounds}. */
    public HackwareBannerRenderState(
        BannerFlagModel flag,
        DyeColor baseColor,
        BannerPatternLayers patterns,
        int x0, int y0, int x1, int y1,
        float customScale,
        @Nullable ScreenRectangle scissorArea
    ) {
        this(flag, baseColor, patterns, x0, y0, x1, y1, customScale, scissorArea,
             PictureInPictureRenderState.getBounds(x0, y0, x1, y1, scissorArea));
    }

    @Override
    public float scale() {
        return customScale;
    }
}
