package dev.mcs.bridge.common;

import com.google.gson.*;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 跨平台核心业务逻辑封装：
 * 治理采样时间窗口、TPS与MSPT算力模型、指令执行拦截、Tab补全队列并发度与IPC生命周期
 */
public final class BridgeCore implements AutoCloseable {
    private final String loaderName;
    private final String loaderVersion;
    private final String mcVersion;
    private final String bridgeVersion;
    private final ServerBridgeAdapter adapter;

    private IpcClient client;
    private volatile JsonObject snapshot;
    private final AtomicInteger pending = new AtomicInteger();
    private final AtomicInteger completions = new AtomicInteger();
    private final ArrayDeque<Sample> ticks = new ArrayDeque<>();
    private long tickStart;
    private long lastSnapshot;

    public record Sample(long ended, long duration) {}

    public BridgeCore(String loaderName, String loaderVersion, String mcVersion, String bridgeVersion, ServerBridgeAdapter adapter) {
        this.loaderName = loaderName;
        this.loaderVersion = loaderVersion;
        this.mcVersion = mcVersion;
        this.bridgeVersion = bridgeVersion;
        this.adapter = adapter;
    }

    public boolean start() {
        String socket = System.getenv("MCS_BRIDGE_SOCKET");
        String run = System.getenv("MCS_BRIDGE_RUN_ID");
        if (socket == null || socket.isBlank() || run == null || run.isBlank()) {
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

        JsonArray caps = new JsonArray();
        for (String cap : List.of("telemetry", "tick_metrics", "players", "dimensions", "command", "complete")) {
            caps.add(cap);
        }
        for (String capability : adapter.eventCapabilities()) {
            if (EventFrames.isCapability(capability)) caps.add(capability);
        }
        if (adapter.eventCapabilities().length > 0) caps.add("events");
        hello.add("capabilities", caps);

        client = new IpcClient(socket, hello, this::handleRequest, () -> snapshot);
        client.start();
        return true;
    }

    /** Live-only, best-effort event emission. Never performs socket I/O on the game thread. */
    public void emitEvent(String event, JsonObject player, JsonObject details) {
        if (client == null || !supports("event_" + event)) return;
        JsonObject frame = EventFrames.create(event, player, details);
        if (frame != null) client.sendEvent(frame);
    }

    public void emitServerChat(String message) {
        if (client == null || !supports("event_server_chat")) return;
        JsonObject frame = EventFrames.serverChat(message);
        if (frame != null) client.sendEvent(frame);
    }

    private boolean supports(String capability) {
        for (String supported : adapter.eventCapabilities()) {
            if (capability.equals(supported)) return true;
        }
        return false;
    }

    private void handleRequest(IpcClient.Session session, JsonObject request) {
        String type = IpcClient.string(request, "type");
        if (!request.has("id") || (!type.equals("command") && !type.equals("complete"))) return;
        if (pending.incrementAndGet() > 64) {
            pending.decrementAndGet();
            session.send(error(request, type, "Bridge busy: at most 64 requests in flight"));
            return;
        }

        adapter.executeOnServerThread(() -> {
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
                session.send(error(request, type, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            } finally {
                pending.decrementAndGet();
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
        double mspt = ticks.stream().mapToLong(Sample::duration).average().orElse(0) / 1_000_000.0;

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

        // JVM 运行状况：堆/非堆内存占用由桥在 JVM 内部直接读取，比外部进程 RSS 更准确。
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

        // 调用平台适配器提取玩家及维度信息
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
            output.add(message);
        }
        result.add(type.equals("command") ? "output" : "suggestions", output);
        return result;
    }

    public static String canonical(JsonObject request, String field) {
        if (!request.has(field) || !request.get(field).isJsonPrimitive() || !request.get(field).getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(field + " must be a string");
        String text = request.get(field).getAsString();
        if (text.startsWith("/") || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0 || text.indexOf('\0') >= 0 || text.length() > 32767)
            throw new IllegalArgumentException("Canonical input must have no leading slash, CR/LF or NUL and at most 32767 UTF-16 units");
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
