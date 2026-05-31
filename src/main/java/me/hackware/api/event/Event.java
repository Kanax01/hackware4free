package me.hackware.api.event;

/**
 * Base class for all events dispatched through the {@link EventBus}.
 * Subclass and add fields as needed; mark cancellable events with
 * {@link #setCancelled(boolean)}.
 *
 * <pre>{@code
 * public class AttackEvent extends Event {
 *     public final Entity target;
 *     public AttackEvent(Entity target) { this.target = target; }
 * }
 * }</pre>
 */
public abstract class Event {

    private boolean cancelled;

    /**
     * Whether this event has been cancelled by a listener.
     * Listeners that run after cancellation can still check this flag and
     * choose to respect or ignore it.
     */
    public boolean isCancelled() {
        return cancelled;
    }

    /**
     * Cancel (or un-cancel) this event. Only meaningful if the code that
     * posted the event checks {@link #isCancelled()} afterward.
     */
    public void setCancelled(boolean cancelled) {
        this.cancelled = cancelled;
    }

    /** Shorthand for {@code setCancelled(true)}. */
    public void cancel() {
        this.cancelled = true;
    }
}
