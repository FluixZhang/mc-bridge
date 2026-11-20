package dev.mcs.bridge.fabric;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.function.Predicate;

/** Identify console announcements from the actual broadcast context, not from input or feedback. */
public final class NativeServerChatSupport {
    public interface Installed {}
    /** Only attached to our own IPC command output sink, never inferred from a proxy's name. */
    public interface IpcConsoleOutput {}
    public static final String NAMED_DESC = "(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/network/chat/ChatType$Bound;)V";
    public static final String INTER_DESC = "(Lnet/minecraft/class_7471;Lnet/minecraft/class_2168;Lnet/minecraft/class_2556$class_7602;)V";
    private record Access(Method entity, Field output, Object sayKey, Method bind, Method type, Method decorated, Method plain) {}
    private static volatile Access access;
    private NativeServerChatSupport() {}

    public static boolean available() {
        ClassLoader loader = NativeServerChatSupport.class.getClassLoader();
        for (boolean named : new boolean[]{true, false}) {
            try {
                Class<?> owner = Class.forName(named ? NativeChatSupport.NAMED : NativeChatSupport.INTERMEDIARY, false, loader);
                if (!Installed.class.isAssignableFrom(owner)) continue;
                Class<?> stack = Class.forName(named ? "net.minecraft.commands.CommandSourceStack" : "net.minecraft.class_2168", false, loader);
                Class<?> chat = Class.forName(named ? "net.minecraft.network.chat.ChatType" : "net.minecraft.class_2556", false, loader);
                Class<?> message = Class.forName(named ? "net.minecraft.network.chat.PlayerChatMessage" : "net.minecraft.class_7471", false, loader);
                Field output = stack.getDeclaredField(named ? "source" : "field_9819");
                Field key = chat.getField(named ? "SAY_COMMAND" : "field_39228");
                Method bind = chat.getMethod(named ? "bind" : "method_44833", key.getType(), stack);
                Method type = bind.getReturnType().getMethod(named ? "chatType" : "comp_919");
                Method entity = stack.getMethod(named ? "getEntity" : "method_9228");
                Class<?> component = Class.forName(named ? "net.minecraft.network.chat.Component" : "net.minecraft.class_2561", false, loader);
                Method decorated = message.getMethod(named ? "decoratedContent" : "method_46291");
                Method plain = component.getMethod("getString");
                if (!output.trySetAccessible() || Modifier.isStatic(output.getModifiers()) || !Modifier.isStatic(bind.getModifiers())
                        || Modifier.isStatic(type.getModifiers()) || Modifier.isStatic(entity.getModifiers())
                        || Modifier.isStatic(decorated.getModifiers()) || decorated.getReturnType() != component
                        || Modifier.isStatic(plain.getModifiers()) || plain.getReturnType() != String.class) continue;
                access = new Access(entity, output, key.get(null), bind, type, decorated, plain);
                return true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Optional, independent of player chat.
            }
        }
        return false;
    }

    // A call-local marker: no thread-local to clean up on veto, exception or nested broadcasts.
    private record ConsoleSay<T>(Predicate<T> original, Object bound) implements Predicate<T> {
        @Override public boolean test(T recipient) { return original.test(recipient); }
    }

    public static <T> Predicate<T> tag(Predicate<T> filter, Object stack, Object bound) {
        Access a = access;
        if (a == null || filter == null) return filter;
        try {
            if (a.entity.invoke(stack) != null || !McsBridgeFabric.isConsoleOutput(a.output.get(stack))) return filter;
            // Up to 1.20.4 this is the registered ChatType itself; later it is the registry holder.
            Object say = a.type.invoke(a.bind.invoke(null, a.sayKey, stack));
            if (say != null && say == a.type.invoke(bound)) return new ConsoleSay<>(filter, bound);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Unknown shapes never become generic system chat. Preserve the original predicate.
        }
        return filter;
    }

    /** Only called at the original private delivery TAIL with a null player. */
    public static void delivered(Object message, Predicate<?> filter, Object bound) {
        Access a = access;
        if (a == null || !(filter instanceof ConsoleSay<?> say) || say.bound != bound) return;
        try {
            Object body = a.decorated.invoke(message);
            if (body != null) McsBridgeFabric.onServerChat((String) a.plain.invoke(body));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Rendering must not break delivery.
        }
    }
}
