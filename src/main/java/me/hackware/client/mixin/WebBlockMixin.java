package me.hackware.client.mixin;

import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.NoSlow;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.WebBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WebBlock.class)
public abstract class WebBlockMixin {

    @Inject(method = "entityInside", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelCobwebSlow(BlockState state, Level level, BlockPos pos, Entity entity,
                                           InsideBlockEffectApplier applier, boolean flag, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (entity != mc.player) return;

        NoSlow noSlow = (NoSlow) ModuleManager.get().getModule("NoSlow").orElse(null);
        if (noSlow != null && noSlow.cobweb()) {
            ci.cancel();
            // Grim bypass: send a STOP_DESTROY_BLOCK at the cobweb position
            // so the anticheat thinks the block was broken.
            if (mc.getConnection() != null) {
                mc.getConnection().send(new ServerboundPlayerActionPacket(
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, Direction.UP));
            }
        }
    }
}
