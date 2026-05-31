package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Hooks {@link ModelBlockRenderer} for NoRender texture rotation suppression.
 * <p>
 * Replaces the position-dependent model offset (used for plants, grass, etc.)
 * with zero so blocks are rendered at the center of their voxel.
 */
@Mixin(ModelBlockRenderer.class)
public class ModelBlockRendererMixin {

    @Redirect(
            method = "tesselateBlock",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/block/state/BlockState;getOffset(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;")
    )
    private Vec3 hackware$constantOffset(BlockState state, BlockPos pos) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.textureRotations()) {
            return Vec3.ZERO;
        }
        return state.getOffset(pos);
    }
}
