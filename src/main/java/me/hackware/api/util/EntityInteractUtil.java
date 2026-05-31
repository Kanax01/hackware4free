package me.hackware.api.util;

import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.client.mixin.MultiPlayerGameModeAccessor;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import static me.hackware.api.util.RotationUtils.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Interaction utility methods for block placement and entity interactions.
 * Ported from Nami's InteractionUtils, adapted to Hackware APIs.
 */
public final class EntityInteractUtil {

    private static final Minecraft mc = Minecraft.getInstance();

    private EntityInteractUtil() {}

    // ─── Crystal-style block interaction (click on top of block at pos) ───

    /**
     * Interact with a block position (e.g. place crystal on obsidian).
     * This clicks on the block at {@code pos} with the given item.
     *
     * @param pos             the block position to interact with
     * @param item            item to use
     * @param direction       forced click face, or null for auto
     * @param swapBack        whether to swap back after interaction
     * @param multitask       allow action while using another item
     * @param range           max range
     * @param rotate          whether to rotate towards the target
     * @param strictDirection use grim-strict direction check
     * @param simulate        if true, use gameMode.useItemOn (client-predicted)
     * @param swing           swing hand visually
     * @param rotationId      id for rotation request
     * @return true if the interaction was performed
     */
    public static boolean interactBlockAt(BlockPos pos, Item item, Direction direction,
                                          boolean swapBack, boolean multitask, double range,
                                          boolean rotate, boolean strictDirection,
                                          boolean simulate, boolean swing, String rotationId) {
        return interactBlockAt(pos, item, direction, swapBack, multitask, range,
                rotate, strictDirection, simulate, swing, rotationId, true);
    }

    public static boolean interactBlockAt(BlockPos pos, Item item, Direction direction,
                                          boolean swapBack, boolean multitask, double range,
                                          boolean rotate, boolean strictDirection,
                                          boolean simulate, boolean swing, String rotationId,
                                          boolean allowOffhand) {
        if (mc.player == null || mc.gameMode == null) return false;

        Vec3 eyePos = mc.player.getEyePosition();
        Vec3 playerPos = mc.player.position();

        Direction clickFace = Direction.UP;

        AABB blockBox = new AABB(pos);
        if (eyePos.distanceTo(getClampClosestPoint(eyePos, blockBox)) > range)
            return false;

        if (!multitask && mc.player.isUsingItem())
            return false;

        boolean isOffhand = allowOffhand && mc.player.getOffhandItem().is(item);

        InventoryUtil.FindItemResult hotbar = InventoryUtil.findInHotbar(item);
        if (!hotbar.found() && !isOffhand)
            return false;

        double offX = playerPos.x - Math.floor(playerPos.x);
        double offY = playerPos.y - Math.floor(playerPos.y);
        double offZ = playerPos.z - Math.floor(playerPos.z);
        offX = Mth.clamp(offX, 0.2, 0.8);
        offY = Mth.clamp(offY, 0.2, 0.8);
        offZ = Mth.clamp(offZ, 0.2, 0.8);
        Vec3 hitVec = Vec3.atCenterOf(pos);

        if (strictDirection)
            clickFace = getBlockInteractDir(pos);

        if (direction != null)
            clickFace = direction;

        switch (clickFace) {
            case UP, DOWN -> hitVec = hitVec.add(
                    offX - 0.5,
                    clickFace == Direction.UP ? 0.5 : -0.5,
                    offZ - 0.5
            );
            case NORTH, SOUTH -> hitVec = hitVec.add(
                    offX - 0.5,
                    offY - 0.5,
                    clickFace == Direction.SOUTH ? 0.5 : -0.5
            );
            case EAST, WEST -> hitVec = hitVec.add(
                    clickFace == Direction.EAST ? 0.5 : -0.5,
                    offY - 0.5,
                    offZ - 0.5
            );
        }

        if (strictDirection) {
            boolean flag = switch (clickFace) {
                case NORTH -> eyePos.z <= pos.getZ() + 1e-3;
                case SOUTH -> eyePos.z >= pos.getZ() + 1 - 1e-3;
                case WEST  -> eyePos.x <= pos.getX() + 1e-3;
                case EAST  -> eyePos.x >= pos.getX() + 1 - 1e-3;
                case DOWN  -> eyePos.y <= pos.getY() + 1e-3;
                case UP    -> eyePos.y >= pos.getY() + 1 - 1e-3;
            };
            if (!flag) return false;
        }

        BlockHitResult hit = new BlockHitResult(hitVec, clickFace, pos, false);
        boolean canInteract = true;

        if (rotate) {
            float yaw = (float) getYRotToVec(mc.player, pos.getCenter());
            float pitch = (float) getXRotToVec(mc.player, pos.getCenter());

            RotationManager.get().requestSilentRotation(rotationId, 8, yaw, pitch);

            AABB b = new AABB(pos);
            boolean insideBox = b.contains(mc.player.getEyePosition());

            EntityHitResult serverCheck = raycastAABBFromPlayer(
                    mc.player, b, range,
                    RotationManager.get().getServerYaw(),
                    RotationManager.get().getServerPitch()
            );

            canInteract = insideBox || serverCheck != null;
        }

        if (!canInteract) return false;
        int interactionCost = getInteractionCost(hotbar, isOffhand, swapBack, swing);
        if (!reserveInteractionBudget(interactionCost)) return false;

        if (!isOffhand) {
            int selectedSlot = mc.player.getInventory().getSelectedSlot();
            if (swapBack && hotbar.found()) {
                if (SwapManager.get().isSilentSwapActive()) return false;

                if (hotbar.isMainHand()) {
                    mc.gameMode.startPrediction(mc.level, id ->
                        new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, id));
                    if (swing) mc.player.swing(InteractionHand.MAIN_HAND);
                    return true;
                }

                int targetSlot = hotbar.slot();
                boolean spoofed = targetSlot != selectedSlot;

                if (spoofed) sendCarriedItemPacket(targetSlot);
                try {
                    sendUseItemOnPacket(InteractionHand.MAIN_HAND, hit);
                    ItemStack targetStack = mc.player.getInventory().getItem(targetSlot);
                    if (!targetStack.isEmpty() && targetStack.is(item)) {
                        targetStack.shrink(1);
                    }
                    if (swing) mc.player.swing(InteractionHand.MAIN_HAND);
                } finally {
                    if (spoofed) sendCarriedItemPacket(selectedSlot);
                }
                return true;
            }

            boolean swapBegan = SwapManager.get().beginSwap(item, swapBack);
            if (!swapBegan) return false;
            boolean wasContainerSwap = SwapManager.get().isInstantSwapContainerBased();
            try {
                // Send raw UseItemOn packet to avoid ensureHasSentCarriedItem()
                // sending rogue slot packets that desync with SwapManager.
                sendUseItemOnPacket(InteractionHand.MAIN_HAND, hit);

                // Only container-based silent swaps need an optimistic shrink.
                // Hotbar slot-spoof swaps do not use container changedSlots/stateId
                // tracking, and shrinking them locally can fabricate ghost copies
                // of the real selected stack on strict servers until the next resync.
                if (wasContainerSwap) {
                    ItemStack held = mc.player.getMainHandItem();
                    if (!held.isEmpty()) held.shrink(1);
                }

                if (swing) mc.player.swing(InteractionHand.MAIN_HAND);
            } finally {
                if (swapBack) {
                    SwapManager.get().endSwap(true);
                    if (wasContainerSwap) {
                        mc.player.inventoryMenu.incrementStateId();
                    }
                }
            }
        } else {
            sendUseItemOnPacket(InteractionHand.OFF_HAND, hit);

            if (swing) mc.player.swing(InteractionHand.OFF_HAND);
        }

        return true;
    }

    // ─── Raw packet helpers ─────────────────────────────────────

    /**
     * Sends a raw {@link ServerboundUseItemOnPacket} without going through
     * {@code mc.gameMode.useItemOn()} or {@code startPrediction()}, which
     * both call {@code ensureHasSentCarriedItem()} and send rogue slot packets.
     * Uses the same approach as {@link me.hackware.api.manager.BlockPlacementManager}.
     */
    private static void sendUseItemOnPacket(InteractionHand hand, BlockHitResult hit) {
        var handler = mc.level.getBlockStatePredictionHandler();
        int seq = handler.startPredicting().currentSequence();
        handler.close();
        mc.getConnection().send(new ServerboundUseItemOnPacket(hand, hit, seq));
    }

    private static void sendCarriedItemPacket(int slot) {
        if (mc.getConnection() == null) return;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        if (mc.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
            accessor.hackware$setCarriedIndex(slot);
        }
    }

    private static int getInteractionCost(InventoryUtil.FindItemResult hotbar, boolean isOffhand,
                                          boolean swapBack, boolean swing) {
        int cost = 1;

        if (isOffhand) return swing ? cost + 1 : cost;
        if (!swapBack) return swing ? cost + 1 : cost;

        if (hotbar.found()) {
            if (!hotbar.isMainHand()) cost += 2;
        } else {
            cost += 2;
        }

        if (swing) cost++;
        return cost;
    }

    private static boolean reserveInteractionBudget(int totalCost) {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return true;
        if (totalCost <= 0) return true;

        if (limits.interactionLimiter.getRemaining() < totalCost) return false;

        // The outgoing UseItemOn packet itself is counted later by the packet hook.
        // Reserve the hidden companion packets up-front so repeated silent swaps
        // do not outrun the server's stricter packet accounting.
        for (int i = 1; i < totalCost; i++) {
            if (!limits.interactionLimiter.tryConsume()) return false;
        }

        return true;
    }

    // ─── Direction helpers ───────────────────────────────────────

    public static Direction getBlockInteractDir(BlockPos blockPos) {
        Vec3 playerPos = mc.player.getEyePosition();
        Vec3 blockCenter = Vec3.atCenterOf(blockPos);

        double dx = playerPos.x - blockCenter.x;
        double dy = playerPos.y - blockCenter.y;
        double dz = playerPos.z - blockCenter.z;

        double absX = Math.abs(dx);
        double absY = Math.abs(dy);
        double absZ = Math.abs(dz);

        if (absX >= absY && absX >= absZ) {
            return dx > 0 ? Direction.EAST : Direction.WEST;
        } else if (absY >= absX && absY >= absZ) {
            return dy > 0 ? Direction.UP : Direction.DOWN;
        } else {
            return dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }
    }

    public static List<Direction> getBlockPlaceDir(BlockPos blockPos) {
        List<Direction> dirs = new ArrayList<>();
        for (Direction direction : Direction.values()) {
            BlockPos neighborPos = blockPos.relative(direction);
            BlockState state = mc.level.getBlockState(neighborPos);

            if (state.isAir() || !state.getFluidState().isEmpty()) continue;

            Direction opposite = direction.getOpposite();
            dirs.add(opposite);
        }
        return dirs;
    }
}

