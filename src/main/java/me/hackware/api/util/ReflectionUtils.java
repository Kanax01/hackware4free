package me.hackware.api.util;

import java.lang.invoke.CallSite;
import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.function.Consumer;

/**
 * Uses {@link LambdaMetafactory} to generate a fast {@link Consumer} invoker
 * for reflectively-discovered event handler methods. This avoids the overhead
 * of {@code Method.invoke()} on every event dispatch — the JIT compiles
 * the generated lambda into a direct call.
 *
 * @see <a href="https://wiki.openjdk.org/display/HotSpot/Method+handles+and+invokedynamic">
 *     OpenJDK: Method handles and invokedynamic</a>
 */
public final class ReflectionUtils {

    private static final MethodType CONSUMER_TYPE = MethodType.methodType(void.class, Object.class);
    private static final String CONSUMER_NAME = "accept";

    private ReflectionUtils() {
        throw new AssertionError();
    }

    /**
     * Wraps a one-arg instance method as a {@code Consumer<Object>} bound
     * to the given target object.
     *
     * @param target the object instance the method belongs to
     * @param method the handler method (one parameter extending Event)
     * @return a consumer that, when called with the event, invokes the method on the target
     */
    public static Consumer<Object> wrapConsumer(Object target, Method method) throws Throwable {
        Class<?> klass = target.getClass();
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(klass, MethodHandles.lookup());
        MethodHandle methodHandle = lookup.unreflect(method);
        MethodType targetType = MethodType.methodType(void.class, method.getParameters()[0].getType());
        MethodType factory = MethodType.methodType(Consumer.class, klass);

        CallSite callSite = LambdaMetafactory.metafactory(
                lookup,
                CONSUMER_NAME,
                factory,
                CONSUMER_TYPE,
                methodHandle,
                targetType
        );

        MethodHandle handle = callSite.getTarget();
        Consumer<Object> consumer = (Consumer<Object>) handle.invoke(target);
        return consumer;
    }
}
