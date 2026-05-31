package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Fired when the player begins breaking a block (left-click on a block).
 * Cancel to prevent the break from starting.
 */
public class StartBreakingBlockEvent extends Event {

    private final BlockPos blockPos;
    private final Direction direction;

    public StartBreakingBlockEvent(BlockPos blockPos, Direction direction) {
        this.blockPos = blockPos;
        this.direction = direction;
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    public Direction getDirection() {
        return direction;
    }
}
