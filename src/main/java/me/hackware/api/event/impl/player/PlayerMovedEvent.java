package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Fired when another player (not the local player) moves.
 */
public class PlayerMovedEvent extends Event {

    private final Player player;
    private final Vec3 previousPos;
    private final Vec3 currentPos;

    public PlayerMovedEvent(Player player, Vec3 previousPos, Vec3 currentPos) {
        this.player = player;
        this.previousPos = previousPos;
        this.currentPos = currentPos;
    }

    public Player getPlayer() { return player; }
    public Vec3 getPreviousPos() { return previousPos; }
    public Vec3 getCurrentPos() { return currentPos; }

    public Vec3 getDelta() { return currentPos.subtract(previousPos); }
}
