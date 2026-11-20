package dev.mcs.bridge.fabric;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Runtime contract shared with the optional, namespace-specific public broadcast injection. */
public final class NativeChatSupport {
    public static final String NAMED = "net.minecraft.server.players.PlayerList";
    public static final String INTERMEDIARY = "net.minecraft.class_3324";
    public static final String NAMED_METHOD = "broadcastChatMessage";
    public static final String INTERMEDIARY_METHOD = "method_44791";
    public static final String NAMED_DESC = "(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;"
            + "Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V";
    public static final String INTERMEDIARY_DESC = "(Lnet/minecraft/class_7471;Ljava/util/function/Predicate;"
            + "Lnet/minecraft/class_3222;Lnet/minecraft/class_2556$class_7602;)V";

    /** Added by the config plugin only after finding the injected call in the expected method. */
    public interface Installed {}
    private static volatile Method textGetter;

    private NativeChatSupport() {}

    public static boolean available() {
        ClassLoader loader = NativeChatSupport.class.getClassLoader();
        for (boolean named : new boolean[]{true, false}) {
            try {
                // Force transformation (not initialization) before hello, even on an empty server.
                Class<?> owner = Class.forName(named ? NAMED : INTERMEDIARY, false, loader);
                if (!Installed.class.isAssignableFrom(owner)) continue;
                Class<?> message = Class.forName(named ? "net.minecraft.network.chat.PlayerChatMessage"
                        : "net.minecraft.class_7471", false, loader);
                Method getter = message.getMethod(named ? "signedContent" : "method_44862");
                if (getter.getReturnType() != String.class || Modifier.isStatic(getter.getModifiers())) continue;
                textGetter = getter;
                return true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                // Absent namespace, unsupported getter, or incompatible optional hook.
            }
        }
        return false;
    }

    public static void observe(Object message, Object player) {
        Method getter = textGetter;
        if (getter == null || message == null || player == null) return; // e.g. console /say
        try {
            String text = (String) getter.invoke(message);
            if (text != null) McsBridgeFabric.onPublicChat(player, text);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // An observational hook must not break the broadcast.
        }
    }
}
