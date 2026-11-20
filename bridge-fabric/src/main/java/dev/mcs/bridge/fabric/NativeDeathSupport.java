package dev.mcs.bridge.fabric;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Contract shared by the death mixin, post-transform installation probe, and server initializer. */
public final class NativeDeathSupport {
    public static final String NAMED = "net.minecraft.server.level.ServerPlayer";
    public static final String INTERMEDIARY = "net.minecraft.class_3222";
    public static final String NAMED_DIE = "die(Lnet/minecraft/world/damagesource/DamageSource;)V";
    public static final String INTERMEDIARY_DIE = "method_6078(Lnet/minecraft/class_1282;)V";
    public static final String NAMED_BROADCAST = "Lnet/minecraft/server/players/PlayerList;"
            + "broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V";
    public static final String INTERMEDIARY_BROADCAST = "Lnet/minecraft/class_3324;method_43514(Lnet/minecraft/class_2561;Z)V";
    private static final String SUPPORT = "dev/mcs/bridge/fabric/NativeDeathSupport";
    private static volatile Method plainText;

    private NativeDeathSupport() {}
    public interface Installed {}

    /** Called by the config plugin only for PublicDeathMixin. Merely merging an unused handler
     * (a require=0 selector miss) is not evidence that the hook is installed. */
    public static void postApply(String target, ClassNode node) {
        boolean named = NAMED.equals(target);
        if (!named && !INTERMEDIARY.equals(target)) return;
        String die = named ? NAMED_DIE : INTERMEDIARY_DIE;
        for (MethodNode method : node.methods) {
            if (!die.equals(method.name + method.desc)) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals(node.name)
                        || !call.desc.equals("(Lorg/spongepowered/asm/mixin/injection/invoke/arg/Args;)V")) continue;
                for (MethodNode handler : node.methods) {
                    if (!handler.name.equals(call.name) || !handler.desc.equals(call.desc)) continue;
                    for (AbstractInsnNode body : handler.instructions) {
                        if (body instanceof MethodInsnNode emit && SUPPORT.equals(emit.owner)
                                && emit.name.equals("observe") && emit.desc.equals("(Ljava/lang/Object;Ljava/lang/Object;)V")) {
                            node.interfaces.add(SUPPORT + "$Installed");
                            return;
                        }
                    }
                }
            }
        }
    }

    public static boolean available() {
        ClassLoader loader = NativeDeathSupport.class.getClassLoader();
        for (boolean named : new boolean[]{true, false}) {
            try {
                Class<?> owner = Class.forName(named ? NAMED : INTERMEDIARY, false, loader);
                if (!Installed.class.isAssignableFrom(owner)) continue;
                Class<?> component = Class.forName(named ? "net.minecraft.network.chat.Component"
                        : "net.minecraft.class_2561", false, loader);
                // Inherits Brigadier Message.getString(), unchanged on intermediary servers.
                Method getter = component.getMethod("getString");
                if (getter.getReturnType() != String.class || Modifier.isStatic(getter.getModifiers())) continue;
                plainText = getter;
                return true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                // Missing optional namespace, hook or plain-text accessor: fail closed.
            }
        }
        return false;
    }

    public static void observe(Object player, Object component) {
        Method getter = plainText;
        if (getter == null || player == null || component == null) return;
        try {
            String message = (String) getter.invoke(component);
            if (message != null) McsBridgeFabric.onPlayerDeath(player, message);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // Observing the announcement must never interrupt the vanilla broadcast.
        }
    }
}
