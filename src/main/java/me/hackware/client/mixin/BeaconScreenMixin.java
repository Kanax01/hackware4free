package me.hackware.client.mixin;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BeaconScreen;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;
import java.util.List;

/**
 * Better Beacons – flattens all beacon effects into a compact grid,
 * allowing selection regardless of beacon tier.
 */
@Mixin(BeaconScreen.class)
public abstract class BeaconScreenMixin extends AbstractContainerScreen<BeaconMenu> {

    @Shadow
    private List<BeaconScreen.BeaconButton> beaconButtons;

    private BeaconScreenMixin(BeaconMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Inject(method = "init", at = @At(value = "INVOKE",
        target = "Ljava/util/List;clear()V",
        shift = At.Shift.AFTER), cancellable = true)
    private void hackware$betterBeacons(CallbackInfo ci) {
        List<Holder<MobEffect>> effects = BeaconBlockEntity.BEACON_EFFECTS.stream()
            .flatMap(Collection::stream).toList();

        BeaconScreen beaconScreen = (BeaconScreen) (Object) this;

        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 2; y++) {
                Holder<MobEffect> effect = effects.get(x * 2 + y);
                int xPos = this.leftPos + x * 25;
                int yPos = this.topPos + y * 25;

                // Primary button – tier -1 so it's always active
                hackware$addBeaconButton(beaconScreen.new BeaconPowerButton(
                    xPos + 27, yPos + 32, effect, true, -1));

                // Secondary button – tier 3 (requires max beacon level)
                BeaconScreen.BeaconPowerButton secondary = beaconScreen.new BeaconPowerButton(
                    xPos + 133, yPos + 32, effect, false, 3);
                if (getMenu().getLevels() != 4) secondary.active = false;
                hackware$addBeaconButton(secondary);
            }
        }

        // Confirm & cancel buttons
        hackware$addBeaconButton(beaconScreen.new BeaconConfirmButton(
            this.leftPos + 164, this.topPos + 107));
        hackware$addBeaconButton(beaconScreen.new BeaconCancelButton(
            this.leftPos + 190, this.topPos + 107));

        ci.cancel();
    }

    @Inject(method = "renderBg", at = @At("TAIL"))
    private void hackware$clearBeaconBg(GuiGraphics graphics, float delta, int mouseX, int mouseY, CallbackInfo ci) {
        graphics.fill(leftPos + 10, topPos + 7, leftPos + 220, topPos + 98, 0xFF212121);
    }

    @Unique
    private <T extends AbstractWidget & BeaconScreen.BeaconButton> void hackware$addBeaconButton(T button) {
        addRenderableWidget(button);
        beaconButtons.add(button);
    }
}
