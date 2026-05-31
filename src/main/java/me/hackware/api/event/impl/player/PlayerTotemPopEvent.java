package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.player.Player;

/**
 * Fired when another player (not the local player) pops a Totem of Undying.
 */
public class PlayerTotemPopEvent extends Event {

    private final Player player;
    private final int popCount;

    public PlayerTotemPopEvent(Player player, int popCount) {
        this.player = player;
        this.popCount = popCount;
    }

    /** The player who popped the totem. */
    public Player getPlayer() { return player; }

    /** How many totems this player has popped this life (tracked locally). */
    public int getPopCount() { return popCount; }
}
