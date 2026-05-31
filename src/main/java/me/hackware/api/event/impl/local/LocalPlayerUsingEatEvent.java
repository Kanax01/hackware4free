package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;
import net.minecraft.world.item.ItemStack;

/**
 * Fired while the local player is using/eating an item.
 * Also fires once when the use finishes.
 */
public class LocalPlayerUsingEatEvent extends Event {

    public enum Phase { USING, FINISHED }

    private final ItemStack itemStack;
    private final Phase phase;
    private final int remainingTicks;

    public LocalPlayerUsingEatEvent(ItemStack itemStack, Phase phase, int remainingTicks) {
        this.itemStack = itemStack;
        this.phase = phase;
        this.remainingTicks = remainingTicks;
    }

    /** The item being used/eaten. */
    public ItemStack getItemStack() { return itemStack; }

    /** Whether the player is still using or has just finished. */
    public Phase getPhase() { return phase; }

    /** How many ticks remain before use completes. */
    public int getRemainingTicks() { return remainingTicks; }

    public boolean isFinished() { return phase == Phase.FINISHED; }
}
