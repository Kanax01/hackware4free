package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.player.Player;

/**
 * Fired when a player dies (local or remote).
 * For the local player, this is detected via health reaching zero.
 * For remote players, this is detected via the death animation entity event.
 */
public class PlayerDeathEvent extends Event {

    private final Player player;

    public PlayerDeathEvent(Player player) {
        this.player = player;
    }

    /** The player that died. */
    public Player getPlayer() {
        return player;
    }

    /** Whether the dead player is the local player. */
    public boolean isLocalPlayer() {
        return player == net.minecraft.client.Minecraft.getInstance().player;
    }
}
