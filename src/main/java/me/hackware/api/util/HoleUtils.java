package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/**
 * Hole detection utilities ported from Sydney-Legacy's HoleUtils.
 * Identifies single, double, and quad holes around a position.
 */
public final class HoleUtils {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final Vec3i[] SINGLE_OFFSETS = {
            new Vec3i(-1, 0, 0), new Vec3i(1, 0, 0),
            new Vec3i(0, 0, -1), new Vec3i(0, 0, 1),
            new Vec3i(0, -1, 0)
    };

    private static final Vec3i[] DOUBLE_X_OFFSETS = {
            new Vec3i(-1, 0, 0), new Vec3i(0, 0, -1), new Vec3i(0, 0, 1), new Vec3i(0, -1, 0),
            new Vec3i(2, 0, 0), new Vec3i(1, 0, -1), new Vec3i(1, 0, 1), new Vec3i(1, -1, 0)
    };

    private static final Vec3i[] DOUBLE_Z_OFFSETS = {
            new Vec3i(0, 0, -1), new Vec3i(-1, 0, 0), new Vec3i(1, 0, 0), new Vec3i(0, -1, 0),
            new Vec3i(0, 0, 2), new Vec3i(-1, 0, 1), new Vec3i(1, 0, 1), new Vec3i(0, -1, 1)
    };

    private static final Vec3i[] QUAD_OFFSETS = {
            new Vec3i(-1, 0, 0), new Vec3i(0, 0, -1), new Vec3i(0, -1, 0),
            new Vec3i(2, 0, 0), new Vec3i(1, 0, -1), new Vec3i(1, -1, 0),
            new Vec3i(-1, 0, 1), new Vec3i(0, 0, 2), new Vec3i(0, -1, 1),
            new Vec3i(2, 0, 1), new Vec3i(1, 0, 2), new Vec3i(1, -1, 1)
    };

    private HoleUtils() {}

    private static boolean isHoleBlock(BlockPos pos) {
        var block = mc.level.getBlockState(pos).getBlock();
        return block == Blocks.BEDROCK || block == Blocks.OBSIDIAN
                || block == Blocks.RESPAWN_ANCHOR || block == Blocks.ENDER_CHEST;
    }

    private static boolean isAir(BlockPos pos) {
        return mc.level.getBlockState(pos).getBlock() == Blocks.AIR;
    }

    private static HoleSafety classify(BlockPos pos, HoleSafety current) {
        var block = mc.level.getBlockState(pos).getBlock();
        if (block == Blocks.BEDROCK) {
            if (current == HoleSafety.OBSIDIAN) return HoleSafety.MIXED;
            if (current != HoleSafety.MIXED) return HoleSafety.BEDROCK;
        } else {
            if (current == HoleSafety.BEDROCK) return HoleSafety.MIXED;
            if (current != HoleSafety.MIXED) return HoleSafety.OBSIDIAN;
        }
        return current;
    }

    public static Hole getSingleHole(BlockPos pos, double height) {
        if (mc.level == null) return null;
        if (!isAir(pos) || !isAir(pos.above()) || !isAir(pos.above(2))) return null;

        HoleSafety safety = null;
        for (Vec3i offset : SINGLE_OFFSETS) {
            BlockPos check = pos.offset(offset);
            if (!isHoleBlock(check)) return null;
            safety = classify(check, safety);
        }
        if (safety == null) safety = HoleSafety.OBSIDIAN;

        return new Hole(
                new AABB(pos.getX(), pos.getY(), pos.getZ(),
                        pos.getX() + 1, pos.getY() + height, pos.getZ() + 1),
                HoleType.SINGLE, safety
        );
    }

    public static Hole getDoubleHole(BlockPos pos, double height) {
        if (mc.level == null) return null;
        if (!isAir(pos) || !isAir(pos.above()) || !isAir(pos.above(2))) return null;

        // Try X direction
        BlockPos xAdj = pos.offset(1, 0, 0);
        if (isAir(xAdj) && isAir(xAdj.above()) && isAir(xAdj.above(2))) {
            HoleSafety safety = null;
            boolean valid = true;
            for (Vec3i offset : DOUBLE_X_OFFSETS) {
                BlockPos check = pos.offset(offset);
                if (!isHoleBlock(check)) { valid = false; break; }
                safety = classify(check, safety);
            }
            if (valid) {
                if (safety == null) safety = HoleSafety.OBSIDIAN;
                return new Hole(
                        new AABB(pos.getX(), pos.getY(), pos.getZ(),
                                pos.getX() + 2, pos.getY() + height, pos.getZ() + 1),
                        HoleType.DOUBLE, safety
                );
            }
        }

        // Try Z direction
        BlockPos zAdj = pos.offset(0, 0, 1);
        if (isAir(zAdj) && isAir(zAdj.above()) && isAir(zAdj.above(2))) {
            HoleSafety safety = null;
            boolean valid = true;
            for (Vec3i offset : DOUBLE_Z_OFFSETS) {
                BlockPos check = pos.offset(offset);
                if (!isHoleBlock(check)) { valid = false; break; }
                safety = classify(check, safety);
            }
            if (valid) {
                if (safety == null) safety = HoleSafety.OBSIDIAN;
                return new Hole(
                        new AABB(pos.getX(), pos.getY(), pos.getZ(),
                                pos.getX() + 1, pos.getY() + height, pos.getZ() + 2),
                        HoleType.DOUBLE, safety
                );
            }
        }

        return null;
    }

    public static Hole getQuadHole(BlockPos pos, double height) {
        if (mc.level == null) return null;
        if (!isAir(pos) || !isAir(pos.above()) || !isAir(pos.above(2))) return null;
        if (!isAir(pos.offset(1, 0, 0)) || !isAir(pos.offset(0, 0, 1)) || !isAir(pos.offset(1, 0, 1)))
            return null;
        if (!isAir(pos.offset(1, 0, 0).above()) || !isAir(pos.offset(1, 0, 0).above(2)))
            return null;
        if (!isAir(pos.offset(0, 0, 1).above()) || !isAir(pos.offset(0, 0, 1).above(2)))
            return null;
        if (!isAir(pos.offset(1, 0, 1).above()) || !isAir(pos.offset(1, 0, 1).above(2)))
            return null;

        HoleSafety safety = null;
        for (Vec3i offset : QUAD_OFFSETS) {
            BlockPos check = pos.offset(offset);
            if (!isHoleBlock(check)) return null;
            safety = classify(check, safety);
        }
        if (safety == null) safety = HoleSafety.OBSIDIAN;

        return new Hole(
                new AABB(pos.getX(), pos.getY(), pos.getZ(),
                        pos.getX() + 2, pos.getY() + height, pos.getZ() + 2),
                HoleType.QUAD, safety
        );
    }

    public record Hole(AABB box, HoleType type, HoleSafety safety) {}
    public enum HoleType { SINGLE, DOUBLE, QUAD }
    public enum HoleSafety { OBSIDIAN, MIXED, BEDROCK }
}
