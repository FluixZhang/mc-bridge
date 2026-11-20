import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ResultConsumer;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.mcs.bridge.common.IpcClient;
import dev.mcs.bridge.fabric.McsBridgeFabric;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;


/** Run with Java 17, release JAR, Loader, Gson and vanilla 1.20.1's Brigadier 1.1.8 on the classpath.
 * Real Brigadier dispatch and result callback; only the intermediary-facing Minecraft members are stand-ins. */
public class LegacyCommandProbe {
    public interface Output { void method_43496(Text value); boolean method_9200(); }
    public record Text(String getString) {}
    public static class Stack {
        Output output;
        ResultConsumer<Stack> callback;
        public Stack method_36321(Output value) { output = value; return this; }
        public Stack method_9231(ResultConsumer<Stack> value) { callback = value; return this; }
    }
    public static class Server {
        final CommandDispatcher<Stack> dispatcher = new CommandDispatcher<>();
        public Server() {
            dispatcher.setConsumer((ctx, success, result) -> ctx.getSource().callback.onCommandComplete(ctx, success, result));
            dispatcher.register(com.mojang.brigadier.builder.LiteralArgumentBuilder.<Stack>literal("list").executes(ctx -> {
                if (ctx.getSource().output.method_9200()) ctx.getSource().output.method_43496(new Text("0 players"));
                return 0;
            }));
        }
        public Stack method_3739() { return new Stack(); }
        public Server method_3734() { return this; }
        public int method_44252(Stack stack, String command) {
            try { return dispatcher.execute(command, stack); }
            catch (CommandSyntaxException e) { stack.output.method_43496(new Text("parse rejected")); return 0; }
        }
    }
    private static Field field(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name); f.setAccessible(true); return f;
    }
    public static void main(String[] args) throws Exception {
        McsBridgeFabric adapter = new McsBridgeFabric();
        McsBridgeFabric.onServerConstructed(new Server());
        try (IpcClient ipc = new IpcClient("/unused", new JsonObject(), (s, r) -> {}, () -> null)) {
            IpcClient.Session session = ipc.new Session();
            field(IpcClient.class, "current").set(ipc, session);
            field(session.getClass(), "negotiated").setBoolean(session, true);
            BlockingQueue<?> frames = (BlockingQueue<?>) field(session.getClass(), "outgoing").get(session);
            for (boolean valid : new boolean[]{true, false}) {
                JsonObject request = new JsonObject();
                request.addProperty("command", valid ? "list" : "missing-command");
                adapter.executeCommand(session, request);
                JsonObject result = JsonParser.parseString(StandardCharsets.UTF_8.decode((ByteBuffer)frames.remove()).toString()).getAsJsonObject();
                if (result.get("success").getAsBoolean() != valid || result.get("callback_received").getAsBoolean() != valid
                        || result.get("result").getAsInt() != 0 || !result.getAsJsonArray("output").get(0).getAsString().equals(valid ? "0 players" : "parse rejected"))
                    throw new AssertionError(result);
            }
        }
        System.out.println("PASS: Brigadier zero-result success and zero-result rejection; intermediary feedback captured");
    }
}
