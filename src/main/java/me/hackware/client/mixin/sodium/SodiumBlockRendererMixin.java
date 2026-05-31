package me.hackware.client.mixin.sodium;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Hooks Sodium's {@code BlockRenderer.renderModel()} for NoRender texture
 * rotation / model-offset suppression.
 * <p>
 * Sodium replaces vanilla's {@link net.minecraft.client.renderer.chunk.SectionCompiler}
 * pipeline with its own block-rendering path, so the vanilla mixins in
 * {@link me.hackware.client.mixin.SectionCompilerMixin} and
 * {@link me.hackware.client.mixin.ModelBlockRendererMixin} never fire for
 * chunk building when Sodium is installed.  This mixin targets the equivalent
 * Sodium code path.
 */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer")
public class SodiumBlockRendererMixin {

    /**
     * Replace the position-dependent seed with a constant so every block of
     * the same type gets the same model variant / texture rotation.
     */
    @Redirect(
            method = "renderModel",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/block/state/BlockState;getSeed(Lnet/minecraft/core/BlockPos;)J"),
            require = 0
    )
    private long hackware$constantSeed(BlockState state, BlockPos pos) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.textureRotations()) {
            return 42L;
        }
        return state.getSeed(pos);
    }

    /**
     * Replace the position-dependent model offset (used for flowers, grass,
     * etc.) with zero so all blocks sit centered in their voxel.
     */
    @Redirect(
            method = "renderModel",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/block/state/BlockState;getOffset(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;"),
            require = 0
    )
    private Vec3 hackware$constantOffset(BlockState state, BlockPos pos) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.textureRotations()) {
            return Vec3.ZERO;
        }
        return state.getOffset(pos);
    }
}
