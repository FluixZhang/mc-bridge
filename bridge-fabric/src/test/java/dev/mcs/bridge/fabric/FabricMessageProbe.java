package dev.mcs.bridge.fabric;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mcs.bridge.common.BridgeCore;
import dev.mcs.bridge.common.IpcClient;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;

/** Adapter-to-wire test: no Minecraft, Fabric API, socket or running IPC thread. */
public final class FabricMessageProbe {
    private record Profile(String name, UUID id) {}
    private record Player(Profile profile) {
        public Profile method_7334() { return profile; }
    }

    public static final class LegacyPing { public int field_13967 = 47; }
    public static final class ModernPing { public Listener field_13987 = new Listener(); }
    public static final class Listener { public int method_52405() { return 13; } }

    public static void main(String[] args) throws Exception {
        FabricChatTransformProbe.run();
        check(McsBridgeFabric.telemetryPlayer(new LegacyPing()).get("ping").getAsInt() == 47, "pre-1.20.2 ping");
        check(McsBridgeFabric.telemetryPlayer(new ModernPing()).get("ping").getAsInt() == 13, "connection ping");
        check(!McsBridgeFabric.telemetryPlayer(new Object()).has("ping"), "never invent missing ping");
        check(!NativeChatSupport.available(), "no transformed player-list class on this probe classpath");
        check(!NativeServerChatSupport.available(), "no transformed command broadcast");
        check(!NativeDeathSupport.available(), "no transformed server player class");
        check(!NativeAdvancementSupport.available(), "no transformed player advancements class");
        McsBridgeFabric adapter = new McsBridgeFabric();
        BridgeCore core = new BridgeCore("fabric", "test", "test", "test", adapter);
        try (IpcClient ipc = new IpcClient("/unused", new JsonObject(), (s, r) -> {}, () -> null)) {
            IpcClient.Session session = ipc.new Session();
            field(IpcClient.class, "current").set(ipc, session);
            field(BridgeCore.class, "client").set(core, ipc);
            field(McsBridgeFabric.class, "instance").set(null, adapter);
            field(McsBridgeFabric.class, "core").set(adapter, core);
            BlockingQueue<?> frames = (BlockingQueue<?>) field(session.getClass(), "events").get(session);
            Player player = new Player(new Profile("Alex", UUID.fromString("00000000-0000-0000-0000-000000000001")));
            check(List.of(adapter.eventCapabilities()).equals(List.of("event_player_join", "event_player_leave")),
                    "unverified hook must not advertise chat");
            field(session.getClass(), "negotiated").setBoolean(session, true);
            McsBridgeFabric.onServerChat("disabled");
            McsBridgeFabric.onPublicChat(player, "disabled");
            McsBridgeFabric.onPlayerDeath(player, "disabled");
            McsBridgeFabric.onPlayerAdvancement(player, "test:disabled", "Stone Age", "Mine stone");
            check(frames.isEmpty(), "disabled hook must not emit");

            // Model the hook verifier's positive result; this tests the adapter, not Mixin application.
            field(McsBridgeFabric.class, "nativeChatAvailable").setBoolean(adapter, true);
            check(List.of(adapter.eventCapabilities()).equals(List.of("event_player_join", "event_player_leave", "event_chat")),
                    "availability enables only chat");
            field(session.getClass(), "negotiated").setBoolean(session, false);
            McsBridgeFabric.onPublicChat(player, "before ACK");
            field(session.getClass(), "negotiated").setBoolean(session, true);
            McsBridgeFabric.onPublicChat(null, "no sender");
            McsBridgeFabric.onPublicChat(player, null);
            McsBridgeFabric.onPublicChat(new Object(), "no profile");
            check(frames.isEmpty(), "pre-ACK and incomplete observations must not emit");
            field(McsBridgeFabric.class, "nativeServerChatAvailable").setBoolean(adapter, true);
            check(List.of(adapter.eventCapabilities()).contains("event_server_chat"), "verified server chat");
            McsBridgeFabric.onServerChat("announcement");
            JsonObject console = JsonParser.parseString(StandardCharsets.UTF_8.decode((ByteBuffer) frames.remove()).toString()).getAsJsonObject();
            check(console.get("event").getAsString().equals("chat") && console.get("source").getAsString().equals("server")
                    && console.get("message").getAsString().equals("announcement") && !console.has("player"), "console shape");
            String message = "hello 😀";
            McsBridgeFabric.onPublicChat(player, message);
            check(frames.size() == 1, "one native callback produces one frame");
            JsonObject frame = JsonParser.parseString(StandardCharsets.UTF_8.decode((ByteBuffer) frames.remove()).toString()).getAsJsonObject();
            check(frame.get("event").getAsString().equals("chat") && frame.get("message").getAsString().equals(message), "public text");
            JsonObject actor = frame.getAsJsonObject("player");
            check(actor.get("name").getAsString().equals("Alex") && actor.get("uuid").getAsString().equals(player.profile.id.toString()), "profile");
            for (boolean death : new boolean[]{false, true}) {
                field(McsBridgeFabric.class, "nativeDeathAvailable").setBoolean(adapter, death);
                field(McsBridgeFabric.class, "nativeAdvancementAvailable").setBoolean(adapter, !death);
                List<String> caps = List.of(adapter.eventCapabilities());
                check(caps.contains("event_player_death") == death && caps.contains("event_player_advancement") != death,
                        "availability is independent");
                field(session.getClass(), "negotiated").setBoolean(session, false);
                McsBridgeFabric.onPlayerDeath(player, "pre-ACK");
                McsBridgeFabric.onPlayerAdvancement(player, "test:pre_ack", "Stone Age", "Mine stone");
                field(session.getClass(), "negotiated").setBoolean(session, true);
                McsBridgeFabric.onPlayerDeath(new Object(), "orphan");
                McsBridgeFabric.onPlayerAdvancement(null, "test:orphan", "Stone Age", "Mine stone");
                McsBridgeFabric.onPlayerDeath(player, null);
                McsBridgeFabric.onPlayerAdvancement(player, null, "Stone Age", "Mine stone");
                McsBridgeFabric.onPlayerDeath(player, "Alex died");
                McsBridgeFabric.onPlayerAdvancement(player, "minecraft:story/mine_stone", "Stone Age", "Mine stone");
                check(frames.size() == 1, "only verified, negotiated, complete observations produce frames");
                JsonObject observed = JsonParser.parseString(StandardCharsets.UTF_8.decode((ByteBuffer) frames.remove()).toString()).getAsJsonObject();
                check(observed.get("event").getAsString().equals(death ? "player_death" : "player_advancement"), "event type");
                check(observed.get(death ? "message" : "advancement_id").getAsString().equals(death ? "Alex died" : "minecraft:story/mine_stone"), "payload");
                if (!death) check(observed.get("title").getAsString().equals("Stone Age") && observed.get("description").getAsString().equals("Mine stone"), "display info");
                check(observed.getAsJsonObject("player").equals(actor), "profile matches chat actor");
            }
            for (int i = 0; i < 256; i++) McsBridgeFabric.onPublicChat(player, "repeat");
            check(frames.size() == 64 && session.active(), "repeated broadcasts stay distinct until queue saturation; overload drops, not disconnects");
        } finally {
            field(McsBridgeFabric.class, "instance").set(null, null);
        }
        System.out.println("FabricMessageProbe PASS: native callback -> bounded session queue (simulated hook availability)");
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field value = type.getDeclaredField(name);
        value.setAccessible(true);
        return value;
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
