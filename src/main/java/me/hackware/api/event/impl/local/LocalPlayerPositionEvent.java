package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.Pose;

/**
 * Fired when the local player's position/pose state changes
 * (e.g. standing, sneaking, crawling, swimming, flying, etc.).
 */
public class LocalPlayerPositionEvent extends Event {

    private final Pose previousPose;
    private final Pose currentPose;

    public LocalPlayerPositionEvent(Pose previousPose, Pose currentPose) {
        this.previousPose = previousPose;
        this.currentPose = currentPose;
    }

    public Pose getPreviousPose() { return previousPose; }
    public Pose getCurrentPose() { return currentPose; }

    /** Convenience: is the player now swimming? */
    public boolean isSwimming() { return currentPose == Pose.SWIMMING; }
    /** Convenience: is the player now flying (elytra)? */
    public boolean isFallFlying() { return currentPose == Pose.FALL_FLYING; }
    /** Convenience: is the player now crawling? */
    public boolean isCrawling() { return currentPose == Pose.SWIMMING && previousPose != Pose.SWIMMING; }
    /** Convenience: is the player standing normally? */
    public boolean isStanding() { return currentPose == Pose.STANDING; }
    /** Convenience: is the player sneaking? */
    public boolean isSneaking() { return currentPose == Pose.CROUCHING; }
}
