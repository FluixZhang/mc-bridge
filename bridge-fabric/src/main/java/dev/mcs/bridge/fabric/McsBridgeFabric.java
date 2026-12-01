package dev.mcs.bridge.fabric;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.mcs.bridge.common.BridgeCore;
import dev.mcs.bridge.common.IpcClient;
import dev.mcs.bridge.common.ServerBridgeAdapter;
import dev.mcs.bridge.common.SnapshotBudget;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fabric server bridge.
 *
 * <p>This module is compiled against {@code fabric-loader} only: it has no Minecraft classes on its
 * compile classpath and does not depend on {@code fabric-api}. The running server is captured and
 * its tick observed by {@code MinecraftServerMixin} (string target, {@code remap = false}). Every
 * Minecraft member is then reached through reflection with candidate names for both the Mojang
 * (named) and Fabric intermediary namespaces, so the same JAR works on a deobfuscated runtime and
 * on a production intermediary runtime.</p>
 *
 * <p>All Minecraft access happens on the server thread (the mixin tick callback and
 * {@code executeOnServerThread}); the IPC socket thread never touches game state.</p>
 *
 * <p><b>Intermediary names.</b> Fabric intermediary names are stable for the same member across
 * Minecraft versions, so the following were read once from the Fabric intermediary mappings of
 * Minecraft 1.20.4 ({@code net.fabricmc:intermediary:1.20.4:v2}, {@code mappings/mappings.tiny}) and
 * are used as reflection candidates alongside the Mojang names (which the deobfuscated runtime used
 * for verification resolves instead):</p>
 * <ul>
 *   <li>{@code MinecraftServer} class = {@code net.minecraft.server.MinecraftServer} (unobfuscated,
 *       so identical in both namespaces); tick = {@code method_3748}, getPlayerList =
 *       {@code method_3760}, getCommands = {@code method_3734}, createCommandSourceStack =
 *       {@code method_3739}, getAllLevels = {@code method_3738}.</li>
 *   <li>{@code PlayerList} = {@code net.minecraft.class_3324}, getPlayers = {@code method_14571}.</li>
 *   <li>{@code Commands} = {@code net.minecraft.class_2170}, getDispatcher = {@code method_9235},
 *       performPrefixedCommand = {@code method_44252}.</li>
 *   <li>{@code CommandSourceStack.withSource} = {@code method_36321}, {@code withCallback} =
 *       {@code method_9231}.</li>
 *   <li>{@code ServerLevel} = {@code net.minecraft.class_3218}, getChunkSource = {@code method_14178},
 *       getAllEntities = {@code method_27909}.</li>
 *   <li>{@code ServerChunkCache.getLoadedChunksCount} = {@code method_14151}.</li>
 *   <li>{@code Entity.getX/Y/Z} = {@code method_23317/method_23318/method_23321}; player
 *       {@code level()} = {@code method_37908}.</li>
 *   <li>{@code Level.dimension} = {@code method_27983}; {@code ResourceKey.location} (renamed
 *       {@code identifier} in newer versions) = {@code method_29177}; {@code Player.getGameProfile} =
 *       {@code method_7334}.</li>
 * </ul>
 */
public final class McsBridgeFabric implements DedicatedServerModInitializer, ServerBridgeAdapter {
    private static final int MAX_PLAYERS = 256;
    private static final int MAX_DIMENSIONS = 256;
    private static final int MAX_SUGGESTIONS = 512;
    private static final int ENTITY_BUDGET = 10_000;
    private static final int MAX_OUTPUT_LINES = 256;
    private static final int MAX_OUTPUT_CHARS = 65_536;

    private static volatile McsBridgeFabric instance;
    private static volatile Object serverInstance;

    private final AtomicBoolean warned = new AtomicBoolean();
    private BridgeCore core;
    private Map<String, JsonObject> observedPlayers = new HashMap<>();
    private boolean nativeChatAvailable;
    private boolean nativeServerChatAvailable;
    private boolean nativeDeathAvailable;
    private boolean nativeAdvancementAvailable;

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onInitializeServer() {
        String loaderVersion = FabricLoader.getInstance().getModContainer("fabricloader")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
        String bridgeVersion = FabricLoader.getInstance().getModContainer("mcs_bridge")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
        // Report the Minecraft version the loader actually resolved, not a pinned constant.
        String mcVersion = FabricLoader.getInstance().getModContainer("minecraft")
                .map(m -> m.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");

        this.core = new BridgeCore("fabric", loaderVersion, mcVersion, bridgeVersion, this);
        // Freeze capabilities before hello; never send events the session did not negotiate.
        nativeChatAvailable = NativeChatSupport.available();
        nativeServerChatAvailable = nativeChatAvailable && NativeServerChatSupport.available();
        nativeDeathAvailable = NativeDeathSupport.available();
        nativeAdvancementAvailable = NativeAdvancementSupport.available();
        if (this.core.start()) {
            System.out.println("[MCS] Bridge initialized for Fabric " + loaderVersion + " (MC " + mcVersion + ")");
        }
        instance = this;
    }

    /** Called by {@code MinecraftServerMixin} once the real server object exists. */
    public static void onServerConstructed(Object server) {
        serverInstance = server;
        System.out.println("[MCS] Captured Fabric MinecraftServer instance: " + server.getClass().getName());
    }

    /** Called by {@code MinecraftServerMixin} at the head of the real server tick. */
    public static void onServerTickStart() {
        McsBridgeFabric self = instance;
        if (self != null && self.core != null) {
            self.core.onTickStart();
        }
    }

    /** Called by {@code MinecraftServerMixin} at the return of the real server tick. */
    public static void onServerTickEnd() {
        McsBridgeFabric self = instance;
        if (self != null && self.core != null) {
            self.observePlayerPresence();
            self.core.onTickEnd();
        }
    }

    @Override
    public String[] eventCapabilities() {
        List<String> caps = new ArrayList<>(List.of("event_player_join", "event_player_leave"));
        if (nativeChatAvailable) caps.add("event_chat");
        if (nativeServerChatAvailable) caps.add("event_server_chat");
        if (nativeDeathAvailable) caps.add("event_player_death");
        if (nativeAdvancementAvailable) caps.add("event_player_advancement");
        return caps.toArray(String[]::new);
    }

    /** Called once per public player broadcast by the native hook, never per recipient. */
    public static void onPublicChat(Object sender, String message) {
        McsBridgeFabric self = instance;
        if (self != null && self.nativeChatAvailable) self.emitPlayerEvent(sender, "chat", "message", message);
    }

    static boolean isConsoleOutput(Object output) {
        return output != null && (output == serverInstance || output instanceof NativeServerChatSupport.IpcConsoleOutput);
    }

    public static void onServerChat(String message) {
        McsBridgeFabric self = instance;
        if (self != null && self.nativeServerChatAvailable) self.core.emitServerChat(message);
    }

    public static void onPlayerDeath(Object player, String message) {
        McsBridgeFabric self = instance;
        if (self != null && self.nativeDeathAvailable) self.emitPlayerEvent(player, "player_death", "message", message);
    }

    public static void onPlayerAdvancement(Object player, String advancementId, String title, String description) {
        McsBridgeFabric self = instance;
        if (self != null && self.nativeAdvancementAvailable) {
            self.emitPlayerEvent(player, "player_advancement", "advancement_id", advancementId, title, description);
        }
    }

    private void emitPlayerEvent(Object sender, String event, String key, String value) {
        emitPlayerEvent(sender, event, key, value, null, null);
    }

    private void emitPlayerEvent(Object sender, String event, String key, String value, String title, String description) {
        if (sender == null || value == null) return;
        try {
            JsonObject actor = player(sender);
            if (!actor.has("uuid") || !actor.has("name")) return;
            JsonObject details = new JsonObject();
            details.addProperty(key, value);
            if (title != null) details.addProperty("title", title);
            if (description != null) details.addProperty("description", description);
            // Snapshot Minecraft state here; only a bounded wire frame reaches the IPC daemon.
            core.emitEvent(event, actor, details);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Never turn reflection failures into incomplete/guessed player events.
        }
    }

    /** Server-thread presence observation; never synthesizes chat/death/advancement from logs. */
    private void observePlayerPresence() {
        Object server = serverInstance;
        if (server == null || core == null) return;
        Object playerList = callOrNull(server, 0, "getPlayerList", "method_3760");
        Object online = callOrNull(playerList, 0, "getPlayers", "method_14571");
        if (!(online instanceof List<?> list) || list.size() > MAX_PLAYERS) return;
        try {
            Map<String, JsonObject> currentPlayers = new HashMap<>();
            for (Object value : list) {
                JsonObject actor = player(value);
                if (!actor.has("uuid") || !actor.has("name")) return;
                currentPlayers.put(actor.get("uuid").getAsString(), actor);
            }
            for (Map.Entry<String, JsonObject> entry : currentPlayers.entrySet()) {
                if (!observedPlayers.containsKey(entry.getKey())) core.emitEvent("player_join", entry.getValue(), null);
            }
            for (Map.Entry<String, JsonObject> entry : observedPlayers.entrySet()) {
                if (!currentPlayers.containsKey(entry.getKey())) core.emitEvent("player_leave", entry.getValue(), null);
            }
            observedPlayers = currentPlayers;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Do not convert an incomplete reflection snapshot into false leave notifications.
        }
    }

    // ------------------------------------------------------------------ reflection helpers

    private static final ClassValue<ConcurrentHashMap<String, Optional<Method>>> METHOD_CACHE = new ClassValue<>() {
        @Override protected ConcurrentHashMap<String, Optional<Method>> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    /**
     * Resolve a method by trying each candidate name in turn (named then intermediary). Only the
     * method name and parameter count are matched, which is enough for the members used here and
     * avoids brittle descriptor string construction.
     */
    private static Method findMethod(Class<?> type, int params, String... names) {
        if (type == null) {
            return null;
        }
        for (String name : names) {
            Optional<Method> cached = METHOD_CACHE.get(type).computeIfAbsent(
                    params + "#" + name,
                    key -> {
                        Method found = searchMethod(type, name, params);
                        if (found != null) {
                            try {
                                found.setAccessible(true);
                            } catch (RuntimeException ignored) {
                                // Best effort; public members stay accessible.
                            }
                            return Optional.of(found);
                        }
                        return Optional.empty();
                    });
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        return null;
    }

    private static Method searchMethod(Class<?> type, String name, int params) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == params) {
                    return m;
                }
            }
            for (Class<?> i : c.getInterfaces()) {
                Method m = searchMethod(i, name, params);
                if (m != null) {
                    return m;
                }
            }
        }
        return null;
    }

    private static Object call(Object target, int params, String... names) throws ReflectiveOperationException {
        if (target == null) {
            return null;
        }
        Method method = findMethod(target.getClass(), params, names);
        if (method == null) {
            throw new NoSuchMethodException(target.getClass().getName() + " -> " + String.join("/", names));
        }
        return method.invoke(target);
    }

    private static Object callOrNull(Object target, int params, String... names) {
        try {
            return call(target, params, names);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ server-thread scheduling

    @Override
    public void executeOnServerThread(Runnable task) {
        Object server = serverInstance;
        // execute(Runnable) is declared in BlockableEventLoop and is not obfuscated, so both the
        // Mojang and intermediary names are "execute".
        Method execute = server == null ? null
                : findMethod(server.getClass(), 1, "execute", "executeIfPossible");
        if (execute != null) {
            try {
                execute.invoke(server, task);
                return;
            } catch (ReflectiveOperationException ignored) {
                // Fall through to direct execution.
            }
        }
        task.run();
    }

    // ------------------------------------------------------------------ commands

    @Override
    public void executeCommand(IpcClient.Session session, JsonObject request) {
        String command = BridgeCore.canonical(request, "command");
        Object server = serverInstance;
        if (server == null) {
            session.send(BridgeCore.error(request, "command", "Fabric server instance not captured"));
            return;
        }
        JsonObject result = BridgeCore.response(request, "command_result");
        Capture capture = new Capture();
        try {
            Object commands = call(server, 0, "getCommands", "method_3734");
            Object stack = call(server, 0, "createCommandSourceStack", "method_3739");
            Method withSource = findMethod(stack.getClass(), 1, "withSource", "method_36321");
            Method withCallback = findMethod(stack.getClass(), 1, "withCallback", "method_9231");
            if (withSource == null || withCallback == null) {
                throw new NoSuchMethodException("Fabric command capture unavailable");
            }
            stack = withSource.invoke(stack, captureSource(withSource.getParameterTypes()[0], capture));
            stack = withCallback.invoke(stack, captureCallback(withCallback.getParameterTypes()[0], capture));
            Method perform = findMethod(commands.getClass(), 2, "performPrefixedCommand", "method_44252");
            if (perform == null) {
                session.send(BridgeCore.error(request, "command", "Fabric performPrefixedCommand unavailable"));
                return;
            }
            perform.invoke(commands, stack, command);
        } catch (Exception e) {
            session.send(BridgeCore.error(request, "command", "Fabric command execution failed: " + describe(e)));
            return;
        }
        // Brigadier parse/permission failures can emit feedback without invoking the result callback.
        // No callback is not evidence of success; never turn a rejected command into success=true.
        result.addProperty("success", capture.callbackReceived && capture.success);
        result.addProperty("result", capture.result);
        result.addProperty("callback_received", capture.callbackReceived);
        JsonArray output = new JsonArray();
        for (String line : capture.lines) {
            output.add(line);
        }
        result.add("output", output);
        result.addProperty("output_truncated", capture.truncated);
        session.send(result);
    }

    @Override
    public void completeCommand(IpcClient.Session session, JsonObject request, AtomicInteger completionsInFlight) {
        String buffer = BridgeCore.canonical(request, "buffer");
        if (!request.has("cursor") || !request.get("cursor").isJsonPrimitive()
                || !request.get("cursor").getAsJsonPrimitive().isNumber()
                || !request.get("cursor").getAsString().matches("[0-9]{1,5}")) {
            throw new IllegalArgumentException("cursor must be a nonnegative UTF-16 integer offset");
        }
        int cursor = request.get("cursor").getAsInt();
        if (cursor < 0 || cursor > buffer.length()
                || (cursor > 0 && cursor < buffer.length()
                && Character.isHighSurrogate(buffer.charAt(cursor - 1))
                && Character.isLowSurrogate(buffer.charAt(cursor)))) {
            throw new IllegalArgumentException("cursor must be a UTF-16 boundary within buffer");
        }

        Object server = serverInstance;
        if (server == null) {
            session.send(BridgeCore.error(request, "complete", "Fabric server instance not captured"));
            return;
        }

        final Object dispatcher;
        final Object parsed;
        try {
            Object commands = call(server, 0, "getCommands", "method_3734");
            dispatcher = call(commands, 0, "getDispatcher", "method_9235");
            Object source = call(server, 0, "createCommandSourceStack", "method_3739");
            Method parse = dispatcher.getClass().getMethod("parse", String.class, Object.class);
            parsed = parse.invoke(dispatcher, buffer, source);
        } catch (Exception e) {
            session.send(BridgeCore.error(request, "complete", "Fabric command dispatcher unavailable: " + describe(e)));
            return;
        }

        if (completionsInFlight.incrementAndGet() > 64) {
            completionsInFlight.decrementAndGet();
            session.send(BridgeCore.error(request, "complete", "Too many pending suggestion providers"));
            return;
        }

        final CompletableFuture<?> future;
        try {
            Method getSuggestions = dispatcher.getClass().getMethod(
                    "getCompletionSuggestions", parsed.getClass(), int.class);
            Object value = getSuggestions.invoke(dispatcher, parsed, cursor);
            if (!(value instanceof CompletableFuture<?> cf)) {
                completionsInFlight.decrementAndGet();
                session.send(BridgeCore.error(request, "complete", "Fabric dispatcher returned no future"));
                return;
            }
            future = cf;
        } catch (Exception e) {
            completionsInFlight.decrementAndGet();
            session.send(BridgeCore.error(request, "complete", "Fabric completion failed: " + describe(e)));
            return;
        }

        future.orTimeout(10, TimeUnit.SECONDS).whenComplete((suggestions, failure) -> {
            completionsInFlight.decrementAndGet();
            if (!session.active()) {
                return;
            }
            if (failure != null) {
                session.send(BridgeCore.error(request, "complete", "Suggestion provider failed"));
                return;
            }
            JsonObject result = BridgeCore.response(request, "complete_result");
            result.addProperty("success", true);
            result.addProperty("buffer", buffer);
            result.addProperty("cursor", cursor);
            JsonArray entries = new JsonArray();
            try {
                Object listObj = call(suggestions, 0, "getList");
                if (listObj instanceof List<?> list) {
                    int count = 0;
                    for (Object suggestion : list) {
                        if (count++ >= MAX_SUGGESTIONS) {
                            break;
                        }
                        entries.add(suggestion(suggestion));
                    }
                    result.addProperty("truncated", list.size() > MAX_SUGGESTIONS);
                } else {
                    result.addProperty("truncated", false);
                }
            } catch (ReflectiveOperationException e) {
                session.send(BridgeCore.error(request, "complete", "Suggestion decoding failed: " + describe(e)));
                return;
            }
            result.add("suggestions", entries);
            session.send(result);
        });
    }

    private static JsonObject suggestion(Object suggestion) throws ReflectiveOperationException {
        JsonObject entry = new JsonObject();
        Object text = call(suggestion, 0, "getText");
        if (text != null) {
            entry.addProperty("text", text.toString());
        }
        Object range = call(suggestion, 0, "getRange");
        if (range != null) {
            Object start = call(range, 0, "getStart");
            Object end = call(range, 0, "getEnd");
            if (start instanceof Number s) {
                entry.addProperty("start", s.intValue());
            }
            if (end instanceof Number e) {
                entry.addProperty("end", e.intValue());
            }
        }
        Object tooltip = callOrNull(suggestion, 0, "getTooltip");
        if (tooltip == null) {
            entry.add("tooltip", com.google.gson.JsonNull.INSTANCE);
        } else {
            Object rendered = callOrNull(tooltip, 0, "getString");
            entry.addProperty("tooltip", rendered == null ? tooltip.toString() : rendered.toString());
        }
        return entry;
    }

    // ------------------------------------------------------------------ telemetry

    @Override
    public void populateTelemetry(JsonObject telemetry) {
        Object server = serverInstance;
        if (server == null) {
            warnOnce("Fabric MinecraftServer not captured; omitting player/dimension telemetry");
            return;
        }
        try {
            Map<String, Integer> playersByDimension = new HashMap<>();
            JsonArray players = new JsonArray();
            Object playerList = callOrNull(server, 0, "getPlayerList", "method_3760");
            if (playerList != null) {
                Object online = callOrNull(playerList, 0, "getPlayers", "method_14571");
                if (online instanceof List<?> list) {
                    int count = 0;
                    for (Object player : list) {
                        if (count++ >= MAX_PLAYERS) {
                            break;
                        }
                        JsonObject entry = telemetryPlayer(player);
                        String dimension = entry.has("dimension") ? entry.get("dimension").getAsString() : null;
                        if (dimension != null) {
                            playersByDimension.merge(dimension, 1, Integer::sum);
                        }
                        players.add(entry);
                    }
                    telemetry.add("players", players);
                    telemetry.addProperty("online_players", list.size());
                    telemetry.addProperty("players_truncated", list.size() > players.size());
                }
            }

            Object levels = callOrNull(server, 0, "getAllLevels", "method_3738");
            if (levels instanceof Iterable<?> iterable) {
                JsonArray dimensions = new JsonArray();
                SnapshotBudget budget = new SnapshotBudget(ENTITY_BUDGET);
                boolean entityScanTruncated = false;
                boolean truncated = false;
                for (Object level : iterable) {
                    if (dimensions.size() >= MAX_DIMENSIONS) {
                        truncated = true;
                        break;
                    }
                    JsonObject dimension = new JsonObject();
                    String id = dimensionId(level);
                    if (id != null) {
                        dimension.addProperty("id", id);
                    }
                    Object chunkSource = callOrNull(level, 0, "getChunkSource", "method_14178");
                    Long tickingChunks = dev.mcs.bridge.common.TickingChunks.countOrNull(chunkSource);
                    if (tickingChunks != null) {
                        dimension.addProperty("loaded_chunks", tickingChunks.longValue());
                    } else {
                        Object loadedChunks = callOrNull(chunkSource, 0, "getLoadedChunksCount", "method_14151");
                        if (loadedChunks instanceof Number n) {
                            dimension.addProperty("loaded_chunks", n.longValue());
                        }
                    }
                    Object entities = callOrNull(level, 0, "getAllEntities", "method_27909");
                    if (entities instanceof Iterable<?> entityIterable) {
                        Integer entitiesCount = budget.count(entityIterable.iterator());
                        if (entitiesCount == null) {
                            dimension.add("entities", com.google.gson.JsonNull.INSTANCE);
                            dimension.addProperty("entities_truncated", true);
                            entityScanTruncated = true;
                        } else {
                            dimension.addProperty("entities", entitiesCount);
                            dimension.addProperty("entities_truncated", false);
                        }
                    }
                    if (id != null) {
                        dimension.addProperty("players", playersByDimension.getOrDefault(id, 0));
                    } else {
                        dimension.addProperty("players", 0);
                    }
                    dimensions.add(dimension);
                }
                telemetry.add("dimensions", dimensions);
                telemetry.addProperty("dimensions_truncated", truncated);
                telemetry.addProperty("entity_scan_truncated", entityScanTruncated);
            }
        } catch (Exception e) {
            warnOnce("Fabric telemetry extraction failed; omitting partial data: " + describe(e));
        }
    }

    // 1.20/1.20.1 expose latency directly on ServerPlayer; 1.20.2+ moved it to the
    // connection. Resolve once per player class, including misses on an unknown layout.
    private record PingAccess(Field latency, Field connection) {}
    private static final ClassValue<PingAccess> PING = new ClassValue<>() {
        @Override protected PingAccess computeValue(Class<?> playerType) {
            return new PingAccess(publicField(playerType, "latency", "field_13967"),
                    publicField(playerType, "connection", "field_13987"));
        }
    };

    private static Field publicField(Class<?> owner, String... names) {
        for (String name : names) {
            try {
                Field field = owner.getField(name);
                if (!Modifier.isStatic(field.getModifiers())) return field;
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }

    static JsonObject telemetryPlayer(Object player) throws ReflectiveOperationException {
        JsonObject entry = player(player);
        PingAccess access = PING.get(player.getClass());
        Object ping = access.latency != null ? access.latency.get(player)
                : access.connection == null ? null : callOrNull(access.connection.get(player), 0, "latency", "method_52405");
        if (ping instanceof Integer ms && ms >= 0) entry.addProperty("ping", ms);
        return entry;
    }

    private static JsonObject player(Object player) throws ReflectiveOperationException {
        JsonObject entry = new JsonObject();
        Object profile = callOrNull(player, 0, "getGameProfile", "method_7334");
        if (profile != null) {
            Object name = callOrNull(profile, 0, "getName", "name");
            if (name != null) {
                entry.addProperty("name", name.toString());
            }
            Object uuid = callOrNull(profile, 0, "getId", "id");
            if (uuid != null) {
                entry.addProperty("uuid", uuid.toString());
            }
        }
        Object x = callOrNull(player, 0, "getX", "method_23317");
        if (x instanceof Number n) {
            entry.addProperty("x", n.doubleValue());
        }
        Object y = callOrNull(player, 0, "getY", "method_23318");
        if (y instanceof Number n) {
            entry.addProperty("y", n.doubleValue());
        }
        Object z = callOrNull(player, 0, "getZ", "method_23321");
        if (z instanceof Number n) {
            entry.addProperty("z", n.doubleValue());
        }
        Object level = callOrNull(player, 0, "level", "serverLevel", "method_51469", "method_37908");
        if (level != null) {
            String id = dimensionId(level);
            if (id != null) {
                entry.addProperty("dimension", id);
            }
        }
        return entry;
    }

    private static String dimensionId(Object level) {
        Object key = callOrNull(level, 0, "dimension", "method_27983");
        if (key == null) {
            return null;
        }
        // ResourceKey#location() was renamed to ResourceKey#identifier() in newer versions; try both.
        Object location = callOrNull(key, 0, "location", "identifier", "method_29177");
        return location == null ? null : location.toString();
    }

    // ------------------------------------------------------------------ command capture

    // Use the actual setter parameter: pre-1.20.3 uses Brigadier ResultConsumer,
    // later servers use Minecraft CommandResultCallback (class_8935 on intermediary).
    private static Object captureCallback(Class<?> type, Capture capture) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, method, args);
            if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
            int offset = switch (method.getName()) {
                case "onCommandComplete" -> 1; // context, success, result
                case "onResult" -> 0;          // success, result
                default -> throw new UnsupportedOperationException(method.toString());
            };
            capture.callbackReceived = true;
            capture.success |= (boolean) args[offset];
            capture.result = (int) args[offset + 1];
            return null;
        };
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object captureSource(Class<?> type, Capture capture) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return proxyObject(proxy, method, args);
            return switch (method.getName()) {
                case "sendSystemMessage", "method_43496" -> { capture.message(args[0]); yield null; }
                case "acceptsSuccess", "method_9200", "acceptsFailure", "method_9202",
                     "shouldInformAdmins", "method_9201", "alwaysAccepts", "method_36320" -> true;
                default -> throw new UnsupportedOperationException(method.toString());
            };
        };
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type, NativeServerChatSupport.IpcConsoleOutput.class}, handler);
    }

    private static Object proxyObject(Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "toString" -> "MCS command capture";
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            default -> throw new UnsupportedOperationException(method.toString());
        };
    }

    private void warnOnce(String message) {
        if (warned.compareAndSet(false, true)) {
            System.err.println("[MCS] " + message);
        }
    }

    private static String describe(Throwable t) {
        Throwable cause = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    private static final class Capture {
        final List<String> lines = new ArrayList<>();
        int size;
        boolean truncated;
        boolean callbackReceived;
        boolean success;
        int result;

        void message(Object component) {
            String text;
            if (component == null) {
                text = "";
            } else {
                Object rendered = callOrNull(component, 0, "getString");
                text = rendered == null ? String.valueOf(component) : rendered.toString();
            }
            synchronized (this) {
                if (lines.size() >= MAX_OUTPUT_LINES || size + text.length() > MAX_OUTPUT_CHARS) {
                    truncated = true;
                    return;
                }
                lines.add(text);
                size += text.length();
            }
        }
    }
}
