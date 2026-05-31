package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.player.Player;

/**
 * Fired when another player (not the local player) changes their held
 * hotbar slot.
 */
public class PlayerHotbarChangeEvent extends Event {

    private final Player player;
    private final int previousSlot;
    private final int currentSlot;

    public PlayerHotbarChangeEvent(Player player, int previousSlot, int currentSlot) {
        this.player = player;
        this.previousSlot = previousSlot;
        this.currentSlot = currentSlot;
    }

    public Player getPlayer() { return player; }
    public int getPreviousSlot() { return previousSlot; }
    public int getCurrentSlot() { return currentSlot; }
}
