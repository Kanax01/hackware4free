package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.PlayerMoveEvent;
import me.hackware.api.util.MovementUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector2d;

/**
 * Accelerate — gives more precise movement at potion speed.
 */
public class Accelerate extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final BooleanSetting air = addSettings(
            new BooleanSetting("Air", "Increase speed while off ground.", true)
    );

    private final BooleanSetting speedInWater = addSettings(
            new BooleanSetting("SpeedInWater", "Increase speed while in water.", false)
    );

    public Accelerate() {
        super("Accelerate", "Gives you more precise movement instantly", Category.MOVEMENT);
    }

    @SubscribeEvent
    private void onPlayerMove(PlayerMoveEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        // Don't apply when HoleSnap is actively snapping or Speed is on
        HoleSnap hs = HoleSnap.get();
        if (hs != null && hs.isEnabled() && hs.isSnapping()) return;
        Speed spd = Speed.get();
        if (spd != null && spd.isEnabled()) return;

        if (player.fallDistance >= 5.0f || player.isCrouching() || player.onClimbable()
                || mc.level.getBlockState(player.blockPosition()).getBlock() == Blocks.COBWEB
                || player.getAbilities().flying || player.isFallFlying()) {
            return;
        }

        if (!player.onGround() && !air.get()) return;
        if ((player.isInWater() || player.isInLava()) && !speedInWater.get()) return;

        Vector2d velocity = MovementUtils.forward(MovementUtils.getPotionSpeed(MovementUtils.DEFAULT_SPEED));
        event.setMovement(new Vec3(velocity.x, event.getY(), velocity.y));
        event.cancel();
    }
}
