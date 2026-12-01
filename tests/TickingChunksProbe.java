import dev.mcs.bridge.common.TickingChunks;

import java.util.HashMap;
import java.util.Map;

public final class TickingChunksProbe {
    static final class MojangHolder {
        private final Object ticking;
        MojangHolder(Object ticking) { this.ticking = ticking; }
        public Object getTickingChunk() { return ticking; }
    }
    static final class MojangChunkMap {
        private volatile Map<Long, MojangHolder> visibleChunkMap;
        MojangChunkMap(Map<Long, MojangHolder> map) { this.visibleChunkMap = map; }
    }
    static final class MojangChunkSource {
        public final MojangChunkMap chunkMap;
        MojangChunkSource(MojangChunkMap map) { this.chunkMap = map; }
    }

    static final class SrgHolder {
        private final Object ticking;
        SrgHolder(Object ticking) { this.ticking = ticking; }
        public Object m_140085_() { return ticking; }
    }
    static final class SrgChunkMap {
        private volatile Map<Long, SrgHolder> f_140130_;
        SrgChunkMap(Map<Long, SrgHolder> map) { this.f_140130_ = map; }
    }
    static final class SrgChunkSource {
        public final SrgChunkMap f_8325_;
        SrgChunkSource(SrgChunkMap map) { this.f_8325_ = map; }
    }

    static final class IntermediaryHolder {
        private final Object ticking;
        IntermediaryHolder(Object ticking) { this.ticking = ticking; }
        public Object method_16144() { return ticking; }
    }
    static final class IntermediaryChunkMap {
        private volatile Map<Long, IntermediaryHolder> field_17220;
        IntermediaryChunkMap(Map<Long, IntermediaryHolder> map) { this.field_17220 = map; }
    }
    static final class IntermediaryChunkSource {
        public final IntermediaryChunkMap field_17254;
        IntermediaryChunkSource(IntermediaryChunkMap map) { this.field_17254 = map; }
    }

    public static void main(String[] args) {
        Map<Long, MojangHolder> mojangMap = new HashMap<>();
        mojangMap.put(1L, new MojangHolder(new Object()));
        mojangMap.put(2L, new MojangHolder(null));
        mojangMap.put(3L, new MojangHolder(new Object()));
        mojangMap.put(4L, null);
        assertEq(2L, TickingChunks.count(new MojangChunkSource(new MojangChunkMap(mojangMap)), 999));

        Map<Long, SrgHolder> srgMap = new HashMap<>();
        srgMap.put(1L, new SrgHolder(new Object()));
        srgMap.put(2L, new SrgHolder(null));
        assertEq(1L, TickingChunks.count(new SrgChunkSource(new SrgChunkMap(srgMap)), 999));

        Map<Long, IntermediaryHolder> interMap = new HashMap<>();
        interMap.put(1L, new IntermediaryHolder(new Object()));
        interMap.put(2L, new IntermediaryHolder(new Object()));
        interMap.put(3L, new IntermediaryHolder(new Object()));
        assertEq(3L, TickingChunks.count(new IntermediaryChunkSource(new IntermediaryChunkMap(interMap)), 999));

        // Empty map returns 0 (not fallback)
        assertEq(0L, TickingChunks.count(new MojangChunkSource(new MojangChunkMap(Map.of())), 999));

        // Unknown chunk source falls back cleanly
        assertEq(777L, TickingChunks.count(new Object(), 777));
        assertEq(555L, TickingChunks.count(null, 555));

        System.out.println("TickingChunksProbe PASSED");
    }

    private static void assertEq(long expected, long actual) {
        if (expected != actual) {
            throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }
}
