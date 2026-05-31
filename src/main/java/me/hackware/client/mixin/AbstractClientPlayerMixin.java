package me.hackware.client.mixin;

import me.hackware.client.systems.cache.Capes;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.ClientAsset;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Injects Meteor Client donator capes into player skins at the point where
 * the renderer reads the skin. This is the simplest possible injection —
 * if the player has no cape but is a Meteor donator, we attach their cape.
 */
@Mixin(AbstractClientPlayer.class)
public abstract class AbstractClientPlayerMixin {

    @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
    private void hackware$injectMeteorCape(CallbackInfoReturnable<PlayerSkin> cir) {
        PlayerSkin skin = cir.getReturnValue();
        if (skin == null || skin.cape() != null) return;

        ClientAsset.Texture cape = Capes.getCape(
                ((AbstractClientPlayer) (Object) this).getUUID());
        if (cape != null) {
            cir.setReturnValue(new PlayerSkin(
                    skin.body(), cape, skin.elytra(), skin.model(), skin.secure()));
        }
    }
}
