package dev.mcs.bridge.common;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Optional;

/**
 * Counts actually ticking chunks ({@code ChunkHolder#getTickingChunk() != null}) from a
 * {@code ServerChunkCache}'s {@code ChunkMap#visibleChunkMap}.
 *
 * <p>Minecraft's {@code ServerChunkCache#getLoadedChunksCount()} returns {@code visibleChunkMap.size()},
 * which includes up to 11 rings of non-FULL proto-chunk holders (ticket levels 34-44). Counting
 * holders with a live ticking {@code LevelChunk} matches the server's actual ticking chunks across
 * Mojang-named (1.20.4+ NeoForge, 1.20.6+ Forge, 26.x), SRG (1.20-1.20.4 Forge/NeoForge), and
 * Fabric intermediary (1.20-1.21.11) runtimes.</p>
 */
public final class TickingChunks {
    private static final String[] CHUNK_MAP_FIELDS = {"chunkMap", "f_8325_", "field_17254"};
    private static final String[] VISIBLE_MAP_FIELDS = {"visibleChunkMap", "f_140130_", "field_17220"};
    private static final String[] TICKING_CHUNK_METHODS = {"getTickingChunk", "m_140085_", "method_16144"};

    private static final ClassValue<Optional<Field>> CHUNK_MAP = new ClassValue<>() {
        @Override
        protected Optional<Field> computeValue(Class<?> type) {
            return findField(type, CHUNK_MAP_FIELDS);
        }
    };

    private static final ClassValue<Optional<Field>> VISIBLE_MAP = new ClassValue<>() {
        @Override
        protected Optional<Field> computeValue(Class<?> type) {
            return findField(type, VISIBLE_MAP_FIELDS);
        }
    };

    private static final ClassValue<Optional<Method>> TICKING_CHUNK = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            return findZeroArgMethod(type, TICKING_CHUNK_METHODS);
        }
    };

    private TickingChunks() {}

    /**
     * Returns the number of ticking chunks in {@code chunkSource}, or {@code fallback} if the
     * runtime chunk manager layout cannot be inspected.
     */
    public static long count(Object chunkSource, long fallback) {
        Long counted = countOrNull(chunkSource);
        return counted != null ? counted : fallback;
    }

    /**
     * Returns the number of ticking chunks in {@code chunkSource}, or {@code null} if unavailable.
     */
    public static Long countOrNull(Object chunkSource) {
        if (chunkSource == null) {
            return null;
        }
        try {
            Optional<Field> chunkMapField = CHUNK_MAP.get(chunkSource.getClass());
            if (chunkMapField.isEmpty()) {
                return null;
            }
            Object chunkMap = chunkMapField.get().get(chunkSource);
            if (chunkMap == null) {
                return null;
            }
            Optional<Field> visibleField = VISIBLE_MAP.get(chunkMap.getClass());
            if (visibleField.isEmpty()) {
                return null;
            }
            Object rawMap = visibleField.get().get(chunkMap);
            if (!(rawMap instanceof Map<?, ?> visible)) {
                return null;
            }
            if (visible.isEmpty()) {
                return 0L;
            }
            long count = 0;
            Class<?> holderClass = null;
            Method getTicking = null;
            for (Object holder : visible.values()) {
                if (holder == null) {
                    continue;
                }
                Class<?> currentClass = holder.getClass();
                if (currentClass != holderClass) {
                    holderClass = currentClass;
                    Optional<Method> resolved = TICKING_CHUNK.get(currentClass);
                    if (resolved.isEmpty()) {
                        return null;
                    }
                    getTicking = resolved.get();
                }
                if (getTicking.invoke(holder) != null) {
                    count++;
                }
            }
            return count;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static Optional<Field> findField(Class<?> type, String... names) {
        for (String name : names) {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                try {
                    Field field = c.getDeclaredField(name);
                    if (!Modifier.isStatic(field.getModifiers())) {
                        try {
                            field.setAccessible(true);
                        } catch (RuntimeException ignored) {
                            // Caller catches IllegalAccessException and falls back cleanly.
                        }
                        return Optional.of(field);
                    }
                } catch (NoSuchFieldException ignored) {
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<Method> findZeroArgMethod(Class<?> type, String... names) {
        for (String name : names) {
            Method found = searchZeroArgMethod(type, name);
            if (found != null) {
                try {
                    found.setAccessible(true);
                } catch (RuntimeException ignored) {
                    // Best effort; public methods remain accessible.
                }
                return Optional.of(found);
            }
        }
        return Optional.empty();
    }

    private static Method searchZeroArgMethod(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers())
                        && m.getName().equals(name)
                        && m.getParameterCount() == 0) {
                    return m;
                }
            }
            for (Class<?> iface : c.getInterfaces()) {
                Method m = searchZeroArgMethod(iface, name);
                if (m != null) {
                    return m;
                }
            }
        }
        return null;
    }
}
