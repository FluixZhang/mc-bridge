package dev.mcs.bridge.forge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.mcs.bridge.legacy.LegacyBridgeCore;
import dev.mcs.bridge.legacy.LegacyIpcClient;
import dev.mcs.bridge.legacy.LegacyReflection;
import dev.mcs.bridge.legacy.LegacyServerAdapter;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Legacy Forge 1.12.2 adapter.
 *
 * <p>Forge 1.12.2 predates Brigadier and runs Minecraft with Searge (SRG) member
 * names at runtime, so this adapter reaches the server through reflection. Every
 * SRG name below was read from the official Forge 1.12.2 MCP SRG mappings
 * ({@code de.oceanlabs.mcp:mcp:1.12.2:srg}, file {@code joined.srg}) — SRG names
 * are stable for the same member:</p>
 * <ul>
 *   <li>{@code MinecraftServer.getCommandManager()} = {@code func_175582_h}</li>
 *   <li>{@code ICommandManager.executeCommand(ICommandSender,String)} = {@code func_71556_a}</li>
 *   <li>{@code ICommandManager.getTabCompletions(ICommandSender,String,BlockPos)} = {@code func_180524_a}</li>
 *   <li>{@code MinecraftServer.getPlayerList()} = {@code func_184103_al}</li>
 *   <li>{@code PlayerList.getPlayers()} = {@code func_181057_v}</li>
 *   <li>{@code MinecraftServer.worlds} = {@code field_71305_c}</li>
 *   <li>{@code WorldServer.getChunkProvider()} = {@code func_72863_F}</li>
 *   <li>{@code ChunkProviderServer.getLoadedChunkCount()} = {@code func_73152_e}</li>
 *   <li>{@code World.loadedEntityList} = {@code field_72996_f}</li>
 *   <li>{@code Entity.getName()} = {@code func_70005_c_}, {@code getUniqueID()} = {@code func_110124_au}</li>
 *   <li>{@code Entity.posX/Y/Z} = {@code field_70165_t/field_70163_u/field_70161_v}, {@code dimension} = {@code field_71093_bK}</li>
 *   <li>{@code EntityPlayerMP.ping} = {@code field_71138_i}</li>
 *   <li>{@code World.provider} = {@code field_73011_w}, {@code WorldProvider.getDimension()} = {@code func_76557_i}</li>
 *   <li>{@code ITextComponent.getUnformattedText()} = {@code func_150260_c}</li>
 * </ul>
 *
 * <p>No value is ever fabricated: any member that cannot be resolved is omitted
 * from the snapshot and a one-time warning is logged.</p>
 */
public final class McsBridgeForge implements LegacyServerAdapter {
    private static final int MAX_PLAYERS = 256;
    private static final int MAX_DIMENSIONS = 256;
    private static final int MAX_SUGGESTIONS = 512;
    private static final int MAX_OUTPUT_LINES = 256;
    private static final int MAX_OUTPUT_CHARS = 65_536;

    private static volatile Object serverInstance;

    private final AtomicBoolean warned = new AtomicBoolean();
    private final ConcurrentLinkedQueue<Runnable> pendingTasks = new ConcurrentLinkedQueue<Runnable>();
    private BridgeCoreHolder core;

    /** Small holder so the field type stays independent of the Java 8 core. */
    static final class BridgeCoreHolder {
        final LegacyBridgeCore core;

        BridgeCoreHolder(LegacyBridgeCore core) {
            this.core = core;
        }
    }

    public void setServer(Object server) {
        serverInstance = server;
    }

    public void init(String loaderVersion, String mcVersion, String bridgeVersion) {
        LegacyBridgeCore created = new LegacyBridgeCore("forge", loaderVersion, mcVersion, bridgeVersion, this);
        if (created.start()) {
            this.core = new BridgeCoreHolder(created);
            System.out.println("[MCS] Bridge initialized for Forge " + loaderVersion + " (MC " + mcVersion + ")");
        }
    }

    public void shutdown() {
        BridgeCoreHolder holder = core;
        core = null;
        if (holder != null) holder.core.close();
    }

    /** Called from the real server tick on the server thread. */
    public void onServerTick(boolean start) {
        BridgeCoreHolder holder = core;
        if (holder == null) return;
        if (start) {
            holder.core.onTickStart();
        } else {
            Runnable task;
            while ((task = pendingTasks.poll()) != null) {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    System.err.println("[MCS] Scheduled bridge task failed: " + e);
                }
            }
            holder.core.onTickEnd();
        }
    }

    @Override
    public String[] eventCapabilities() {
        return new String[] {"event_chat", "event_player_join", "event_player_leave", "event_player_death", "event_player_advancement"};
    }

    public void forwardEvent(String kind, Object event) {
        dev.mcs.bridge.legacy.LegacyPlayerEvents.forward(core == null ? null : core.core, kind, event);
    }

    @Override
    public void executeOnServerThread(Runnable task) {
        // No reliable cross-version addScheduledTask in 1.7.10/1.12.2, so the
        // bridge drains its own queue on the real server tick.
        pendingTasks.add(task);
    }

    // ------------------------------------------------------------------ commands

    @Override
    public void executeCommand(LegacyIpcClient.Session session, JsonObject request) {
        String command = LegacyBridgeCore.canonical(request, "command");
        Object server = serverInstance;
        if (server == null) {
            session.send(LegacyBridgeCore.error(request, "command", "Forge server instance not captured"));
            return;
        }
        JsonObject result = LegacyBridgeCore.response(request, "command_result");
        Capture capture = new Capture();
        try {
            // MinecraftServer.getCommandManager(): func_175582_h (Forge 1.12.2 SRG).
            Object manager = LegacyReflection.call(server, 0, "func_175582_h", "getCommandManager");
            Object sender = captureSender(capture);
            if (sender == null) sender = server;
            // ICommandManager.executeCommand(ICommandSender,String): func_71556_a (Forge 1.12.2 SRG).
            Method execute = LegacyReflection.findMethod(manager.getClass(), 2, "func_71556_a", "executeCommand");
            if (execute == null) {
                session.send(LegacyBridgeCore.error(request, "command", "Forge executeCommand unavailable"));
                return;
            }
            Object value = execute.invoke(manager, sender, command);
            result.addProperty("success", true);
            result.addProperty("result", value instanceof Number ? ((Number) value).intValue() : 0);
            result.addProperty("callback_received", capture.callbackReceived);
        } catch (Exception e) {
            session.send(LegacyBridgeCore.error(request, "command", "Forge command execution failed: " + LegacyReflection.describe(e)));
            return;
        }
        JsonArray output = new JsonArray();
        for (String line : capture.lines) {
            output.add(new JsonPrimitive(line));
        }
        result.add("output", output);
        result.addProperty("output_truncated", capture.truncated);
        session.send(result);
    }

    @Override
    public void completeCommand(LegacyIpcClient.Session session, JsonObject request, AtomicInteger completionsInFlight) {
        String buffer = LegacyBridgeCore.canonical(request, "buffer");
        int cursor = request.has("cursor") && request.get("cursor").isJsonPrimitive()
                && request.get("cursor").getAsJsonPrimitive().isNumber()
                ? request.get("cursor").getAsInt() : buffer.length();
        if (cursor < 0 || cursor > buffer.length()) {
            throw new IllegalArgumentException("cursor must be a UTF-16 boundary within buffer");
        }
        Object server = serverInstance;
        if (server == null) {
            session.send(LegacyBridgeCore.error(request, "complete", "Forge server instance not captured"));
            return;
        }
        JsonObject result = LegacyBridgeCore.response(request, "complete_result");
        result.addProperty("success", true);
        result.addProperty("buffer", buffer);
        result.addProperty("cursor", cursor);
        JsonArray suggestions = new JsonArray();
        try {
            Object manager = LegacyReflection.call(server, 0, "func_175582_h", "getCommandManager");
            // ICommandManager.getTabCompletions(ICommandSender,String,BlockPos): func_180524_a (Forge 1.12.2 SRG).
            Method completions = LegacyReflection.findMethod(manager.getClass(), 3, "func_180524_a", "getTabCompletions");
            if (completions != null) {
                Object list = completions.invoke(manager, server, buffer, null);
                if (list instanceof List<?>) {
                    List<?> candidates = (List<?>) list;
                    String prefix = currentToken(buffer, cursor);
                    int start = cursor - prefix.length();
                    int count = 0;
                    for (Object candidate : candidates) {
                        if (count++ >= MAX_SUGGESTIONS) break;
                        JsonObject entry = new JsonObject();
                        entry.addProperty("text", String.valueOf(candidate));
                        entry.addProperty("start", start);
                        entry.addProperty("end", cursor);
                        entry.add("tooltip", com.google.gson.JsonNull.INSTANCE);
                        suggestions.add(entry);
                    }
                    result.addProperty("truncated", candidates.size() > MAX_SUGGESTIONS);
                } else {
                    result.addProperty("truncated", false);
                }
            } else {
                result.addProperty("truncated", false);
            }
        } catch (Exception e) {
            session.send(LegacyBridgeCore.error(request, "complete", "Forge completion failed: " + LegacyReflection.describe(e)));
            return;
        }
        result.add("suggestions", suggestions);
        session.send(result);
    }

    private static String currentToken(String buffer, int cursor) {
        int start = cursor;
        while (start > 0 && !Character.isWhitespace(buffer.charAt(start - 1))) {
            start--;
        }
        return buffer.substring(start, cursor);
    }

    // ------------------------------------------------------------------ telemetry

    @Override
    public void populateTelemetry(JsonObject telemetry) {
        Object server = serverInstance;
        if (server == null) {
            warnOnce("Forge MinecraftServer not captured; omitting player/dimension telemetry");
            return;
        }
        try {
            Map<Integer, Integer> playersByDimension = new HashMap<Integer, Integer>();
            JsonArray players = new JsonArray();
            // MinecraftServer.getPlayerList(): func_184103_al (Forge 1.12.2 SRG).
            Object playerList = LegacyReflection.callOrNull(server, 0, "func_184103_al", "getPlayerList");
            if (playerList != null) {
                // PlayerList.getPlayers(): func_181057_v (Forge 1.12.2 SRG).
                Object online = LegacyReflection.callOrNull(playerList, 0, "func_181057_v", "getPlayers");
                if (online instanceof List<?>) {
                    List<?> list = (List<?>) online;
                    int count = 0;
                    for (Object player : list) {
                        if (count++ >= MAX_PLAYERS) break;
                        JsonObject entry = player(player);
                        if (entry.has("dimension")) {
                            playersByDimension.merge(entry.get("dimension").getAsInt(), 1, new java.util.function.BiFunction<Integer, Integer, Integer>() {
                                public Integer apply(Integer a, Integer b) {
                                    return Integer.valueOf(a + b);
                                }
                            });
                        }
                        players.add(entry);
                    }
                    telemetry.add("players", players);
                    telemetry.addProperty("online_players", list.size());
                    telemetry.addProperty("players_truncated", list.size() > players.size());
                }
            }

            // Forge unloads dimensions that have no players and do not need to keep their
            // spawn loaded, so MinecraftServer.worlds (field_71305_c) only lists the worlds
            // currently in memory. Enumerate the registered dimensions through Forge's
            // DimensionManager so the nether/end are not silently missing, and read live
            // chunk/entity data only for the dimensions that are actually loaded.
            Integer[] registered = registeredDimensions();
            if (registered != null) {
                JsonArray dimensions = new JsonArray();
                boolean truncated = false;
                for (Integer id : registered) {
                    if (id == null) continue;
                    if (dimensions.size() >= MAX_DIMENSIONS) {
                        truncated = true;
                        break;
                    }
                    dimensions.add(dimension(id.intValue(), loadedWorld(id.intValue()), playersByDimension));
                }
                telemetry.add("dimensions", dimensions);
                telemetry.addProperty("dimensions_truncated", truncated);
                telemetry.addProperty("entity_scan_truncated", false);
            } else {
                // DimensionManager unavailable: fall back to the loaded worlds array.
                List<Object> worlds = LegacyReflection.asList(LegacyReflection.fieldOrNull(server, "field_71305_c", "worlds"));
                if (worlds != null) {
                    JsonArray dimensions = new JsonArray();
                    boolean truncated = false;
                    for (Object level : worlds) {
                        if (dimensions.size() >= MAX_DIMENSIONS) {
                            truncated = true;
                            break;
                        }
                        Integer id = dimensionId(level);
                        if (id == null) continue;
                        dimensions.add(dimension(id.intValue(), level, playersByDimension));
                    }
                    telemetry.add("dimensions", dimensions);
                    telemetry.addProperty("dimensions_truncated", truncated);
                    telemetry.addProperty("entity_scan_truncated", false);
                }
            }
        } catch (Exception e) {
            warnOnce("Forge telemetry extraction failed; omitting partial data: " + LegacyReflection.describe(e));
        }
    }

    private static JsonObject player(Object player) {
        JsonObject entry = new JsonObject();
        // Entity.getName(): func_70005_c_ (Forge 1.12.2 SRG).
        Object name = LegacyReflection.callOrNull(player, 0, "func_70005_c_", "getName");
        if (name != null) entry.addProperty("name", name.toString());
        // Entity.getUniqueID(): func_110124_au (Forge 1.12.2 SRG).
        Object uuid = LegacyReflection.callOrNull(player, 0, "func_110124_au", "getUniqueID");
        if (uuid != null) entry.addProperty("uuid", uuid.toString());
        // Entity.posX/posY/posZ: field_70165_t / field_70163_u / field_70161_v (Forge 1.12.2 SRG).
        Object x = LegacyReflection.fieldOrNull(player, "field_70165_t", "posX");
        if (x instanceof Number) entry.addProperty("x", ((Number) x).doubleValue());
        Object y = LegacyReflection.fieldOrNull(player, "field_70163_u", "posY");
        if (y instanceof Number) entry.addProperty("y", ((Number) y).doubleValue());
        Object z = LegacyReflection.fieldOrNull(player, "field_70161_v", "posZ");
        if (z instanceof Number) entry.addProperty("z", ((Number) z).doubleValue());
        // Entity.dimension: field_71093_bK (Forge 1.12.2 SRG).
        Object dimension = LegacyReflection.fieldOrNull(player, "field_71093_bK", "dimension");
        if (dimension instanceof Number) entry.addProperty("dimension", ((Number) dimension).intValue());
        // EntityPlayerMP.ping: field_71138_i (Forge 1.12.2 SRG).
        Object ping = LegacyReflection.fieldOrNull(player, "field_71138_i", "ping");
        if (ping instanceof Number) entry.addProperty("ping", ((Number) ping).intValue());
        return entry;
    }

    /** Registered dimension ids from Forge's {@code DimensionManager}, or null when unavailable. */
    private static Integer[] registeredDimensions() {
        try {
            Class<?> manager = Class.forName("net.minecraftforge.common.DimensionManager");
            // getStaticDimensionIDs() lists every registered dimension; getIDs() only lists
            // the worlds currently in memory, so it would hide an unloaded nether/end.
            Method getIds = LegacyReflection.findMethod(manager, 0, "getStaticDimensionIDs", "getIDs");
            if (getIds == null) return null;
            Object value = getIds.invoke(null);
            if (!(value instanceof Object[])) return null;
            Object[] raw = (Object[]) value;
            Integer[] ids = new Integer[raw.length];
            for (int i = 0; i < raw.length; i++) {
                ids[i] = raw[i] instanceof Number ? Integer.valueOf(((Number) raw[i]).intValue()) : null;
            }
            return ids;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The loaded WorldServer for a dimension id, or null. Never force-loads the dimension. */
    private static Object loadedWorld(int id) {
        try {
            Class<?> manager = Class.forName("net.minecraftforge.common.DimensionManager");
            // DimensionManager.getWorld(int) delegates to getWorld(id, false) and has no side effect.
            Method getWorld = LegacyReflection.findMethod(manager, 1, "getWorld");
            if (getWorld == null) return null;
            return getWorld.invoke(null, Integer.valueOf(id));
        } catch (Throwable t) {
            return null;
        }
    }

    private static JsonObject dimension(int id, Object level, Map<Integer, Integer> playersByDimension) {
        JsonObject dimension = new JsonObject();
        dimension.addProperty("id", Integer.toString(id));
        if (level != null) {
            // WorldServer.getChunkProvider(): func_72863_F (Forge 1.12.2 SRG).
            Object provider = LegacyReflection.callOrNull(level, 0, "func_72863_F", "getChunkProvider");
            // ChunkProviderServer.getLoadedChunkCount(): func_73152_e (Forge 1.12.2 SRG).
            Object loadedChunks = LegacyReflection.callOrNull(provider, 0, "func_73152_e", "getLoadedChunkCount");
            if (loadedChunks instanceof Number) {
                dimension.addProperty("loaded_chunks", ((Number) loadedChunks).longValue());
            }
            // World.loadedEntityList: field_72996_f (Forge 1.12.2 SRG).
            Object entities = LegacyReflection.fieldOrNull(level, "field_72996_f", "loadedEntityList");
            if (entities instanceof List<?>) {
                dimension.addProperty("entities", ((List<?>) entities).size());
                dimension.addProperty("entities_truncated", false);
            }
        }
        // Chunk/entity data is omitted for a registered but unloaded dimension; a zero
        // player count is still exact because a dimension with players cannot unload.
        Integer count = playersByDimension.get(Integer.valueOf(id));
        dimension.addProperty("players", count == null ? 0 : count.intValue());
        return dimension;
    }

    private static Integer dimensionId(Object level) {
        // World.provider: field_73011_w (Forge 1.12.2 SRG).
        Object provider = LegacyReflection.fieldOrNull(level, "field_73011_w", "provider");
        if (provider == null) return null;
        // 1.12.2 removed WorldProvider#getDimension(); the no-arg int method at
        // func_76557_i is getMoonPhase, not the dimension. A dimension is
        // identified by DimensionType#getId() (func_186058_p -> func_186068_a).
        Object dimType = LegacyReflection.callOrNull(provider, 0, "func_186058_p", "getDimensionType");
        Object typeId = dimType == null ? null : LegacyReflection.callOrNull(dimType, 0, "func_186068_a", "getId");
        return typeId instanceof Number ? Integer.valueOf(((Number) typeId).intValue()) : null;
    }

    // ------------------------------------------------------------------ command capture

    private static Object captureSender(final Capture capture) {
        try {
            Class<?> senderClass = Class.forName("net.minecraft.command.ICommandSender");
            InvocationHandler handler = new InvocationHandler() {
                public Object invoke(Object proxy, Method method, Object[] args) {
                    String name = method.getName();
                    if (name.equals("func_145747_a") || name.equals("sendMessage") || name.equals("addChatMessage")) {
                        if (args != null && args.length > 0) capture.message(args[0]);
                        return null;
                    }
                    if (name.equals("func_70005_c_") || name.equals("getName") || name.equals("getCommandSenderName")) {
                        return "MCS";
                    }
                    if (name.equals("func_70003_b") || name.equals("canUseCommand") || name.equals("canCommandSenderUseCommand")) {
                        return Boolean.TRUE;
                    }
                    if (name.equals("func_174792_t_") || name.equals("sendCommandFeedback")) {
                        return Boolean.TRUE;
                    }
                    if (name.equals("toString")) return "MCS command capture";
                    if (name.equals("hashCode")) return Integer.valueOf(System.identityHashCode(proxy));
                    if (name.equals("equals")) return Boolean.valueOf(proxy == args[0]);
                    return LegacyReflection.defaultFor(method.getReturnType());
                }
            };
            return Proxy.newProxyInstance(McsBridgeForge.class.getClassLoader(), new Class<?>[]{senderClass}, handler);
        } catch (Throwable t) {
            return null;
        }
    }

    private void warnOnce(String message) {
        if (warned.compareAndSet(false, true)) {
            System.err.println("[MCS] " + message);
        }
    }

    private static final class Capture {
        final List<String> lines = new ArrayList<String>();
        int size;
        boolean truncated;
        boolean callbackReceived;

        void message(Object component) {
            String text = component == null ? "" : String.valueOf(
                    LegacyReflection.callOrNull(component, 0, "func_150260_c", "getUnformattedText", "getString"));
            synchronized (this) {
                if (lines.size() >= MAX_OUTPUT_LINES || size + text.length() > MAX_OUTPUT_CHARS) {
                    truncated = true;
                    return;
                }
                lines.add(text);
                size += text.length();
                callbackReceived = true;
            }
        }
    }
}
