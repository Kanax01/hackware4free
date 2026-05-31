package me.hackware.api.util;

import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Grim-specific reach abuse helpers.
 *
 * <p>Grim validates attack/interact reach against <em>all</em> eye heights its
 * pose-prediction tracks, not just the entity's current eye height. The set of
 * candidates includes the standing eye, the sneaking eye, and the swimming
 * eye, scaled by the player's {@code SCALE} attribute. The check passes as
 * soon as any candidate is in range, so by computing the distance from the
 * closest of those candidates to the target we get a few extra blocks of
 * effective reach on Grim-protected servers without lying about anything the
 * client itself wouldn't naturally report.</p>
 *
 * <p>See <a href="https://github.com/GrimAnticheat/Grim/blob/b281a2d158b4fe932915d784dfbacd8f41efa21c/common/src/main/java/ac/grim/grimac/player/GrimPlayer.java#L661">
 * GrimPlayer.java#L661</a> for the upstream check.</p>
 *
 * <p>NCP and Vulcan do <strong>not</strong> share this behaviour — gating
 * usage of these helpers behind a per-module toggle (or {@code PacketLimits}'
 * anticheat detector) is on the caller.</p>
 */
public final class GrimUtils {

    private GrimUtils() {}

    /**
     * Returns the candidate eye heights Grim will accept for {@code player},
     * scaled by the entity SCALE attribute. The first element of the returned
     * array is the height most consistent with the player's current pose, but
     * Grim accepts <em>any</em> of them — so distance checks should iterate
     * the full array.
     */
    public static double[] getPossibleEyeHeights(Player player) {
        final float scale = (float) player.getAttributeValue(Attributes.SCALE);

        final double standing = 1.62 * scale;
        final double sneaking = 1.27 * scale;
        final double swimming = 0.4 * scale;

        Pose pose = player.getPose();
        return switch (pose) {
            case FALL_FLYING, SPIN_ATTACK, SWIMMING -> new double[] { swimming, standing, sneaking };
            case CROUCHING -> new double[] { sneaking, standing, swimming };
            default -> new double[] { standing, sneaking, swimming };
        };
    }

    /** Eye positions corresponding to {@link #getPossibleEyeHeights(Player)}, anchored at {@code player.position()}. */
    public static Vec3[] getPossibleEyePositions(Player player) {
        Vec3 base = player.position();
        double[] heights = getPossibleEyeHeights(player);
        Vec3[] out = new Vec3[heights.length];
        for (int i = 0; i < heights.length; i++) {
            out[i] = base.add(0, heights[i], 0);
        }
        return out;
    }

    /**
     * Squared distance from the closest Grim-accepted eye position of
     * {@code attacker} to {@code targetPoint}. Use this instead of
     * {@code attacker.getEyePosition().distanceToSqr(targetPoint)} when you
     * want to exploit the eye-height ambiguity on Grim servers.
     */
    public static double closestEyeDistanceSqTo(Player attacker, Vec3 targetPoint) {
        double best = Double.MAX_VALUE;
        for (Vec3 eye : getPossibleEyePositions(attacker)) {
            double d = eye.distanceToSqr(targetPoint);
            if (d < best) best = d;
        }
        return best;
    }

    /**
     * Squared distance from the closest Grim-accepted eye position of
     * {@code attacker} to the closest point on {@code targetBox}.
     */
    public static double closestEyeDistanceSqTo(Player attacker, AABB targetBox) {
        double best = Double.MAX_VALUE;
        for (Vec3 eye : getPossibleEyePositions(attacker)) {
            Vec3 clamped = new Vec3(
                    clamp(eye.x, targetBox.minX, targetBox.maxX),
                    clamp(eye.y, targetBox.minY, targetBox.maxY),
                    clamp(eye.z, targetBox.minZ, targetBox.maxZ));
            double d = eye.distanceToSqr(clamped);
            if (d < best) best = d;
        }
        return best;
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
