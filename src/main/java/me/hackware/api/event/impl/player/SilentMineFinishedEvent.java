package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.core.BlockPos;

/**
 * Fired when SilentMine finishes (or is about to finish) mining a block.
 * <p>
 * {@link Pre} is posted just before the break packets are sent.
 * {@link Post} is posted after the block has been acknowledged as broken.
 */
public class SilentMineFinishedEvent {

    public static class Pre extends Event {
        private final BlockPos blockPos;
        private final boolean isRebreak;

        public Pre(BlockPos blockPos, boolean isRebreak) {
            this.blockPos = blockPos;
            this.isRebreak = isRebreak;
        }

        public BlockPos getBlockPos() { return blockPos; }
        public boolean isRebreak() { return isRebreak; }
    }

    public static class Post extends Event {
        private final BlockPos blockPos;
        private final boolean isRebreak;

        public Post(BlockPos blockPos, boolean isRebreak) {
            this.blockPos = blockPos;
            this.isRebreak = isRebreak;
        }

        public BlockPos getBlockPos() { return blockPos; }
        public boolean isRebreak() { return isRebreak; }
    }
}
