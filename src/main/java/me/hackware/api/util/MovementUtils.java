package me.hackware.api.util;

import me.hackware.api.event.impl.player.PlayerMoveEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector2d;

/**
 * Movement helper utilities ported from Sydney-Legacy's MovementUtils.
 */
public final class MovementUtils {

    private static final Minecraft mc = Minecraft.getInstance();

    public static final double DEFAULT_SPEED = 0.2873;

    private MovementUtils() {}

    /**
     * Calculates a strafe movement vector based on the player's input
     * and yaw, scaled to the given speed.
     */
    public static Vector2d forward(double speed) {
        LocalPlayer player = mc.player;
        if (player == null) return new Vector2d(0, 0);

        float forward = player.input.moveVector.y;
        float sideways = player.input.moveVector.x;
        float yaw = player.getYRot();

        if (forward == 0.0f && sideways == 0.0f)
            return new Vector2d(0, 0);

        if (forward != 0.0f) {
            if (sideways >= 1.0f) {
                yaw += ((forward > 0.0f) ? -45 : 45);
                sideways = 0.0f;
            } else if (sideways <= -1.0f) {
                yaw += ((forward > 0.0f) ? 45 : -45);
                sideways = 0.0f;
            }

            if (forward > 0.0f) forward = 1.0f;
            else if (forward < 0.0f) forward = -1.0f;
        }

        double motionX = Math.cos(Math.toRadians(yaw + 90.0f));
        double motionZ = Math.sin(Math.toRadians(yaw + 90.0f));

        return new Vector2d(
                forward * speed * motionX + sideways * speed * motionZ,
                forward * speed * motionZ - sideways * speed * motionX
        );
    }

    /**
     * Adjusts a base speed value according to Speed and Slowness potion effects.
     */
    public static double getPotionSpeed(double speed) {
        LocalPlayer player = mc.player;
        if (player == null) return speed;

        if (player.hasEffect(MobEffects.SPEED))
            speed *= 1.0 + 0.2 * (player.getEffect(MobEffects.SPEED).getAmplifier() + 1);
        if (player.hasEffect(MobEffects.SLOWNESS))
            speed /= 1.0 + 0.2 * (player.getEffect(MobEffects.SLOWNESS).getAmplifier() + 1);

        return speed;
    }

    /**
     * Adjusts a base jump height according to Jump Boost effect.
     */
    public static double getPotionJump(double jump) {
        LocalPlayer player = mc.player;
        if (player == null) return jump;

        if (player.hasEffect(MobEffects.JUMP_BOOST))
            jump += (player.getEffect(MobEffects.JUMP_BOOST).getAmplifier() + 1) * 0.1f;

        return jump;
    }

    /**
     * Whether the player has any movement key pressed.
     */
    public static boolean isMoving() {
        LocalPlayer player = mc.player;
        if (player == null) return false;
        return player.input.moveVector.y != 0.0f || player.input.moveVector.x != 0.0f;
    }

    /**
     * Moves the player toward a target position via the PlayerMoveEvent,
     * clamping to the actual distance remaining so we don't overshoot.
     */
    public static void moveTowards(PlayerMoveEvent event, Vec3 target, double speed) {
        LocalPlayer player = mc.player;
        if (player == null) return;

        double dx = target.x - player.getX();
        double dz = target.z - player.getZ();
        double angle = Math.atan2(dz, dx) - Math.PI / 2.0;

        double x = -Math.sin(angle) * speed;
        double z = Math.cos(angle) * speed;

        event.setMovement(new Vec3(
                Math.abs(x) < Math.abs(dx) ? x : dx,
                event.getY(),
                Math.abs(z) < Math.abs(dz) ? z : dz
        ));

        player.setDeltaMovement(new Vec3(0, player.getDeltaMovement().y, 0));
        event.cancel();
    }
}
