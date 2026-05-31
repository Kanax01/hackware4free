package me.hackware.api.event;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method as an event handler. The method must have exactly one
 * parameter whose type extends {@link Event}.
 *
 * <pre>{@code
 * @SubscribeEvent
 * private void onAttack(AttackEvent event) { ... }
 *
 * @SubscribeEvent(priority = EventPriority.HIGH)
 * private void onPacket(PacketEvent event) { ... }
 * }</pre>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SubscribeEvent {
    EventPriority priority() default EventPriority.NORMAL;
}
