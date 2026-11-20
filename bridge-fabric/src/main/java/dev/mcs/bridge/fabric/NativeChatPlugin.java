package dev.mcs.bridge.fabric;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** No MC classloading in the transformer. Inspect the actual result of the optional injection. */
public final class NativeChatPlugin implements IMixinConfigPlugin {
    private static final String SUPPORT = "dev/mcs/bridge/fabric/NativeChatSupport";

    private static final String SERVER = "dev/mcs/bridge/fabric/NativeServerChatSupport";

    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
        if (mixin.equals("dev.mcs.bridge.fabric.mixin.PublicDeathMixin")) {
            NativeDeathSupport.postApply(target, node);
            return;
        }
        if (mixin.equals("dev.mcs.bridge.fabric.mixin.AdvancementMixin")) {
            NativeAdvancementSupport.postApply(target, node);
            return;
        }
        if (!mixin.equals("dev.mcs.bridge.fabric.mixin.PublicChatMixin")) return;
        boolean named = target.equals(NativeChatSupport.NAMED);
        if (!named && !target.equals(NativeChatSupport.INTERMEDIARY)) return;
        String name = named ? NativeChatSupport.NAMED_METHOD : NativeChatSupport.INTERMEDIARY_METHOD;
        String desc = named ? NativeChatSupport.NAMED_DESC : NativeChatSupport.INTERMEDIARY_DESC;
        MethodNode delivery = findMethod(node, name, desc);
        if (!hasHook(node, delivery, SUPPORT, "observe", "(Ljava/lang/Object;Ljava/lang/Object;)V")) return;
        node.interfaces.add(SUPPORT + "$Installed");
        if (!hasHook(node, delivery, SERVER, "delivered", "(Ljava/lang/Object;Ljava/util/function/Predicate;Ljava/lang/Object;)V")) return;
        MethodNode command = findMethod(node, named ? "broadcastChatMessage" : "method_44166",
                named ? NativeServerChatSupport.NAMED_DESC : NativeServerChatSupport.INTER_DESC);
        if (tagDelivery(node, command, delivery)) node.interfaces.add(SERVER + "$Installed");
    }

    /** @ModifyArgs cannot coerce enclosing command arguments across namespaces. Instead wrap
     * just the filter at the exact invoke (receiver, message, filter, player, bound). Unknown
     * overloads, duplicate calls, or missing delivery TAIL => no tag or console capability. */
    private static boolean tagDelivery(ClassNode owner, MethodNode command, MethodNode delivery) {
        if (command == null || (command.access & Opcodes.ACC_STATIC) != 0 || (delivery.access & Opcodes.ACC_PRIVATE) == 0) return false;
        MethodInsnNode invoke = null;
        for (AbstractInsnNode insn : command.instructions) {
            // Local 2 must still be the command source, not a reused argument slot. A
            // primitive here could otherwise turn a soft capability miss into a VerifyError.
            if (insn instanceof VarInsnNode v && v.getOpcode() >= Opcodes.ISTORE && v.getOpcode() <= Opcodes.ASTORE
                    && (v.var == 2 || (v.var == 1 && (v.getOpcode() == Opcodes.LSTORE || v.getOpcode() == Opcodes.DSTORE)))) return false;
            if (insn instanceof MethodInsnNode call && owner.name.equals(call.owner) && delivery.name.equals(call.name)
                    && delivery.desc.equals(call.desc) && (call.getOpcode() == Opcodes.INVOKEVIRTUAL || call.getOpcode() == Opcodes.INVOKESPECIAL)) {
                if (invoke != null) return false;
                invoke = call;
            }
        }
        if (invoke == null) return false;
        int bound = command.maxLocals++, player = command.maxLocals++;
        InsnList tag = new InsnList();
        tag.add(new VarInsnNode(Opcodes.ASTORE, bound));
        tag.add(new VarInsnNode(Opcodes.ASTORE, player));
        tag.add(new VarInsnNode(Opcodes.ALOAD, 2)); // source of the exact, non-static command overload
        tag.add(new VarInsnNode(Opcodes.ALOAD, bound));
        tag.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SERVER, "tag",
                "(Ljava/util/function/Predicate;Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/function/Predicate;", false));
        tag.add(new VarInsnNode(Opcodes.ALOAD, player));
        tag.add(new VarInsnNode(Opcodes.ALOAD, bound));
        command.instructions.insertBefore(invoke, tag); // same stack shape and depth at the invoke
        return true;
    }

    private static boolean hasHook(ClassNode node, MethodNode broadcast, String support, String name, String sig) {
        int hits = 0;
        if (broadcast == null) return false;
        for (AbstractInsnNode insn : broadcast.instructions) {
            if (!(insn instanceof MethodInsnNode call) || !node.name.equals(call.owner)) continue;
            // Handler names are generated by the runtime's Mixin version; check the actual body.
            MethodNode handler = findMethod(node, call.name, call.desc);
            if (handler == null) continue;
            for (AbstractInsnNode body : handler.instructions) {
                if (body instanceof MethodInsnNode emit && support.equals(emit.owner)
                        && emit.name.equals(name) && emit.desc.equals(sig)) {
                    hits++;
                }
            }
        }
        return hits == 1;
    }

    private static MethodNode findMethod(ClassNode node, String name, String desc) {
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) return method;
        }
        return null;
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String target, String mixin) { return true; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
