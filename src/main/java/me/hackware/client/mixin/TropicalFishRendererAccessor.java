package me.hackware.client.mixin;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.TropicalFishRenderer;
import net.minecraft.client.renderer.entity.state.TropicalFishRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TropicalFishRenderer.class)
public interface TropicalFishRendererAccessor {

    @Accessor("smallModel")
    EntityModel<TropicalFishRenderState> hackware$getSmallModel();

    @Accessor("largeModel")
    EntityModel<TropicalFishRenderState> hackware$getLargeModel();
}
