package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.Chams;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.object.crystal.EndCrystalModel;
import net.minecraft.client.renderer.entity.EndCrystalRenderer;
import net.minecraft.client.renderer.entity.state.EndCrystalRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks {@link EndCrystalModel#setupAnim} for crystal visual mods and NoRender behavior.
 */
@Mixin(EndCrystalModel.class)
public class EndCrystalModelMixin {

    @Shadow @Final public ModelPart base;

    @Unique
    private float hackware$originalAge;

    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;)V",
            at = @At("HEAD"))
    private void hackware$beforeSetupAnim(EndCrystalRenderState state, CallbackInfo ci) {
        hackware$originalAge = state.ageInTicks;
        Chams chams = Chams.get();
        if (chams != null && chams.shouldModifyCrystal()) {
            state.ageInTicks *= chams.crystalRotationSpeed.get();
        }
    }

    @Redirect(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;)V",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/renderer/entity/EndCrystalRenderer;getY(F)F"))
    private float hackware$modifyBounceSpeed(float ageInTicks) {
        Chams chams = Chams.get();
        if (chams != null && chams.shouldModifyCrystal()) {
            float baseY = EndCrystalRenderer.getY(0);
            float bouncedY = EndCrystalRenderer.getY(hackware$originalAge * chams.crystalBounceSpeed.get());
            return baseY + (bouncedY - baseY) * chams.crystalBounceDistance.get();
        }
        return EndCrystalRenderer.getY(ageInTicks);
    }

    /**
     * After vanilla setupAnim completes, hide the base plate if NoRender
     * requests it.
     */
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/EndCrystalRenderState;)V",
            at = @At("TAIL"))
    private void hackware$afterSetupAnim(EndCrystalRenderState state, CallbackInfo ci) {
        state.ageInTicks = hackware$originalAge;

        NoRender nr = NoRender.get();
        if (nr != null && nr.noEndCrystalFire()) {
            base.visible = false;
        }
    }
}
