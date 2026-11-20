package dev.mcs.bridge.fabric;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Contract between the optional completion hook, transformer, and event capability probe. */
public final class NativeAdvancementSupport {
    public static final String NAMED = "net.minecraft.server.PlayerAdvancements";
    public static final String INTERMEDIARY = "net.minecraft.class_2985";
    private static final String END = ";Ljava/lang/String;)Z";
    public static final String NAMED_LEGACY = "award(Lnet/minecraft/advancements/Advancement" + END;
    public static final String INTER_LEGACY = "method_12878(Lnet/minecraft/class_161" + END;
    private static final String HOLDER_DESC = "(Lnet/minecraft/advancements/AdvancementHolder;Lnet/minecraft/advancements/DisplayInfo;)V";
    public static final String NAMED_HOLDER = "lambda$award$0" + HOLDER_DESC;
    public static final String NAMED_HOLDER_OLDER = "lambda$award$2" + HOLDER_DESC;
    public static final String INTER_HOLDER = "method_53637(Lnet/minecraft/class_8779;Lnet/minecraft/class_185;)V";
    public static final String NAMED_BROADCAST = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V";
    public static final String INTER_BROADCAST = "Lnet/minecraft/class_3324;method_43514(Lnet/minecraft/class_2561;Z)V";
    private static final String SUPPORT = "dev/mcs/bridge/fabric/NativeAdvancementSupport";

    public interface InstalledLegacy {}
    public interface InstalledHolder {}
    private record Display(Method legacyGetter, Method title, Method description, Method plain) {}
    private record Access(Field player, Method id, Display display) {}
    private static volatile Access access;

    private NativeAdvancementSupport() {}

    /** Called by the config plugin. No class loading in the transformer. */
    public static void postApply(String target, ClassNode node) {
        boolean named = NAMED.equals(target);
        if (!named && !INTERMEDIARY.equals(target)) return;
        int hooks = 0;
        boolean holder = false;
        for (MethodNode method : node.methods) {
            String selector = method.name + method.desc;
            boolean isHolder = named ? (selector.equals(NAMED_HOLDER) || selector.equals(NAMED_HOLDER_OLDER))
                    : selector.equals(INTER_HOLDER);
            if (!isHolder && !selector.equals(named ? NAMED_LEGACY : INTER_LEGACY)) continue;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode call) || !node.name.equals(call.owner)) continue;
                for (MethodNode handler : node.methods) {
                    if (!handler.name.equals(call.name) || !handler.desc.equals(call.desc)) continue;
                    for (AbstractInsnNode body : handler.instructions) {
                        if (body instanceof MethodInsnNode emit && SUPPORT.equals(emit.owner)
                                && "observe".equals(emit.name) && "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V".equals(emit.desc)) {
                            hooks++;
                            holder = isHolder;
                        }
                    }
                }
            }
        }
        // Fail closed on missing or ambiguous injections instead of emitting duplicate observations.
        if (hooks == 1) node.interfaces.add(SUPPORT + (holder ? "$InstalledHolder" : "$InstalledLegacy"));
    }

    public static boolean available() {
        ClassLoader loader = NativeAdvancementSupport.class.getClassLoader();
        for (boolean named : new boolean[]{true, false}) {
            try {
                Class<?> tracker = Class.forName(named ? NAMED : INTERMEDIARY, false, loader);
                boolean holder = InstalledHolder.class.isAssignableFrom(tracker);
                if (!holder && !InstalledLegacy.class.isAssignableFrom(tracker)) continue;
                String advClass = named ? "net.minecraft.advancements.Advancement" + (holder ? "Holder" : "")
                        : (holder ? "net.minecraft.class_8779" : "net.minecraft.class_161");
                Class<?> advancement = Class.forName(advClass, false, loader);
                Method id = advancement.getMethod(named ? (holder ? "id" : "getId") : (holder ? "comp_1919" : "method_688"));
                String idType = id.getReturnType().getName();
                if (Modifier.isStatic(id.getModifiers()) || !(named ? (idType.equals("net.minecraft.resources.ResourceLocation")
                        || idType.equals("net.minecraft.resources.Identifier")) : idType.equals("net.minecraft.class_2960"))) continue;
                Field player = tracker.getDeclaredField(named ? "player" : "field_13391");
                if (Modifier.isStatic(player.getModifiers()) || !player.getType().getName().equals(named
                        ? "net.minecraft.server.level.ServerPlayer" : "net.minecraft.class_3222") || !player.trySetAccessible()) continue;
                access = new Access(player, id, displayAccess(loader, named, holder, advancement));
                return true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Missing namespace or unknown shape: don't advertise.
            }
        }
        return false;
    }

    private static Display displayAccess(ClassLoader loader, boolean named, boolean holder, Class<?> advancement) {
        try {
            Class<?> display = Class.forName(named ? "net.minecraft.advancements.DisplayInfo" : "net.minecraft.class_185", false, loader);
            Class<?> component = Class.forName(named ? "net.minecraft.network.chat.Component" : "net.minecraft.class_2561", false, loader);
            Method title, desc;
            try {
                title = display.getMethod(named ? "getTitle" : "method_811");
                desc = display.getMethod(named ? "getDescription" : "method_817");
            } catch (NoSuchMethodException olderNamesAbsent) {
                if (!named) throw olderNamesAbsent;
                title = display.getMethod("title");        // 26.3+
                desc = display.getMethod("description");
            }
            Method getter = holder ? null : advancement.getMethod(named ? "getDisplay" : "method_686");
            Method plain = component.getMethod("getString");
            if (Modifier.isStatic(title.getModifiers()) || Modifier.isStatic(desc.getModifiers()) || title.getReturnType() != component || desc.getReturnType() != component || plain.getReturnType() != String.class
                    || (getter != null && getter.getReturnType() != display)) return null;
            return new Display(getter, title, desc, plain);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null; // Optional enrichment; never guess an ID, title or description.
        }
    }

    public static void observe(Object tracker, Object advancement, Object display) {
        Access current = access;
        if (current == null) return;
        try {
            Object player = current.player.get(tracker);
            Object id = current.id.invoke(advancement);
            if (player == null || id == null) return;
            String title = null, description = null;
            Display d = current.display;
            if (d != null) {
                try {
                    if (d.legacyGetter != null) display = d.legacyGetter.invoke(advancement);
                    title = (String) d.plain.invoke(d.title.invoke(display));
                    description = (String) d.plain.invoke(d.description.invoke(display));
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // The verified public ID event does not depend on optional text.
                }
            }
            McsBridgeFabric.onPlayerAdvancement(player, id.toString(), title, description);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Observation must not interfere with the advancement grant.
        }
    }
}
