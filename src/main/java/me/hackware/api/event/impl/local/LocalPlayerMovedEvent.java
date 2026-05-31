package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;
import net.minecraft.world.phys.Vec3;

/**
 * Fired when the local player moves (position changes between ticks).
 */
public class LocalPlayerMovedEvent extends Event {

    private final Vec3 previousPos;
    private final Vec3 currentPos;

    public LocalPlayerMovedEvent(Vec3 previousPos, Vec3 currentPos) {
        this.previousPos = previousPos;
        this.currentPos = currentPos;
    }

    public Vec3 getPreviousPos() { return previousPos; }
    public Vec3 getCurrentPos() { return currentPos; }

    /** The movement delta vector. */
    public Vec3 getDelta() { return currentPos.subtract(previousPos); }

    /** Horizontal distance moved. */
    public double getHorizontalDistance() {
        double dx = currentPos.x - previousPos.x;
        double dz = currentPos.z - previousPos.z;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
