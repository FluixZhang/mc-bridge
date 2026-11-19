import com.google.gson.JsonObject;
import dev.mcs.bridge.legacy.LegacyBridgeCore;
import dev.mcs.bridge.legacy.LegacyIpcClient;
import dev.mcs.bridge.legacy.LegacyServerAdapter;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.atomic.AtomicInteger;

/** Separate entry point: Java 8 must never load the modern Java 17 adapter interfaces. */
public final class LegacyEventProbe {
    static final String[] CAPS = {"event_chat", "event_player_join", "event_player_leave", "event_player_death", "event_player_advancement"};
    public static void main(String[] args) throws Exception {
        LegacyBridgeCore core = new LegacyBridgeCore("test", "1", "1.12.2", "0.1.14", new LegacyServerAdapter() {
            public void executeOnServerThread(Runnable r) { r.run(); }
            public void executeCommand(LegacyIpcClient.Session s, JsonObject r) { s.send(LegacyBridgeCore.response(r, "command_result")); }
            public void completeCommand(LegacyIpcClient.Session s, JsonObject r, AtomicInteger n) {}
            public void populateTelemetry(JsonObject t) {}
            public String[] eventCapabilities() { return CAPS; }
        });
        if (!core.start()) throw new AssertionError("legacy bridge did not start");
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, "UTF-8"))) {
            String marker;
            while ((marker = input.readLine()) != null) {
                for (String capability : CAPS) {
                    JsonObject actor = new JsonObject();
                    actor.addProperty("uuid", "00000000-0000-0000-0000-000000000001");
                    actor.addProperty("name", "Alex");
                    actor.addProperty("y", 64);
                    JsonObject details = new JsonObject();
                    details.addProperty("message", marker + "\n\"UTF-8: \u4f60\u597d\uD83D\uDE03\"");
                    details.addProperty("advancement_id", "minecraft:story/mine_stone");
                    details.addProperty("title", marker);
                    core.emitEvent(capability.substring(6), actor, details);
                }
                core.emitEvent("unknown", new JsonObject(), null);
            }
        } finally { core.close(); }
    }
}
