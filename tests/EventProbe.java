import com.google.gson.JsonObject;
import dev.mcs.bridge.common.BridgeCore;
import dev.mcs.bridge.common.IpcClient;
import dev.mcs.bridge.common.ServerBridgeAdapter;
import dev.mcs.bridge.legacy.LegacyBridgeCore;
import dev.mcs.bridge.legacy.LegacyIpcClient;
import dev.mcs.bridge.legacy.LegacyServerAdapter;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

/** No Minecraft classes: run only inside the isolated Compose test service. */
public final class EventProbe {
    static final String[] CAPS = {"event_chat", "event_player_join", "event_player_leave", "event_player_death", "event_player_advancement"};
    static JsonObject actor() {
        JsonObject actor = new JsonObject();
        actor.addProperty("uuid", "00000000-0000-0000-0000-000000000001");
        actor.addProperty("name", "Alex");
        actor.addProperty("dimension", "minecraft:overworld");
        actor.addProperty("x", Double.NaN);
        actor.addProperty("y", 64.0);
        actor.addProperty("z", Double.POSITIVE_INFINITY);
        actor.addProperty("untrusted_extra", "must not escape whitelist");
        return actor;
    }
    static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
    static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    static void frames(String pkg) throws Exception {
        Method create = Class.forName(pkg + ".EventFrames").getMethod("create", String.class, JsonObject.class, JsonObject.class);
        JsonObject details = new JsonObject();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 4095; i++) text.append('a');
        text.append("\uD83D\uDE03tail");
        details.addProperty("message", text.toString());
        details.addProperty("type", "hello");
        JsonObject frame = (JsonObject) create.invoke(null, "chat", actor(), details);
        check("event".equals(frame.get("type").getAsString()), "envelope whitelist");
        check(frame.get("timestamp").getAsLong() > 0, "timestamp");
        check(frame.get("truncated").getAsBoolean(), "truncation marked");
        check(frame.get("message").getAsString().length() == 4095, "no split surrogate");
        JsonObject player = frame.getAsJsonObject("player");
        check(!player.has("x") && !player.has("z") && player.has("y"), "finite positions only");
        check(!player.has("untrusted_extra"), "actor whitelist");
        check(create.invoke(null, "unknown", actor(), details) == null, "unknown rejected");
        check(create.invoke(null, "chat", actor(), null) == null, "missing message rejected");
        check(create.invoke(null, "player_join", new JsonObject(), null) == null, "missing identity rejected");
        check(create.invoke(null, "player_advancement", actor(), details) == null, "missing advancement ID rejected");
        details.addProperty("advancement_id", "minecraft:story/mine_stone");
        check(create.invoke(null, "player_advancement", actor(), details) != null, "advancement accepted");
        check(!details.has("truncated"), "caller not mutated");
        System.out.println("PASS " + pkg + " payload validation (12 assertions)");
    }
    static void serverChatFrame() {
        check(dev.mcs.bridge.common.EventFrames.serverChat(null) == null, "no absent server message");
        JsonObject frame = dev.mcs.bridge.common.EventFrames.serverChat(new String(new char[4095]).replace('\0', 'x') + "\uD83D\uDE00");
        check(frame.get("source").getAsString().equals("server") && frame.get("event").getAsString().equals("chat")
                && !frame.has("player"), "server chat has no fictional player");
        check(frame.get("message").getAsString().length() == 4095 && frame.get("truncated").getAsBoolean(), "bounded server text");
        JsonObject details = new JsonObject();
        details.addProperty("message", "normal");
        details.addProperty("source", "server");
        check(!dev.mcs.bridge.common.EventFrames.create("chat", actor(), details).has("source"), "player cannot spoof server source");
        check(dev.mcs.bridge.common.EventFrames.create("server_chat", actor(), details) == null, "capability is not a new event kind");
    }
    static void queues() throws Exception {
        IpcClient modern = new IpcClient("/unused", new JsonObject(), (s, r) -> {}, () -> null);
        IpcClient.Session session = modern.new Session();
        set(modern, "current", session);
        for (int i = 0; i < 10; i++) modern.sendEvent(new JsonObject());
        check(((BlockingQueue<?>) get(session, "events")).size() == 0, "modern pre-ACK dropped");
        set(session, "negotiated", true);
        for (int i = 0; i < 1000; i++) modern.sendEvent(new JsonObject());
        check(((BlockingQueue<?>) get(session, "events")).size() == 64, "modern event queue bounded");
        session.send(new JsonObject());
        check(session.active() && ((BlockingQueue<?>) get(session, "outgoing")).size() == 1, "overload preserves response/session");
        IpcClient.Session replacement = modern.new Session();
        set(modern, "current", replacement); set(replacement, "negotiated", true);
        check(((BlockingQueue<?>) get(replacement, "events")).isEmpty() && !session.active(), "session-local modern queue");
        modern.close();
        LegacyIpcClient legacy = new LegacyIpcClient("/unused", new JsonObject(), (s, r) -> {}, () -> null);
        LegacyIpcClient.Session old = legacy.new Session(); set(legacy, "current", old);
        for (int i = 0; i < 10; i++) legacy.sendEvent(new JsonObject());
        check(((BlockingQueue<?>) get(old, "events")).isEmpty(), "legacy pre-ACK dropped");
        set(old, "negotiated", true);
        long start = System.nanoTime();
        for (int i = 0; i < 1000; i++) legacy.sendEvent(new JsonObject());
        check(System.nanoTime() - start < 1_000_000_000L, "legacy producer nonblocking without output stream");
        check(((BlockingQueue<?>) get(old, "events")).size() == 64 && old.active(), "legacy bounded and no disconnect");
        legacy.close();
        System.out.println("PASS modern/legacy queue isolation, overload and ACK gating (7 assertions)");
    }
    static void emit(BiConsumer<String, JsonObject> producer, String marker) {
        for (String cap : CAPS) {
            JsonObject details = new JsonObject();
            details.addProperty("message", marker + "\n\"UTF-8: \u4f60\u597d\uD83D\uDE03\"");
            details.addProperty("advancement_id", "minecraft:story/mine_stone");
            details.addProperty("title", marker);
            producer.accept(cap.substring(6), details);
        }
        producer.accept("unknown", new JsonObject());
    }
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            frames("dev.mcs.bridge.common"); frames("dev.mcs.bridge.legacy"); serverChatFrame(); queues(); return;
        }
        BiConsumer<String, JsonObject> producer;
        AutoCloseable core;
        if ("modern".equals(args[0])) {
            BridgeCore bridge = new BridgeCore("test", "1", "1.20.4", "0.1.14", new ServerBridgeAdapter() {
                public void executeOnServerThread(Runnable r) { r.run(); }
                public void executeCommand(IpcClient.Session s, JsonObject r) { s.send(BridgeCore.response(r, "command_result")); }
                public void completeCommand(IpcClient.Session s, JsonObject r, AtomicInteger n) {}
                public void populateTelemetry(JsonObject t) {}
                public String[] eventCapabilities() { return CAPS; }
            });
            check(bridge.start(), "modern started"); core = bridge;
            producer = (event, details) -> bridge.emitEvent(event, actor(), details);
        } else {
            LegacyBridgeCore bridge = new LegacyBridgeCore("test", "1", "1.12.2", "0.1.14", new LegacyServerAdapter() {
                public void executeOnServerThread(Runnable r) { r.run(); }
                public void executeCommand(LegacyIpcClient.Session s, JsonObject r) { s.send(LegacyBridgeCore.response(r, "command_result")); }
                public void completeCommand(LegacyIpcClient.Session s, JsonObject r, AtomicInteger n) {}
                public void populateTelemetry(JsonObject t) {}
                public String[] eventCapabilities() { return CAPS; }
            });
            check(bridge.start(), "legacy started"); core = bridge;
            producer = (event, details) -> bridge.emitEvent(event, actor(), details);
        }
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, "UTF-8"))) {
            String line; while ((line = input.readLine()) != null) emit(producer, line);
        } finally { core.close(); }
    }
}
