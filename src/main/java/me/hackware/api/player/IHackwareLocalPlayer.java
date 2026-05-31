package me.hackware.api.player;

/**
 * Duck-typed accessor implemented by {@code LocalPlayerMixin} so the
 * {@link me.hackware.api.manager.RotationManager} can sync vanilla's
 * {@code xRotLast}/{@code yRotLast} after sending a silent rotation packet,
 * preventing vanilla's next {@code sendPosition} from emitting a duplicate
 * rotation packet back to the real yaw/pitch.
 *
 * <p>Lives outside the {@code me.hackware.client.mixin} package because Mixin
 * reserves that package for actual mixin classes and refuses to load anything
 * else referenced from it.</p>
 */
public interface IHackwareLocalPlayer {
    void hackware$setLastRot(float yaw, float pitch);
}
