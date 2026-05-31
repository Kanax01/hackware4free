package me.hackware.client.mixin;

import net.minecraft.client.renderer.feature.ModelPartFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Placeholder — wireframe capture is now handled by {@code ModelPartMixin}
 * which hooks directly into {@code ModelPart.render()}.
 */
@Mixin(ModelPartFeatureRenderer.class)
public class ModelPartFeatureRendererMixin {
}
