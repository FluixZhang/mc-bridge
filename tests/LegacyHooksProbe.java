import com.google.gson.JsonObject;
import dev.mcs.bridge.legacy.*;
import java.lang.reflect.Field;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.entity.player.EntityPlayerMP;

/** Named-member fixtures verify cancellation/gamerule filtering without launching Minecraft. */
public final class LegacyHooksProbe {
    public static class Text {
        public String getUnformattedText() { return "plain notification"; }
    }
    public static class Damage {
        public Text getDeathMessage(EntityPlayerMP player) { return new Text(); }
    }
    public static class Display {
        public boolean announce = true;
        public boolean shouldAnnounceToChat() { return announce; }
        public Text getTitle() { return new Text(); }
        public Text getDescription() { return new Text(); }
    }
    public static class Advancement {
        public final Display display = new Display();
        public String getId() { return "minecraft:story/mine_stone"; }
        public Display getDisplay() { return display; }
    }
    public static class Event {
        public final EntityPlayerMP player = new EntityPlayerMP();
        public final Advancement advancement = new Advancement();
        public boolean canceled;
        public EntityPlayerMP getPlayer() { return player; }
        public boolean isCanceled() { return canceled; }
        public String getMessage() { return "hello"; }
        public Damage getSource() { return new Damage(); }
        public Advancement getAdvancement() { return advancement; }
    }
    static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
    static Object get(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target);
    }
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        LegacyBridgeCore core = new LegacyBridgeCore("forge", "test", "1.12.2", "0.1.14", new LegacyServerAdapter() {
            public void executeOnServerThread(Runnable r) { r.run(); }
            public void executeCommand(LegacyIpcClient.Session s, JsonObject r) {}
            public void completeCommand(LegacyIpcClient.Session s, JsonObject r, AtomicInteger n) {}
            public void populateTelemetry(JsonObject t) {}
            public String[] eventCapabilities() { return new String[] {"event_chat", "event_player_join", "event_player_leave", "event_player_death", "event_player_advancement"}; }
        });
        LegacyIpcClient client = new LegacyIpcClient("/unused", new JsonObject(), (s, r) -> {}, () -> null);
        LegacyIpcClient.Session session = client.new Session();
        set(client, "current", session); set(session, "negotiated", true); set(core, "client", client);
        BlockingQueue<?> events = (BlockingQueue<?>) get(session, "events");
        Event event = new Event();
        LegacyPlayerEvents.forward(core, "chat", event);
        check(events.size() == 1, "chat forwarded"); events.clear();
        event.canceled = true; LegacyPlayerEvents.forward(core, "chat", event);
        check(events.isEmpty(), "canceled chat filtered"); event.canceled = false;
        event.player.world.rules.death = false; LegacyPlayerEvents.forward(core, "player_death", event);
        check(events.isEmpty(), "showDeathMessages false filtered");
        event.player.world.rules.death = true; LegacyPlayerEvents.forward(core, "player_death", event);
        check(events.size() == 1, "broadcast death forwarded"); events.clear();
        event.player.world.rules.advancement = false; LegacyPlayerEvents.forward(core, "player_advancement", event);
        check(events.isEmpty(), "announceAdvancements false filtered");
        event.player.world.rules.advancement = true; event.advancement.display.announce = false;
        LegacyPlayerEvents.forward(core, "player_advancement", event);
        check(events.isEmpty(), "non-announcing display filtered");
        event.advancement.display.announce = true; LegacyPlayerEvents.forward(core, "player_advancement", event);
        check(events.size() == 1, "announced advancement forwarded"); events.clear();
        LegacyPlayerEvents.forward(core, "player_join", event); LegacyPlayerEvents.forward(core, "player_leave", event);
        check(events.size() == 2, "presence forwarded"); events.clear();
        event.canceled = true; LegacyPlayerEvents.forward(core, "player_death", event);
        check(events.isEmpty(), "canceled death filtered");
        core.close();
        System.out.println("PASS legacy hook extraction, cancellation, death/advancement gamerules and display filtering (9 fixture assertions)");
    }
}
