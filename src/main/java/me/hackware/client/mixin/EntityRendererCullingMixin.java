package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hides entities for the NoRender module.
 */
@Mixin(EntityRenderer.class)
public class EntityRendererCullingMixin<T extends Entity, S extends EntityRenderState> {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void hackware$bypassCulling(T entity, Frustum frustum,
                                        double camX, double camY, double camZ,
                                        CallbackInfoReturnable<Boolean> cir) {
        NoRender nr = NoRender.get();
        if (nr == null) return;

        // NoRender: hide falling blocks entirely
        if (nr.noFallingBlocks() && entity instanceof FallingBlockEntity) {
            cir.setReturnValue(false);
        }

        // NoRender: hide selected entity types
        if (nr.shouldHideEntity(entity.getType())) {
            cir.setReturnValue(false);
        }
    }
}
