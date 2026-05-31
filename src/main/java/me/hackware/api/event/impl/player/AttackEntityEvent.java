package me.hackware.api.event.impl.player;

import me.hackware.api.event.Event;
import net.minecraft.world.entity.Entity;

/**
 * Fired when the local player attacks an entity.
 * Cancel to prevent the attack.
 */
public class AttackEntityEvent extends Event {

    private final Entity entity;

    public AttackEntityEvent(Entity entity) {
        this.entity = entity;
    }

    public Entity getEntity() {
        return entity;
    }
}
