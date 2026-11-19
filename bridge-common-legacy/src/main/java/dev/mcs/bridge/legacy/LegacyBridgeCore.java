package dev.mcs.bridge.legacy;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Java 8 port of {@code dev.mcs.bridge.common.BridgeCore}.
 *
 * <p>Same semantics: bounded tick sampling for real TPS/MSPT, request dispatch
 * onto the server thread, and one telemetry snapshot per negotiated interval.
 * The only differences are Java 8 language/API limits and the legacy IPC
 * session type.</p>
 */
public final class LegacyBridgeCore implements AutoCloseable {
    private final String loaderName;
    private final String loaderVersion;
    private final String mcVersion;
    private final String bridgeVersion;
    private final LegacyServerAdapter adapter;

    private LegacyIpcClient client;
    private volatile JsonObject snapshot;
    private final AtomicInteger pending = new AtomicInteger();
    private final AtomicInteger completions = new AtomicInteger();
    private final ArrayDeque<Sample> ticks = new ArrayDeque<Sample>();
    private long tickStart;
    private long lastSnapshot;

    static final class Sample {
        final long ended;
        final long duration;

        Sample(long ended, long duration) {
            this.ended = ended;
            this.duration = duration;
        }
    }

    public LegacyBridgeCore(String loaderName, String loaderVersion, String mcVersion, String bridgeVersion,
                            LegacyServerAdapter adapter) {
        this.loaderName = loaderName;
        this.loaderVersion = loaderVersion;
        this.mcVersion = mcVersion;
        this.bridgeVersion = bridgeVersion;
        this.adapter = adapter;
    }

    public boolean start() {
        String socket = System.getenv("MCS_BRIDGE_SOCKET");
        String run = System.getenv("MCS_BRIDGE_RUN_ID");
        if (socket == null || socket.trim().isEmpty() || run == null || run.trim().isEmpty()) {
            return false;
        }

        JsonObject hello = new JsonObject();
        hello.addProperty("type", "hello");
        hello.addProperty("protocol", 1);
        hello.addProperty("run_id", run);
        hello.addProperty("mc_version", mcVersion);
        hello.addProperty("loader", loaderName);
        hello.addProperty("loader_version", loaderVersion);
        hello.addProperty("bridge_version", bridgeVersion);

        JsonArray capabilities = new JsonArray();
        for (String capability : Arrays.asList("telemetry", "tick_metrics", "players", "dimensions", "command", "complete")) {
            // JsonPrimitive, not JsonArray.add(String): Minecraft 1.7.10 ships gson 2.2.4,
            // whose JsonArray has no add(String) overload.
            capabilities.add(new JsonPrimitive(capability));
        }
        for (String capability : adapter.eventCapabilities()) {
            if (EventFrames.isCapability(capability)) capabilities.add(new JsonPrimitive(capability));
        }
        if (adapter.eventCapabilities().length > 0) capabilities.add(new JsonPrimitive("events"));
        hello.add("capabilities", capabilities);

        client = new LegacyIpcClient(socket, hello, new BiConsumer<LegacyIpcClient.Session, JsonObject>() {
            public void accept(LegacyIpcClient.Session session, JsonObject request) {
                handleRequest(session, request);
            }
        }, new Supplier<JsonObject>() {
            public JsonObject get() {
                return snapshot;
            }
        });
        client.start();
        return true;
    }

    /** Live-only, best-effort event emission. Never performs socket I/O on the game thread. */
    public void emitEvent(String event, JsonObject player, JsonObject details) {
        boolean supported = false;
        for (String capability : adapter.eventCapabilities()) {
            if (("event_" + event).equals(capability)) supported = true;
        }
        if (!supported || client == null) return;
        JsonObject frame = EventFrames.create(event, player, details);
        if (frame != null) client.sendEvent(frame);
    }

    private void handleRequest(final LegacyIpcClient.Session session, final JsonObject request) {
        final String type = LegacyIpcClient.string(request, "type");
        if (!request.has("id") || (!type.equals("command") && !type.equals("complete"))) return;
        if (pending.incrementAndGet() > 64) {
            pending.decrementAndGet();
            session.send(error(request, type, "Bridge busy: at most 64 requests in flight"));
            return;
        }

        adapter.executeOnServerThread(new Runnable() {
            public void run() {
                if (!session.active()) {
                    pending.decrementAndGet();
                    return;
                }
                try {
                    if (type.equals("command")) {
                        adapter.executeCommand(session, request);
                    } else {
                        adapter.completeCommand(session, request, completions);
                    }
                } catch (Exception e) {
                    session.send(error(request, type,
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                } finally {
                    pending.decrementAndGet();
                }
            }
        });
    }

    public void onTickStart() {
        tickStart = System.nanoTime();
    }

    public void onTickEnd() {
        long now = System.nanoTime();
        if (tickStart == 0) return;
        ticks.addLast(new Sample(now, now - tickStart));
        while (!ticks.isEmpty() && ticks.peekFirst().ended < now - 60_000_000_000L) {
            ticks.removeFirst();
        }
        if (client == null || now - lastSnapshot < client.telemetryIntervalNanos()) {
            return;
        }
        lastSnapshot = now;
        snapshot = computeSnapshot(now);
    }

    private JsonObject computeSnapshot(long now) {
        JsonObject result = new JsonObject();
        result.addProperty("type", "telemetry");
        result.addProperty("timestamp", System.currentTimeMillis());

        double elapsed = ticks.size() < 2 ? 0 : (ticks.peekLast().ended - ticks.peekFirst().ended) / 1_000_000_000.0;
        long total = 0;
        for (Sample sample : ticks) {
            total += sample.duration;
        }
        double mspt = ticks.isEmpty() ? 0 : total / (double) ticks.size() / 1_000_000.0;

        if (elapsed <= 0 || ticks.size() < 2) {
            result.add("tps", JsonNull.INSTANCE);
        } else {
            result.addProperty("tps", Math.min(20, (ticks.size() - 1) / elapsed));
        }
        // With no tick samples, MSPT is unknown: report null rather than a fabricated 0 ms.
        if (ticks.isEmpty()) {
            result.add("mspt", JsonNull.INSTANCE);
        } else {
            result.addProperty("mspt", mspt);
        }
        result.addProperty("sample_ticks", ticks.size());
        result.addProperty("sample_seconds", elapsed);

        java.lang.management.MemoryUsage heap =
                java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        result.addProperty("jvm_heap_used", heap.getUsed());
        result.addProperty("jvm_heap_committed", heap.getCommitted());
        if (heap.getMax() > 0) {
            result.addProperty("jvm_heap_max", heap.getMax());
        }
        java.lang.management.MemoryUsage nonHeap =
                java.lang.management.ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
        result.addProperty("jvm_nonheap_used", nonHeap.getUsed());
        result.addProperty("jvm_threads", java.lang.management.ManagementFactory.getThreadMXBean().getThreadCount());
        result.addProperty("jvm_uptime_ms", java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime());

        adapter.populateTelemetry(result);
        return result;
    }

    public static JsonObject response(JsonObject request, String type) {
        JsonObject result = new JsonObject();
        result.add("id", request.get("id"));
        result.addProperty("type", type);
        return result;
    }

    public static JsonObject error(JsonObject request, String type, String message) {
        JsonObject result = response(request, type.equals("command") ? "command_result" : "complete_result");
        result.addProperty("success", false);
        result.addProperty("error", message);
        JsonArray output = new JsonArray();
        if (type.equals("command")) {
            output.add(new JsonPrimitive(message));
        }
        result.add(type.equals("command") ? "output" : "suggestions", output);
        return result;
    }

    public static String canonical(JsonObject request, String field) {
        if (!request.has(field) || !request.get(field).isJsonPrimitive()
                || !request.get(field).getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field + " must be a string");
        }
        String text = request.get(field).getAsString();
        if (text.startsWith("/") || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0
                || text.indexOf('\0') >= 0 || text.length() > 32767) {
            throw new IllegalArgumentException(
                    "Canonical input must have no leading slash, CR/LF or NUL and at most 32767 UTF-16 units");
        }
        return text;
    }

    @Override
    public void close() {
        if (client != null) {
            client.close();
        }
        client = null;
        snapshot = null;
        ticks.clear();
    }
}
