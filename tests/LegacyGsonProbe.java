import com.google.gson.JsonObject;
import dev.mcs.bridge.legacy.EventFrames;

/** Run with actual Java 8 and Minecraft 1.7.10's Gson 2.2.4. */
public final class LegacyGsonProbe {
    public static void main(String[] args) {
        JsonObject player = new JsonObject(); player.addProperty("uuid", "test-id"); player.addProperty("name", "Alex");
        JsonObject details = new JsonObject(); details.addProperty("message", "Hello \u4f60\u597d\uD83D\uDE03");
        details.addProperty("message_legacy", "\u00a7cHello \u4f60\u597d\uD83D\uDE03");
        JsonObject frame = EventFrames.create("chat", player, details);
        if (!frame.get("message").getAsString().equals(details.get("message").getAsString())) throw new AssertionError("UTF-8 text");
        if (!frame.get("message_legacy").getAsString().equals(details.get("message_legacy").getAsString())) throw new AssertionError("legacy style");
        if (EventFrames.create("unknown", player, details) != null) throw new AssertionError("unknown event");
        if (EventFrames.create("player_join", player, null) == null) throw new AssertionError("presence");
        System.out.println("PASS Java 8 + Gson 2.2.4 event payload compatibility (4 assertions)");
    }
}
