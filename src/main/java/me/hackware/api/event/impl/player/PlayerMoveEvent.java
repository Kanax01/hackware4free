package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/**
 * Fired when the local player moves. Modules can modify the movement
 * vector or cancel the event to override vanilla movement.
 */
public class PlayerMoveEvent extends Event {

    private final MoverType moverType;
    private Vec3 movement;

    public PlayerMoveEvent(MoverType moverType, Vec3 movement) {
        this.moverType = moverType;
        this.movement = movement;
    }

    public MoverType getMoverType() { return moverType; }

    public Vec3 getMovement() { return movement; }

    public void setMovement(Vec3 movement) { this.movement = movement; }

    public double getX() { return movement.x; }
    public double getY() { return movement.y; }
    public double getZ() { return movement.z; }

    public void setX(double x) { this.movement = new Vec3(x, movement.y, movement.z); }
    public void setY(double y) { this.movement = new Vec3(movement.x, y, movement.z); }
    public void setZ(double z) { this.movement = new Vec3(movement.x, movement.y, z); }
}
