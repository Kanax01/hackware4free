package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * ReverseStep — instantly falls the player down when on ground near a ledge.
 */
public class ReverseStep extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Double> height = addSettings(
            new NumberSetting<>("Height", "Maximum height for instant falling.", 3.0)
                    .min(0.5).max(12.0).step(0.5)
    );

    public ReverseStep() {
        super("ReverseStep", "Instantly falls down at a specified height", Category.MOVEMENT);
    }

    @SubscribeEvent
    private void onPreTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        if (player.isPassenger() || player.isFallFlying() || player.onClimbable()
                || player.isInLava() || player.isInWater()
                || player.input.keyPresses.jump() || player.input.keyPresses.shift()) {
            return;
        }

        if (player.onGround() && nearBlock(height.get())) {
            Vec3 vel = player.getDeltaMovement();
            player.setDeltaMovement(vel.x, -height.get(), vel.z);
        }
    }

    private boolean nearBlock(double height) {
        LocalPlayer player = mc.player;
        for (double i = 0; i < height + 0.5; i += 0.01) {
            if (!mc.level.noCollision(player, player.getBoundingBox().move(0, -i, 0))) {
                return true;
            }
        }
        return false;
    }
}
