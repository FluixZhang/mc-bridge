package dev.mcs.bridge.fabric;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.function.BiConsumer;

/**
 * Optional Fabric Message API integration, with no API or Minecraft linkage in this class.
 *
 * CHAT_MESSAGE is the post-allow, public broadcast notification, including player /say and /me.
 * Do not also subscribe to COMMAND_MESSAGE (duplicates those commands), ALLOW_* (may be blocked),
 * or per-recipient network events (can expose private messages). GAME_MESSAGE cannot be represented
 * by the current wire: it provides neither a player nor a registry advancement ID.
 */
final class OptionalFabricMessages {
    private static final String EVENTS = "net.fabricmc.fabric.api.message.v1.ServerMessageEvents";

    private OptionalFabricMessages() {}

    /** Returns true only after a compatible CHAT_MESSAGE listener has actually been registered. */
    static boolean register(ClassLoader loader, BiConsumer<Object, String> chat) {
        try {
            Class<?> events = Class.forName(EVENTS, true, loader);
            Class<?> listener = Class.forName(EVENTS + "$ChatMessage", false, loader);
            if (!listener.isInterface()) return false;
            Method callback = null;
            for (Method candidate : listener.getMethods()) {
                if (!Modifier.isAbstract(candidate.getModifiers())) continue;
                if (callback != null) return false;
                callback = candidate;
            }
            if (callback == null || !callback.getName().equals("onChatMessage")
                    || callback.getReturnType() != void.class || callback.getParameterCount() != 3) return false;
            Class<?>[] parameters = callback.getParameterTypes();
            for (Class<?> parameter : parameters) if (parameter.isPrimitive()) return false;

            // Yarn / Mojang / intermediary candidates. Prefer original signed text, not toString()
            // or a localized console rendering. Resolve before advertising the hook.
            Method signedText = getter(parameters[0], String.class,
                    "getSignedContent", "signedContent", "method_44862");
            Method content = signedText == null ? getter(parameters[0], null,
                    "getContent", "decoratedContent", "method_46291") : null;
            Method plainText = content == null ? null : getter(content.getReturnType(), String.class, "getString");
            if (signedText == null && plainText == null) return false;

            Method eventCallback = callback;
            Object proxy = Proxy.newProxyInstance(loader, new Class<?>[] {listener}, (self, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "toString" -> "MCS public Fabric chat listener";
                        case "hashCode" -> System.identityHashCode(self);
                        case "equals" -> args != null && args.length == 1 && self == args[0];
                        default -> null;
                    };
                }
                if (!method.equals(eventCallback) || args == null || args.length != 3
                        || args[0] == null || args[1] == null) return null;
                try {
                    Object text = signedText != null ? signedText.invoke(args[0])
                            : plainText.invoke(content.invoke(args[0]));
                    if (text instanceof String value) chat.accept(args[1], value);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // Version/mod mismatch must not interfere with the server's broadcast.
                }
                return null;
            });

            Object event = events.getField("CHAT_MESSAGE").get(null);
            // Event<T>.register(T) erases to register(Object). The implementation may be a
            // non-public ArrayBackedEvent, so invoke the public API declaration, not its class.
            Class<?> eventApi = Class.forName("net.fabricmc.fabric.api.event.Event", false, loader);
            if (!eventApi.isInstance(event)) return false;
            eventApi.getMethod("register", Object.class).invoke(event, proxy);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Old Fabric, absent optional API, or incompatible API: retain presence-only operation.
            return false;
        }
    }

    private static Method getter(Class<?> type, Class<?> result, String... names) {
        for (String name : names) {
            try {
                Method method = type.getMethod(name);
                if (!Modifier.isStatic(method.getModifiers()) && method.getReturnType() != void.class
                        && (result == null || method.getReturnType() == result)) return method;
            } catch (NoSuchMethodException ignored) {
                // Try the next runtime namespace/version.
            }
        }
        return null;
    }
}
