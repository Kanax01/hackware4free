package me.hackware.api.util;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Returns the original display name for an enum constant.
 * In dev builds, returns {@code e.name()}.
 * In obfuscated builds, the ASM pass injects a {@code $DN} field (String[]) into each
 * enum class containing the original constant names; this utility reads it via reflection.
 */
public final class EnumNames {
    private static final ConcurrentHashMap<Class<?>, String[]> CACHE = new ConcurrentHashMap<>();

    private EnumNames() {}

    public static String of(Enum<?> e) {
        String[] names = CACHE.computeIfAbsent(e.getDeclaringClass(), cls -> {
            try {
                java.lang.reflect.Field f = cls.getDeclaredField("$DN");
                f.setAccessible(true);
                return (String[]) f.get(null);
            } catch (Exception ex) {
                return null;
            }
        });
        return names != null ? names[e.ordinal()] : e.name();
    }

    /**
     * Reverse lookup: find the enum constant whose {@link #of} name matches the given string.
     * Also falls back to {@code Enum.valueOf} so both original and obfuscated names work.
     */
    public static <E extends Enum<E>> E fromName(Class<E> cls, String name) {
        for (E constant : cls.getEnumConstants()) {
            if (of(constant).equals(name)) return constant;
        }
        // Fall back to actual field name (handles obfuscated names saved in newer configs)
        try { return Enum.valueOf(cls, name); } catch (IllegalArgumentException ignored) {}
        return null;
    }
}
