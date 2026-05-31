package me.hackware.client.mixin;

import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Placeholder — wireframe capture now happens in
 * {@link LivingEntityRendererMixin} via model-tree walk during submit().
 */
@Mixin(ModelPart.class)
public class ModelPartMixin {
}
