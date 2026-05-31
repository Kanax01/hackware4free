package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;
import net.minecraft.world.phys.Vec3;

/**
 * Fired when the local player's velocity is updated by the server
 * (e.g. knockback, explosions). Cancellable — cancelling prevents
 * the velocity from being applied.
 */
public class LocalPlayerVelocityUpdateEvent extends Event {

    private double velX, velY, velZ;

    public LocalPlayerVelocityUpdateEvent(double velX, double velY, double velZ) {
        this.velX = velX;
        this.velY = velY;
        this.velZ = velZ;
    }

    public double getVelX() { return velX; }
    public double getVelY() { return velY; }
    public double getVelZ() { return velZ; }

    public void setVelX(double velX) { this.velX = velX; }
    public void setVelY(double velY) { this.velY = velY; }
    public void setVelZ(double velZ) { this.velZ = velZ; }

    public void setVelocity(double x, double y, double z) {
        this.velX = x;
        this.velY = y;
        this.velZ = z;
    }

    public Vec3 getVelocity() { return new Vec3(velX, velY, velZ); }
}
