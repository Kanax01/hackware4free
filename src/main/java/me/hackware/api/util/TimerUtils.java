package me.hackware.api.util;

/**
 * Provides a global timer multiplier that speeds up or slows down
 * the client's tick rate. Used by movement modules (Step, Speed, TickShift).
 * <p>
 * A multiplier of 1.0 is normal speed; 2.0 is double speed; 0.5 is half speed.
 */
public final class TimerUtils {

    private static float multiplier = 1.0f;

    private TimerUtils() {}

    public static float getMultiplier() { return multiplier; }

    public static void setMultiplier(float mult) { multiplier = mult; }

    public static void reset() { multiplier = 1.0f; }
}
