package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Utility methods for block placement, breaking, and air placement.
 */
public final class BlockInteractUtil {

    private static final Minecraft mc = Minecraft.getInstance();

    private BlockInteractUtil() {}

    /**
     * Place a block at an empty position by clicking on an adjacent solid block.
     *
     * @param pos             the target position to place the block at
     * @param item            the block item to place
     * @param swapBack        whether to swap back after placement
     * @param multitask       allow action while using another item
     * @param range           max interaction range
     * @param rotate          whether to rotate towards the placement
     * @param strictDirection use grim-strict direction check
     * @param swing           swing hand visually
     * @param rotationId      id for rotation request
     * @return true if the block was placed
     */
    public static boolean placeBlock(BlockPos pos, Item item, boolean swapBack, boolean multitask,
                                     double range, boolean rotate, boolean strictDirection,
                                     boolean swing, String rotationId) {
        if (mc.player == null || mc.level == null) return false;

        List<Direction> supportDirs = EntityInteractUtil.getBlockPlaceDir(pos);
        if (supportDirs.isEmpty()) return false;

        Vec3 eyePos = mc.player.getEyePosition();
        supportDirs.sort((a, b) -> {
            double distA = eyePos.distanceToSqr(Vec3.atCenterOf(pos.relative(a.getOpposite())));
            double distB = eyePos.distanceToSqr(Vec3.atCenterOf(pos.relative(b.getOpposite())));
            return Double.compare(distA, distB);
        });

        for (Direction clickFace : supportDirs) {
            BlockPos support = pos.relative(clickFace.getOpposite());
            if (EntityInteractUtil.interactBlockAt(support, item, clickFace, swapBack, multitask,
                    range, rotate, strictDirection, false, swing, rotationId)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Break a block by sending mining start and stop packets.
     *
     * @param pos       the position of the block to break
     * @param direction the face direction, or null for auto
     * @return true if the packets were sent
     */
    public static boolean breakBlock(BlockPos pos, Direction direction) {
        if (mc.player == null || mc.getConnection() == null || mc.level == null) return false;
        if (mc.level.getBlockState(pos).isAir()) return false;

        Direction face = direction != null ? direction : EntityInteractUtil.getBlockInteractDir(pos);
        mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, face));
        mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK, pos, face));
        return true;
    }

    /**
     * Place a block in the air with no neighbor support required.
     *
     * @param pos        the target position
     * @param item       the block item to place
     * @param direction  click face direction, or null for UP
     * @param swapBack   whether to swap back after placement
     * @param rotate     whether to rotate towards the placement
     * @param swing      swing hand visually
     * @param rotationId id for rotation request
     * @return true if the air placement was attempted
     */
    public static boolean airPlace(BlockPos pos, Item item, Direction direction, boolean swapBack,
                                   boolean rotate, boolean swing, String rotationId) {
        if (mc.player == null || mc.level == null) return false;

        Direction face = direction != null ? direction : Direction.UP;
        return EntityInteractUtil.interactBlockAt(pos, item, face, swapBack, false,
                6.0, rotate, false, false, swing, rotationId);
    }
}
