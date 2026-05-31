package me.hackware.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.blaze3d.vertex.PoseStack;

import me.hackware.client.systems.modules.categories.render.Chams;
import me.hackware.client.systems.modules.categories.render.Chams.CrystalModel;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EndCrystalRenderer;
import net.minecraft.client.renderer.entity.state.EndCrystalRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;

/**
 * Hooks {@link EndCrystalRenderer} for crystal visual mods and NoRender behavior.
 */
@Mixin(EndCrystalRenderer.class)
public abstract class EndCrystalRendererMixin {

    /* ─── custom-model: cancel vanilla cube + base + beam ─── */

    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V",
            at = @At("HEAD"), cancellable = true)
    private void hackware$cancelVanillaCrystalForCustomModel(EndCrystalRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState cameraState, CallbackInfo ci) {
        Chams chams = Chams.get();
        if (chams != null && chams.getActiveCrystalModel() != CrystalModel.Vanilla) {
            ci.cancel();
        }
    }

    /* ─── crystal scale modification ─── */

    @Redirect(method = "submit(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/CameraRenderState;)V",
             at = @At(value = "INVOKE",
                      target = "Lcom/mojang/blaze3d/vertex/PoseStack;scale(FFF)V"))
    private void hackware$modifyCrystalScale(PoseStack poseStack, float x, float y, float z) {
        Chams chams = Chams.get();
        if (chams != null && chams.shouldModifyCrystal()) {
            float s = 2.0F * chams.crystalScale.get();
            poseStack.scale(s, s, s);
        } else {
            poseStack.scale(x, y, z);
        }
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/boss/enderdragon/EndCrystal;Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;F)V",
            at = @At("TAIL"))
    private void hackware$noEndCrystalFire(EndCrystal crystal, EndCrystalRenderState state, float partialTick, CallbackInfo ci) {
        // Phase offset so crystals with modified speed don't all start at spin=0
        Chams chams = Chams.get();
        if (chams != null && chams.shouldModifyCrystal()) {
            state.ageInTicks += Chams.phaseOffset(crystal.getId());
        }

        NoRender nr = NoRender.get();
        if (nr != null && nr.noEndCrystalFire()) {
            state.showsBottom = false;
            state.displayFireAnimation = false;

            // Actively remove fire blocks at/below the crystal each frame.
            // This catches fire that was already present before the crystal
            // spawned or before the feature was enabled.
            ClientLevel level = Minecraft.getInstance().level;
            if (level != null) {
                // Close prediction handler before setBlock to prevent storing
                // predictions that trigger absSnapTo when mining ACKs flush.
                level.getBlockStatePredictionHandler().close();
                BlockPos crystalPos = crystal.blockPosition();
                for (int dy = 0; dy >= -1; dy--) {
                    BlockPos firePos = crystalPos.offset(0, dy, 0);
                    if (level.getBlockState(firePos).getBlock() instanceof BaseFireBlock) {
                        level.setBlock(firePos, Blocks.AIR.defaultBlockState(), 3 | 512);
                    }
                }
            }
        }

    }
}
