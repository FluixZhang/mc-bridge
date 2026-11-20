package dev.mcs.bridge.fabric;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Exercise fail-closed transformer decisions without loading Minecraft or applying Mixin. */
final class FabricChatTransformProbe {
    private static final String CHAT = "dev/mcs/bridge/fabric/NativeChatSupport";
    private static final String SERVER = "dev/mcs/bridge/fabric/NativeServerChatSupport";

    static void run() {
        for (String shape : new String[]{"supported", "missing-console-tail", "missing-call", "two-calls", "reused-source-slot"}) {
            ClassNode owner = new ClassNode();
            owner.name = NativeChatSupport.NAMED.replace('.', '/');
            MethodNode delivery = add(owner, Opcodes.ACC_PRIVATE, "broadcastChatMessage", NativeChatSupport.NAMED_DESC);
            MethodNode command = add(owner, Opcodes.ACC_PUBLIC, "broadcastChatMessage", NativeServerChatSupport.NAMED_DESC);
            command.maxLocals = 4;
            MethodNode handler = add(owner, Opcodes.ACC_PRIVATE, "handler", "()V");
            call(delivery, owner.name, handler);
            handler.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, CHAT, "observe", "(Ljava/lang/Object;Ljava/lang/Object;)V", false));
            if (!shape.equals("missing-console-tail")) handler.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, SERVER, "delivered",
                    "(Ljava/lang/Object;Ljava/util/function/Predicate;Ljava/lang/Object;)V", false));
            if (shape.equals("reused-source-slot")) command.instructions.add(new VarInsnNode(Opcodes.ISTORE, 2));
            if (!shape.equals("missing-call")) call(command, owner.name, delivery);
            if (shape.equals("two-calls")) call(command, owner.name, delivery);
            new NativeChatPlugin().postApply(NativeChatSupport.NAMED, owner, "dev.mcs.bridge.fabric.mixin.PublicChatMixin", null);
            int tags = 0;
            for (AbstractInsnNode i : command.instructions) if (i instanceof MethodInsnNode m && SERVER.equals(m.owner) && "tag".equals(m.name)) tags++;
            boolean supported = shape.equals("supported");
            if (!owner.interfaces.contains(CHAT + "$Installed") || owner.interfaces.contains(SERVER + "$Installed") != supported
                    || tags != (supported ? 1 : 0)) throw new AssertionError(shape);
        }
    }

    private static MethodNode add(ClassNode owner, int access, String name, String desc) {
        MethodNode method = new MethodNode(access, name, desc, null, null);
        owner.methods.add(method);
        return method;
    }

    private static void call(MethodNode method, String owner, MethodNode target) {
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, target.name, target.desc, false));
    }
}
