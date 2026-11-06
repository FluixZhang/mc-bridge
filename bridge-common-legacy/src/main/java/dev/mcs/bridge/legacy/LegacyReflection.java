package dev.mcs.bridge.legacy;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reflection helpers shared by the legacy Forge adapters.
 *
 * <p>Production Forge 1.7.10 / 1.12.2 run with deobfuscated class names but SRG
 * member names ({@code func_*}/{@code field_*}), so members are resolved by
 * name + parameter count against the runtime class. Candidate lists try the SRG
 * name first and the MCP name second.</p>
 */
public final class LegacyReflection {
    private LegacyReflection() {
    }

    private static final ConcurrentHashMap<String, Optional<Method>> METHODS = new ConcurrentHashMap<String, Optional<Method>>();
    private static final ConcurrentHashMap<String, Optional<Field>> FIELDS = new ConcurrentHashMap<String, Optional<Field>>();

    public static Method findMethod(Class<?> type, int params, String... names) {
        if (type == null) return null;
        for (String name : names) {
            Optional<Method> cached = METHODS.computeIfAbsent(type.getName() + '#' + params + '#' + name,
                    key -> {
                        Method found = searchMethod(type, name, params);
                        if (found != null) {
                            try {
                                found.setAccessible(true);
                            } catch (RuntimeException ignored) {
                                // Best effort; public members stay accessible.
                            }
                            return Optional.of(found);
                        }
                        return Optional.empty();
                    });
            if (cached.isPresent()) return cached.get();
        }
        return null;
    }

    private static Method searchMethod(Class<?> type, String name, int params) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == params) {
                    return method;
                }
            }
            for (Class<?> iface : current.getInterfaces()) {
                Method method = searchMethod(iface, name, params);
                if (method != null) return method;
            }
        }
        return null;
    }

    public static Object call(Object target, int params, String... names) throws ReflectiveOperationException {
        if (target == null) return null;
        Method method = findMethod(target.getClass(), params, names);
        if (method == null) {
            throw new NoSuchMethodException(target.getClass().getName() + " -> " + join(names));
        }
        return method.invoke(target);
    }

    public static Object callOrNull(Object target, int params, String... names) {
        try {
            return call(target, params, names);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    public static Field findField(Class<?> type, String... names) {
        if (type == null) return null;
        for (String name : names) {
            Optional<Field> cached = FIELDS.computeIfAbsent(type.getName() + '#' + name, key -> {
                for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                    for (Field field : current.getDeclaredFields()) {
                        if (field.getName().equals(name)) {
                            try {
                                field.setAccessible(true);
                            } catch (RuntimeException ignored) {
                                // Best effort.
                            }
                            return Optional.of(field);
                        }
                    }
                }
                return Optional.empty();
            });
            if (cached.isPresent()) return cached.get();
        }
        return null;
    }

    public static Object fieldOrNull(Object target, String... names) {
        Field field = findField(target.getClass(), names);
        if (field == null) return null;
        try {
            return field.get(target);
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    public static String describe(Throwable throwable) {
        Throwable cause = throwable instanceof InvocationTargetException && throwable.getCause() != null
                ? throwable.getCause() : throwable;
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    /**
     * Flatten an array, {@link Iterable} or {@link List} into a list of objects.
     * Legacy Minecraft stores its loaded dimensions in a plain array, which is
     * not an {@link Iterable}.
     */
    public static java.util.List<Object> asList(Object value) {
        if (value == null) return null;
        if (value.getClass().isArray()) {
            int length = java.lang.reflect.Array.getLength(value);
            java.util.List<Object> out = new java.util.ArrayList<Object>(length);
            for (int i = 0; i < length; i++) out.add(java.lang.reflect.Array.get(value, i));
            return out;
        }
        if (value instanceof Iterable<?>) {
            java.util.List<Object> out = new java.util.ArrayList<Object>();
            for (Object element : (Iterable<?>) value) out.add(element);
            return out;
        }
        return null;
    }

    public static Object defaultFor(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == void.class) return null;
        if (type == char.class) return Character.valueOf((char) 0);
        if (type == byte.class) return Byte.valueOf((byte) 0);
        if (type == short.class) return Short.valueOf((short) 0);
        if (type == int.class) return Integer.valueOf(0);
        if (type == long.class) return Long.valueOf(0L);
        if (type == float.class) return Float.valueOf(0f);
        return Double.valueOf(0d);
    }

    private static String join(String[] names) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            if (i > 0) builder.append('/');
            builder.append(names[i]);
        }
        return builder.toString();
    }
}
