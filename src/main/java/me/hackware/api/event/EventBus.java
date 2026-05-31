package me.hackware.api.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Annotation-driven event bus using {@link SubscribeEvent} and bound
 * {@link MethodHandle}-based fast invocation (no reflective
 * {@code Method.invoke()} at dispatch time).
 *
 * <h3>Defining a handler</h3>
 * <pre>{@code
 * @SubscribeEvent
 * private void onAttack(AttackEvent event) { ... }
 *
 * @SubscribeEvent(priority = EventPriority.HIGH)
 * private void onPacket(PacketEvent event) { ... }
 * }</pre>
 *
 * <h3>Registering / un-registering</h3>
 * <pre>{@code
 * EventBus.get().register(this);   // scans for @SubscribeEvent methods
 * EventBus.get().unregister(this); // removes all handlers owned by this
 * }</pre>
 *
 * <h3>Posting</h3>
 * <pre>{@code
 * PacketEvent event = new PacketEvent(packet, Direction.SEND);
 * EventBus.get().post(event);
 * if (event.isCancelled()) return;
 * }</pre>
 */
public final class EventBus {

    private static final Logger LOGGER = LoggerFactory.getLogger("EventBus");

    private static final ListenerMethod[] EMPTY = new ListenerMethod[0];

    // ─── Singleton ───────────────────────────────────────────────

    private static final EventBus INSTANCE = new EventBus();

    public static EventBus get() {
        return INSTANCE;
    }

    private EventBus() {}

    // ─── Internals ───────────────────────────────────────────────

    /**
     * A registered listener: target object + bound MethodHandle + priority.
     * The MethodHandle is bound to the target, so invoking it only requires
     * passing the event argument — no interface dispatch overhead.
     */
    static final class ListenerMethod implements Comparable<ListenerMethod> {
        final Object target;
        final EventPriority priority;
        // Bound to target and erased to (Object)void so the post() call site
        // descriptor never references the (obfuscation-renamed) Event class.
        final MethodHandle handle;

        ListenerMethod(Object target, Method method, EventPriority priority) throws Throwable {
            this.target = target;
            this.priority = priority;

            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(target.getClass(), MethodHandles.lookup());
            MethodHandle mh = lookup.unreflect(method);
            this.handle = mh.bindTo(target).asType(MethodType.methodType(void.class, Object.class));
        }

        @Override
        public int compareTo(ListenerMethod other) {
            return other.priority.ordinal() - this.priority.ordinal();
        }
    }

    /**
     * Per-event-type raw list of listeners (only for the exact type, not hierarchy).
     * Mutated only during register/unregister.
     */
    private final Map<Class<? extends Event>, List<ListenerMethod>> registry =
            new ConcurrentHashMap<>();

    /**
     * Cached flattened + sorted listener arrays per event class (includes hierarchy).
     * Invalidated on any register/unregister. This is the hot-path lookup.
     */
    private final ConcurrentHashMap<Class<? extends Event>, ListenerMethod[]> cache =
            new ConcurrentHashMap<>();

    // ─── Register ────────────────────────────────────────────────

    /**
     * Scans {@code listenerObject} for methods annotated with {@link SubscribeEvent}
     * and registers them. Each method must accept exactly one parameter whose
     * type extends {@link Event}.
     */
    public void register(Object listenerObject) {
        for (Method method : listenerObject.getClass().getDeclaredMethods()) {
            if (!method.isAnnotationPresent(SubscribeEvent.class)) continue;
            if (method.getParameterCount() != 1) continue;

            Class<?> paramType = method.getParameterTypes()[0];
            if (!Event.class.isAssignableFrom(paramType)) continue;

            @SuppressWarnings("unchecked")
            Class<? extends Event> eventClass = (Class<? extends Event>) paramType;

            SubscribeEvent annotation = method.getAnnotation(SubscribeEvent.class);
            EventPriority priority = annotation.priority();

            try {
                method.setAccessible(true);
                ListenerMethod listenerMethod = new ListenerMethod(listenerObject, method, priority);
                registry.computeIfAbsent(eventClass, k -> new ArrayList<>()).add(listenerMethod);
            } catch (Throwable e) {
                throw new RuntimeException("Failed to register event handler: " + method, e);
            }
        }
        invalidateCache();
    }

    // ─── Unregister ──────────────────────────────────────────────

    /**
     * Removes all listeners owned by {@code listenerObject} across every event type.
     * Typically called when a module is disabled.
     */
    public void unregister(Object listenerObject) {
        for (List<ListenerMethod> list : registry.values()) {
            list.removeIf(listener -> listener.target == listenerObject);
        }
        invalidateCache();
    }

    // ─── Post ────────────────────────────────────────────────────

    /**
     * Dispatch an event to all registered listeners (highest priority first).
     * If any listener cancels the event, dispatch stops immediately.
     * <p>
     * Uses a cached, flattened array of listeners (including hierarchy) for
     * maximum dispatch speed — no iterator allocation, no map lookups per
     * superclass, single try/catch for the whole loop.
     *
     * @return the same event instance (for fluent checks like {@code event.isCancelled()})
     */
    public <T extends Event> T post(T event) {
        ListenerMethod[] listeners = getListeners((Class<? extends Event>) event.getClass());
        if (listeners.length == 0) return event;

        try {
            for (int i = 0, len = listeners.length; i < len; i++) {
                listeners[i].handle.invokeExact((Object) event);
                if (event.isCancelled()) return event;
            }
        } catch (Throwable e) {
            LOGGER.error("Error invoking event listener: ", e);
        }
        return event;
    }

    // ─── Cache ───────────────────────────────────────────────────

    private ListenerMethod[] getListeners(Class<? extends Event> eventClass) {
        ListenerMethod[] cached = cache.get(eventClass);
        if (cached != null) return cached;
        return cache.computeIfAbsent(eventClass, this::buildListenerArray);
    }

    private ListenerMethod[] buildListenerArray(Class<? extends Event> eventClass) {
        List<ListenerMethod> merged = new ArrayList<>();
        Class<?> clazz = eventClass;

        while (clazz != null && Event.class.isAssignableFrom(clazz)) {
            List<ListenerMethod> list = registry.get(clazz);
            if (list != null) {
                merged.addAll(list);
            }
            clazz = clazz.getSuperclass();
        }

        if (merged.isEmpty()) return EMPTY;

        merged.sort(Comparator.naturalOrder());
        return merged.toArray(EMPTY);
    }

    private void invalidateCache() {
        cache.clear();
    }

    // ─── Utility ─────────────────────────────────────────────────

    /**
     * Check whether any listeners are registered for an event type.
     */
    public boolean hasListeners(Class<? extends Event> eventClass) {
        ListenerMethod[] listeners = getListeners(eventClass);
        return listeners.length > 0;
    }

    /**
     * Remove every listener for every event type.
     */
    public void clear() {
        registry.clear();
        cache.clear();
    }
}
