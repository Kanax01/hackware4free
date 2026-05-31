package me.hackware.api.util;

/**
 * Duck interface for {@link net.minecraft.world.entity.LivingEntity} —
 * exposes a "server-side dead" flag set when we receive the death
 * entity-event packet (event-id 3) before the entity is actually removed.
 */
public interface ILivingEntity {
    void hackware$setServerSideDead(boolean value);
    boolean hackware$isServerSideDead();
}
