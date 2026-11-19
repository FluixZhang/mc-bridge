package dev.mcs.bridge.fabric;

import com.google.gson.JsonObject;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.class_2168;
import net.minecraft.class_2556.class_7602;
import net.minecraft.class_2561;
import net.minecraft.class_3222;
import net.minecraft.class_7471;
import net.minecraft.server.MinecraftServer;

/** Real Fabric 1.20.4 event implementation + small Minecraft stand-ins, not a dedicated-server test. */
public final class FabricMessageProbe {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        ClassLoader loader = FabricMessageProbe.class.getClassLoader();
        List<String> messages = new ArrayList<>();
        List<Object> actors = new ArrayList<>();
        check(Event.class.getProtectionDomain().getCodeSource().getLocation().toString().endsWith(".jar"),
                "Event API must be the published jar, not a stub");
        check(ServerMessageEvents.class.getProtectionDomain().getCodeSource().getLocation().toString().endsWith(".jar"),
                "ServerMessageEvents must be the published jar");
        check(Event.class.getMethod("register", Object.class) != null, "real erased generic registration");
        check(!Modifier.isPublic(ServerMessageEvents.CHAT_MESSAGE.getClass().getModifiers()),
                "real ArrayBackedEvent implementation is non-public");

        ClassLoader noApi = new ClassLoader(loader) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("net.fabricmc.fabric.")) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        };
        check(!OptionalFabricMessages.register(noApi, (p, m) -> messages.add(m)), "no API retains presence only");
        ClassLoader brokenApi = new ClassLoader(loader) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("net.fabricmc.fabric.")) throw new NoClassDefFoundError("incompatible API fixture");
                return super.loadClass(name, resolve);
            }
        };
        check(!OptionalFabricMessages.register(brokenApi, (p, m) -> messages.add(m)), "API linkage failure is optional");
        check(messages.isEmpty(), "failed hooks do not emit");

        check(OptionalFabricMessages.register(loader, (player, message) -> {
            actors.add(player);
            messages.add(message);
        }), "register official CHAT_MESSAGE");
        class_3222 player = new class_3222();
        class_7602 params = new class_7602();
        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(new class_7471("hello 😀"), player, params);
        check(messages.equals(List.of("hello 😀")), "original intermediary signed text, not decoration or toString");
        check(actors.get(0) == player, "real callback sender position retained");

        // Official API documents COMMAND_MESSAGE followed by CHAT_MESSAGE for player /say.
        // Invoke that documented sequence: this does not claim to run Minecraft's mixins.
        class_7471 say = new class_7471("say once");
        ServerMessageEvents.COMMAND_MESSAGE.invoker().onCommandMessage(say, new class_2168(), params);
        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(say, player, params);
        check(messages.equals(List.of("hello 😀", "say once")), "player /say sequence emits once");
        ServerMessageEvents.COMMAND_MESSAGE.invoker().onCommandMessage(new class_7471("console"), new class_2168(), params);
        ServerMessageEvents.GAME_MESSAGE.invoker().onGameMessage(new MinecraftServer(), new class_2561("public system"), false);
        ServerMessageEvents.GAME_MESSAGE.invoker().onGameMessage(new MinecraftServer(), new class_2561("overlay"), true);
        check(messages.size() == 2, "no unattributed command/system or overlay forwarding");

        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(null, player, params);
        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(new class_7471("orphan"), null, params);
        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(new class_7471(null), player, params);
        check(messages.size() == 2, "malformed messages and reflection failures dropped");
        // The bridge does not register ALLOW_CHAT_MESSAGE. A later allow listener can veto normally.
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, parameters) -> false);
        class_7471 blocked = new class_7471("blocked");
        if (ServerMessageEvents.ALLOW_CHAT_MESSAGE.invoker().allowChatMessage(blocked, player, params)) {
            ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(blocked, player, params);
        }
        check(messages.size() == 2, "documented post-allow sequence does not emit blocked chat");

        check(OptionalFabricMessages.register(loader, (p, m) -> { throw new IllegalStateException("sink failure"); }),
                "register throwing consumer");
        ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(new class_7471("survives"), player, params);
        check(messages.size() == 3, "consumer exception cannot break the broadcast");

        McsBridgeFabric adapter = new McsBridgeFabric();
        check(Arrays.equals(adapter.eventCapabilities(), new String[] {"event_player_join", "event_player_leave"}),
                "unregistered adapter does not advertise chat");
        adapter.registerMessageEvents();
        adapter.registerMessageEvents();
        check(Arrays.equals(adapter.eventCapabilities(), new String[] {"event_player_join", "event_player_leave", "event_chat"}),
                "registered adapter advertises chat only, no unsupported advancement/death");
        Method actor = McsBridgeFabric.class.getDeclaredMethod("player", Object.class);
        actor.setAccessible(true);
        JsonObject identity = (JsonObject) actor.invoke(null, player);
        check(identity.get("name").getAsString().equals("Alex"), "record-style authlib profile name");
        check(identity.get("uuid").getAsString().equals("00000000-0000-0000-0000-000000000001"), "profile UUID");

        Method getter = OptionalFabricMessages.class.getDeclaredMethod("getter", Class.class, Class.class, String[].class);
        getter.setAccessible(true);
        Method yarn = (Method) getter.invoke(null, YarnSigned.class, String.class,
                new String[] {"getSignedContent", "signedContent", "method_44862"});
        Method mojang = (Method) getter.invoke(null, MojangSigned.class, String.class,
                new String[] {"getSignedContent", "signedContent", "method_44862"});
        check(yarn.invoke(new YarnSigned()).equals("yarn"), "Yarn getter candidate");
        check(mojang.invoke(new MojangSigned()).equals("mojang"), "Mojang getter candidate");
        check(getter.invoke(null, BadSigned.class, String.class, new String[] {"signedContent"}) == null,
                "incompatible getter return type rejected");
        check(getter.invoke(null, StaticSigned.class, String.class, new String[] {"signedContent"}) == null,
                "static getter rejected");
        System.out.println("FabricMessageProbe PASS: " + assertions + " assertions; real Fabric message/base API 1.20.4; Minecraft stand-ins");
    }

    public static final class YarnSigned { public String getSignedContent() { return "yarn"; } }
    public static final class MojangSigned { public String signedContent() { return "mojang"; } }
    public static final class BadSigned { public Object signedContent() { return "bad"; } }
    public static final class StaticSigned { public static String signedContent() { return "bad"; } }

    private static void check(boolean condition, String description) {
        assertions++;
        if (!condition) throw new AssertionError(description);
    }
}
