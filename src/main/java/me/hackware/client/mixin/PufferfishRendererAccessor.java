package me.hackware.client.mixin;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.PufferfishRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PufferfishRenderer.class)
public interface PufferfishRendererAccessor {

    @Accessor("small")
    EntityModel<EntityRenderState> hackware$getSmallModel();

    @Accessor("mid")
    EntityModel<EntityRenderState> hackware$getMidModel();

    @Accessor("big")
    EntityModel<EntityRenderState> hackware$getBigModel();
}
