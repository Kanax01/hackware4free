package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Hooks {@link net.minecraft.client.renderer.chunk.SectionCompiler} for
 * NoRender texture rotation suppression.
 * <p>
 * Replaces the position-dependent seed used for block model variant selection
 * with a constant value, ensuring all blocks of the same type render with the
 * same rotation/variant regardless of position.
 */
@Mixin(net.minecraft.client.renderer.chunk.SectionCompiler.class)
public class SectionCompilerMixin {

    @Redirect(
            method = "compile",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/block/state/BlockState;getSeed(Lnet/minecraft/core/BlockPos;)J")
    )
    private long hackware$constantSeed(BlockState state, BlockPos pos) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.textureRotations()) {
            return 42L;
        }
        return state.getSeed(pos);
    }
}
