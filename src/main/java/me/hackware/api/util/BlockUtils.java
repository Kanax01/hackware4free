package me.hackware.api.util;

import me.hackware.api.util.InventoryUtil.FindItemResult;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * Block breaking utilities — breaking speed, break delta, tool search, etc.
 */
public final class BlockUtils {

    private static final Minecraft mc = Minecraft.getInstance();

    private BlockUtils() {}

    // ─── Can Break ───────────────────────────────────────────────

    public static boolean canBreak(BlockPos pos) {
        if (mc.level == null) return false;
        return canBreak(pos, mc.level.getBlockState(pos));
    }

    public static boolean canBreak(BlockPos pos, BlockState state) {
        if (mc.level == null || mc.player == null) return false;
        if (state.isAir()) return false;
        if (state.getBlock() instanceof LiquidBlock) return false;
        if (state.getDestroySpeed(mc.level, pos) < 0) return false;
        return true;
    }

    // ─── Breaking Speed ──────────────────────────────────────────

    /**
     * Calculates the block-breaking speed for a given inventory slot against a block state.
     * Replicates vanilla {@code Player.getDestroySpeed(BlockState)} but for an arbitrary slot.
     *
     * @param slot     Inventory slot index (0–8 hotbar, 9–35 main, or -1 for current main hand)
     * @param state    The block state to mine
     * @param onGround Whether the player is (or will be) on the ground
     * @return Mining speed multiplier (≥ 1.0 for bare hand)
     */
    public static float getBlockBreakingSpeed(int slot, BlockState state, boolean onGround) {
        if (mc.player == null) return 1.0f;

        ItemStack stack = (slot >= 0 && slot < mc.player.getInventory().getContainerSize())
            ? mc.player.getInventory().getItem(slot)
            : mc.player.getMainHandItem();

        float speed = stack.getDestroySpeed(state);

        // Efficiency enchantment bonus (level² + 1, only when tool is effective)
        if (speed > 1.0f) {
            int efficiency = EnchantUtil.getLevel(stack, Enchantments.EFFICIENCY);
            if (efficiency > 0) speed += efficiency * efficiency + 1;
        }

        // Haste
        var haste = mc.player.getEffect(MobEffects.HASTE);
        if (haste != null) {
            speed *= 1.0f + (haste.getAmplifier() + 1) * 0.2f;
        }

        // Mining Fatigue
        var fatigue = mc.player.getEffect(MobEffects.MINING_FATIGUE);
        if (fatigue != null) {
            speed *= switch (fatigue.getAmplifier()) {
                case 0 -> 0.3f;
                case 1 -> 0.09f;
                case 2 -> 0.0027f;
                default -> 8.1E-4f;
            };
        }

        // Water penalty (without Aqua Affinity)
        if (mc.player.isEyeInFluid(FluidTags.WATER)) {
            ItemStack helmet = mc.player.getItemBySlot(EquipmentSlot.HEAD);
            boolean aquaAffinity = !helmet.isEmpty() && EnchantUtil.has(helmet, Enchantments.AQUA_AFFINITY);
            if (!aquaAffinity) speed /= 5.0f;
        }

        // Not on ground penalty
        if (!onGround) speed /= 5.0f;

        return speed;
    }

    /**
     * Same calculation as {@link #getBlockBreakingSpeed(int, BlockState, boolean)} but
     * for an arbitrary player using whatever they're holding in their main hand.
     * Used to predict mining time for remote players (e.g. BreakIndicators) so the
     * prediction reflects THEIR tool/effects, not the local player's.
     */
    public static float getBlockBreakingSpeedFor(Player player, BlockState state) {
        if (player == null) return 1.0f;
        ItemStack stack = player.getMainHandItem();

        float speed = stack.getDestroySpeed(state);

        if (speed > 1.0f) {
            int efficiency = EnchantUtil.getLevel(stack, Enchantments.EFFICIENCY);
            if (efficiency > 0) speed += efficiency * efficiency + 1;
        }

        var haste = player.getEffect(MobEffects.HASTE);
        if (haste != null) {
            speed *= 1.0f + (haste.getAmplifier() + 1) * 0.2f;
        }

        var fatigue = player.getEffect(MobEffects.MINING_FATIGUE);
        if (fatigue != null) {
            speed *= switch (fatigue.getAmplifier()) {
                case 0 -> 0.3f;
                case 1 -> 0.09f;
                case 2 -> 0.0027f;
                default -> 8.1E-4f;
            };
        }

        if (player.isEyeInFluid(FluidTags.WATER)) {
            ItemStack helmet = player.getItemBySlot(EquipmentSlot.HEAD);
            boolean aquaAffinity = !helmet.isEmpty() && EnchantUtil.has(helmet, Enchantments.AQUA_AFFINITY);
            if (!aquaAffinity) speed /= 5.0f;
        }

        if (!player.onGround()) speed /= 5.0f;

        return speed;
    }

    // ─── Break Delta ─────────────────────────────────────────────

    /**
     * Returns the break progress per tick for a given speed, state, and tool.
     *
     * @param speed     Mining speed (from {@link #getBlockBreakingSpeed})
     * @param state     Block state being mined
     * @param pos       Block position (for hardness lookup)
     * @param toolStack The tool being used (for harvest check)
     * @return Progress per tick (0.0–1.0; ≥ 1.0 means instant mine)
     */
    public static float getBreakDelta(float speed, BlockState state, BlockPos pos, ItemStack toolStack) {
        if (mc.level == null) return 0;
        float hardness = state.getDestroySpeed(mc.level, pos);
        if (hardness < 0) return 0;
        if (hardness == 0) return 1.0f;
        boolean canHarvest = !state.requiresCorrectToolForDrops() || toolStack.isCorrectToolForDrops(state);
        return speed / hardness / (canHarvest ? 30f : 100f);
    }

    /**
     * Convenience overload using a specific slot index and the player's on-ground state.
     */
    public static float getBreakDelta(int slot, BlockState state, BlockPos pos) {
        if (mc.player == null) return 0;
        ItemStack stack = (slot >= 0 && slot < mc.player.getInventory().getContainerSize())
            ? mc.player.getInventory().getItem(slot)
            : mc.player.getMainHandItem();
        float speed = getBlockBreakingSpeed(slot, state, mc.player.onGround());
        return getBreakDelta(speed, state, pos, stack);
    }

    // ─── Tool Search ─────────────────────────────────────────────

    /**
     * Finds the fastest tool in the entire inventory (hotbar + main) for the given block state.
     */
    public static FindItemResult findFastestTool(BlockState state) {
        if (mc.player == null) return new FindItemResult(-1, 0);

        boolean toolRequired = state.requiresCorrectToolForDrops();
        int bestSuitableSlot = -1;
        float bestSuitableSpeed = 1.0f;
        int bestAnySlot = -1;
        float bestAnySpeed = 1.0f;

        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;

            float speed = stack.getDestroySpeed(state);

            if (stack.isCorrectToolForDrops(state) && speed > bestSuitableSpeed) {
                bestSuitableSpeed = speed;
                bestSuitableSlot = i;
            }
            if (speed > bestAnySpeed) {
                bestAnySpeed = speed;
                bestAnySlot = i;
            }
        }

        if (toolRequired && bestSuitableSlot != -1) return new FindItemResult(bestSuitableSlot, 1);
        if (bestAnySlot != -1) return new FindItemResult(bestAnySlot, 1);
        return new FindItemResult(-1, 0);
    }

    /**
     * Finds the fastest tool in the hotbar only.
     */
    public static FindItemResult findFastestToolHotbar(BlockState state) {
        if (mc.player == null) return new FindItemResult(-1, 0);

        int bestSlot = -1;
        float bestSpeed = 1.0f;

        for (int i = 0; i <= 8; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;

            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }

        return new FindItemResult(bestSlot, bestSlot != -1 ? 1 : 0);
    }

    // ─── Iteration ───────────────────────────────────────────────

    /**
     * Iterates all block positions within the given axis-aligned bounding box.
     */
    public static Iterable<BlockPos> iterate(AABB box) {
        List<BlockPos> positions = new ArrayList<>();
        int minX = (int) Math.floor(box.minX);
        int minY = (int) Math.floor(box.minY);
        int minZ = (int) Math.floor(box.minZ);
        int maxX = (int) Math.floor(box.maxX);
        int maxY = (int) Math.floor(box.maxY);
        int maxZ = (int) Math.floor(box.maxZ);

        for (int x = minX; x <= maxX; x++)
            for (int y = minY; y <= maxY; y++)
                for (int z = minZ; z <= maxZ; z++)
                    positions.add(new BlockPos(x, y, z));

        return positions;
    }
}
