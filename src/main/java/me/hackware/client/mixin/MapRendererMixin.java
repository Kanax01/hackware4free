package me.hackware.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.MapRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks for {@link NoRender}: suppress map content rendering and map markers.
 * <ul>
 *   <li>{@code noMapContents} — cancels the entire map render (contents + markers + thumbnails)</li>
 *   <li>{@code noMapMarkers} — clears decoration list after render state extraction, keeping content visible</li>
 * </ul>
 */
@Mixin(MapRenderer.class)
public class MapRendererMixin {

    /**
     * Cancel the entire map render when noMapContents is active.
     * This suppresses the map texture, decorations, and any thumbnails
     * since the render method is used for all map drawing (hand, item frames, tooltips).
     */
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void hackware$noMapContents(MapRenderState state, PoseStack poseStack,
                                        SubmitNodeCollector collector, boolean showDecorations,
                                        int light, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noMapContents()) {
            ci.cancel();
        }
    }

    /**
     * After render state is extracted, clear the decorations list to suppress markers
     * while still rendering the map content itself.
     */
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void hackware$noMapMarkers(MapId mapId, MapItemSavedData mapData,
                                       MapRenderState state, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noMapMarkers()) {
            state.decorations.clear();
        }
    }
}
