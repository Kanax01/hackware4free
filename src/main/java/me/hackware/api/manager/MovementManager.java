package me.hackware.api.manager;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.client.BuildConstants;
import me.hackware.dev.ManagerDebugFeed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * Centralized movement manager — velocity injections, jumps, gravity toggles.
 * <p>
 * All module-originated velocity mutations and jump triggers go through this
 * manager so they are auditable via the Debug tab's Manager feed.
 */
public final class MovementManager {

    // ─── Singleton ───────────────────────────────────────────────

    private static final MovementManager INSTANCE = new MovementManager();
    private static final Minecraft mc = Minecraft.getInstance();

    public static MovementManager get() { return INSTANCE; }

    private MovementManager() {}

    /** Register event handlers. Call once during mod init. */
    public void init() {
        EventBus.get().register(this);
    }

    // ─── Velocity API ────────────────────────────────────────────

    /**
     * Overrides the player's velocity entirely.
     *
     * @param caller descriptive source (module name or manager)
     * @param x      x velocity
     * @param y      y velocity
     * @param z      z velocity
     */
    public void setVelocity(String caller, double x, double y, double z) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        player.setDeltaMovement(x, y, z);
        logMovement("setVelocity", caller, x, y, z);
    }

    /**
     * Overrides the player's velocity entirely.
     */
    public void setVelocity(String caller, Vec3 velocity) {
        setVelocity(caller, velocity.x, velocity.y, velocity.z);
    }

    /**
     * Adds to the player's current velocity (push/impulse).
     *
     * @param caller descriptive source
     * @param x      x delta
     * @param y      y delta
     * @param z      z delta
     */
    public void addVelocity(String caller, double x, double y, double z) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        Vec3 current = player.getDeltaMovement();
        Vec3 result = current.add(x, y, z);
        player.setDeltaMovement(result);
        logMovement("addVelocity", caller, result.x, result.y, result.z);
    }

    /**
     * Scales the player's velocity by the given factors.
     *
     * @param caller descriptive source
     * @param xScale x multiplier
     * @param yScale y multiplier
     * @param zScale z multiplier
     */
    public void scaleVelocity(String caller, double xScale, double yScale, double zScale) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        Vec3 result = player.getDeltaMovement().multiply(xScale, yScale, zScale);
        player.setDeltaMovement(result);
        logMovement("scaleVelocity", caller, result.x, result.y, result.z);
    }

    /**
     * Sets only the horizontal velocity, preserving the current Y component.
     */
    public void setHorizontalVelocity(String caller, double x, double z) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        double y = player.getDeltaMovement().y;
        player.setDeltaMovement(x, y, z);
        logMovement("setHorizontal", caller, x, y, z);
    }

    /**
     * Sets only the vertical velocity, preserving horizontal components.
     */
    public void setVerticalVelocity(String caller, double y) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        Vec3 current = player.getDeltaMovement();
        player.setDeltaMovement(current.x, y, current.z);
        logMovement("setVertical", caller, current.x, y, current.z);
    }

    // ─── Jump API ────────────────────────────────────────────────

    /**
     * Forces the player to jump from ground (vanilla jump).
     */
    public void jump(String caller) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        player.jumpFromGround();
        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logMovement("jump", caller,
                    String.format(Locale.US, "vel after: %.3f, %.3f, %.3f",
                            player.getDeltaMovement().x,
                            player.getDeltaMovement().y,
                            player.getDeltaMovement().z));
        }
    }

    /**
     * Jumps only if the player is on the ground.
     *
     * @return true if the jump was executed
     */
    public boolean jumpIfGrounded(String caller) {
        LocalPlayer player = mc.player;
        if (player == null || !player.onGround()) return false;
        jump(caller);
        return true;
    }

    // ─── Gravity API ─────────────────────────────────────────────

    /**
     * Sets the player's noGravity state.
     */
    public void setNoGravity(String caller, boolean noGravity) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        player.setNoGravity(noGravity);
        if (BuildConstants.DEV_BUILD) {
            ManagerDebugFeed.get().logMovement("setNoGravity", caller,
                    "noGravity=" + noGravity);
        }
    }

    // ─── Event handlers ──────────────────────────────────────────

    @SubscribeEvent
    private void onGameLeft(GameLeftEvent event) {
        // No persistent state to clear, but hook exists for future use.
    }

    // ─── Internal ────────────────────────────────────────────────

    private void logMovement(String action, String caller, double x, double y, double z) {
        if (!BuildConstants.DEV_BUILD) return;
        ManagerDebugFeed.get().logMovement(action, caller,
                String.format(Locale.US, "vel: %.3f, %.3f, %.3f", x, y, z));
    }
}
