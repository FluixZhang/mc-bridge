package dev.mcs.bridge.forge.modern;

import com.google.gson.*;
import dev.mcs.bridge.common.BridgeCore;
import dev.mcs.bridge.common.IpcClient;
import dev.mcs.bridge.common.ServerBridgeAdapter;
import dev.mcs.bridge.common.SnapshotBudget;
import dev.mcs.bridge.neoforge.chat.PublicChat;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@Mod("mcs_bridge")
public final class McsBridgeForgeModern implements ServerBridgeAdapter {
    private static final Logger LOG = LogUtils.getLogger();
    private BridgeCore core;
    private MinecraftServer server;

    public McsBridgeForgeModern() {
        ForgeEvents.register(this);
    }

    public void started(ServerStartedEvent event) {
        this.server = event.getServer();
        String loaderVersion = ModList.get().getModContainerById("forge")
                .map(m -> m.getModInfo().getVersion().toString())
                .orElse("unknown");
        String bridgeVersion = ModList.get().getModContainerById("mcs_bridge")
                .map(m -> m.getModInfo().getVersion().toString())
                .orElse("unknown");
        // Report the Minecraft version the loader actually resolved, not a pinned constant.
        String mcVersion = ModList.get().getModContainerById("minecraft")
                .map(m -> m.getModInfo().getVersion().toString())
                .orElse("unknown");

        this.core = new BridgeCore("forge", loaderVersion, mcVersion, bridgeVersion, this);
        if (this.core.start()) {
            PublicChat.start(server, this::chat, core::emitServerChat);
            LOG.info("MCS bridge enabled for Forge (protocol 1, version {})", bridgeVersion);
        } else {
            LOG.warn("MCS bridge disabled: environment variables not provided");
        }
    }

    @Override
    public String[] eventCapabilities() {
        return new String[] {"event_chat", "event_server_chat", "event_player_join", "event_player_leave",
                "event_player_death", "event_player_advancement"};
    }

    private void emitPlayerEvent(String kind, ServerPlayer player, JsonObject details) {
        if (core == null || player.level().getServer() != server) return;
        JsonObject actor = new JsonObject();
        actor.addProperty("uuid", player.getUUID().toString());
        actor.addProperty("name", player.getScoreboardName());
        actor.addProperty("dimension", ForgeWorld.dimension(player.level()));
        actor.addProperty("x", player.getX());
        actor.addProperty("y", player.getY());
        actor.addProperty("z", player.getZ());
        core.emitEvent(kind, actor, details);
    }

    private void chat(ServerPlayer player, Component message) {
        JsonObject details = new JsonObject();
        details.addProperty("message", message.getString());
        details.addProperty("message_legacy", legacyText(message));
        emitPlayerEvent("chat", player, details);
    }

    public void joined(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) emitPlayerEvent("player_join", player, null);
    }

    public void left(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) emitPlayerEvent("player_leave", player, null);
    }

    public void died(net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            JsonObject details = new JsonObject();
            if (!ForgeWorld.deaths(player)) return;
            // An external feed is public, not a member of either scoreboard team.
            var team = player.getTeam();
            if (team != null && team.getDeathMessageVisibility() != net.minecraft.world.scores.Team.Visibility.ALWAYS) return;
            Component message = player.getCombatTracker().getDeathMessage();
            details.addProperty("message", message.getString());
            details.addProperty("message_legacy", legacyText(message));
            emitPlayerEvent("player_death", player, details);
        }
    }

    public void advanced(net.minecraftforge.event.entity.player.AdvancementEvent.AdvancementEarnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (!ForgeWorld.advancements(player)) return;
            var display = ForgeApi.display(event);
            if (display == null || !display.shouldAnnounceChat()) return;
            JsonObject details = new JsonObject();
            details.addProperty("advancement_id", ForgeApi.id(event));
            details.addProperty("title", display.getTitle().getString());
            details.addProperty("description", display.getDescription().getString());
            details.addProperty("title_legacy", legacyText(display.getTitle()));
            details.addProperty("description_legacy", legacyText(display.getDescription()));
            emitPlayerEvent("player_advancement", player, details);
        }
    }

    @Override
    public void executeOnServerThread(Runnable task) {
        if (server != null) {
            server.execute(task);
        }
    }

    @Override
    public void executeCommand(IpcClient.Session session, JsonObject request) {
        String command = BridgeCore.canonical(request, "command");
        Capture capture = new Capture();
        JsonObject result = BridgeCore.response(request, "command_result");
        try {
            server.getCommands().performPrefixedCommand(ForgeApi.source(server, capture), command);
        } catch (Exception e) {
            capture.sendSystemMessage(Component.literal("Command exception: " + e.getClass().getSimpleName()));
            capture.success = false;
        }
        result.addProperty("success", capture.callbackReceived && capture.success);
        result.addProperty("result", capture.result);
        result.addProperty("callback_received", capture.callbackReceived);
        JsonArray output = new JsonArray();
        synchronized (capture) {
            capture.lines.forEach(output::add);
        }
        result.add("output", output);
        result.addProperty("output_truncated", capture.truncated);
        session.send(result);
    }

    @Override
    public void completeCommand(IpcClient.Session session, JsonObject request, AtomicInteger completionsInFlight) {
        String buffer = BridgeCore.canonical(request, "buffer");
        if (!request.has("cursor") || !request.get("cursor").isJsonPrimitive() ||
            !request.get("cursor").getAsJsonPrimitive().isNumber() ||
            !request.get("cursor").getAsString().matches("[0-9]{1,5}"))
            throw new IllegalArgumentException("cursor must be a nonnegative UTF-16 integer offset");
        int cursor = request.get("cursor").getAsInt();
        if (cursor < 0 || cursor > buffer.length() ||
            (cursor > 0 && cursor < buffer.length() && Character.isHighSurrogate(buffer.charAt(cursor - 1)) && Character.isLowSurrogate(buffer.charAt(cursor))))
            throw new IllegalArgumentException("cursor must be a UTF-16 boundary within buffer");

        var dispatcher = server.getCommands().getDispatcher();
        var parsed = dispatcher.parse(buffer, ForgeApi.source(server, new Capture()));
        if (completionsInFlight.incrementAndGet() > 64) {
            completionsInFlight.decrementAndGet();
            session.send(BridgeCore.error(request, "complete", "Too many pending suggestion providers"));
            return;
        }

        java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> future;
        try {
            future = dispatcher.getCompletionSuggestions(parsed, cursor);
        } catch (RuntimeException e) {
            completionsInFlight.decrementAndGet();
            throw e;
        }

        future.orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).whenComplete((suggestions, failure) -> {
            completionsInFlight.decrementAndGet();
            if (!session.active()) return;
            if (failure != null) {
                session.send(BridgeCore.error(request, "complete", "Suggestion provider failed"));
                return;
            }
            JsonObject result = BridgeCore.response(request, "complete_result");
            result.addProperty("success", true);
            result.addProperty("buffer", buffer);
            result.addProperty("cursor", cursor);
            JsonArray entries = new JsonArray();
            int count = 0;
            for (var suggestion : suggestions.getList()) {
                if (count++ >= 512) break;
                JsonObject entry = new JsonObject();
                entry.addProperty("text", suggestion.getText());
                entry.addProperty("start", suggestion.getRange().getStart());
                entry.addProperty("end", suggestion.getRange().getEnd());
                if (suggestion.getTooltip() == null) {
                    entry.add("tooltip", JsonNull.INSTANCE);
                } else {
                    entry.addProperty("tooltip", suggestion.getTooltip().getString());
                }
                entries.add(entry);
            }
            result.add("suggestions", entries);
            result.addProperty("truncated", suggestions.getList().size() > 512);
            session.send(result);
        });
    }

    @Override
    public void populateTelemetry(JsonObject telemetry) {
        if (server == null) return;

        JsonArray players = new JsonArray();
        var online = server.getPlayerList().getPlayers();
        for (int i = 0; i < Math.min(256, online.size()); i++) {
            ServerPlayer player = online.get(i);
            JsonObject p = new JsonObject();
            p.addProperty("uuid", player.getUUID().toString());
            p.addProperty("name", player.getScoreboardName());
            p.addProperty("ping", ForgeApi.latency(player));
            p.addProperty("dimension", ForgeWorld.dimension(player.level()));
            p.addProperty("x", player.getX());
            p.addProperty("y", player.getY());
            p.addProperty("z", player.getZ());
            players.add(p);
        }
        telemetry.add("players", players);
        telemetry.addProperty("online_players", online.size());
        telemetry.addProperty("players_truncated", online.size() > players.size());

        JsonArray dimensions = new JsonArray();
        SnapshotBudget entityBudget = new SnapshotBudget(10000);
        boolean entityScanTruncated = false;
        var levels = server.getAllLevels().iterator();
        while (dimensions.size() < 256 && levels.hasNext()) {
            ServerLevel level = levels.next();
            JsonObject d = new JsonObject();
            d.addProperty("id", ForgeWorld.dimension(level));
            d.addProperty("loaded_chunks", dev.mcs.bridge.common.TickingChunks.count(
                    level.getChunkSource(), level.getChunkSource().getLoadedChunksCount()));
            Integer entities = entityBudget.count(level.getAllEntities().iterator());
            if (entities == null) {
                d.add("entities", JsonNull.INSTANCE);
            } else {
                d.addProperty("entities", entities);
            }
            d.addProperty("entities_truncated", entities == null);
            entityScanTruncated |= (entities == null);
            d.addProperty("players", level.players().size());
            dimensions.add(d);
        }
        telemetry.add("dimensions", dimensions);
        telemetry.addProperty("dimensions_truncated", levels.hasNext());
        telemetry.addProperty("entity_scan_truncated", entityScanTruncated);
    }

    private static String legacyText(Component component) {
        StringBuilder out = new StringBuilder();
        component.visit((style, text) -> {
            if (out.length() >= 8192) return java.util.Optional.of(Boolean.TRUE);
            out.append("\u00a7r");
            if (style.getColor() != null) {
                int[] rgb = {0x000000, 0x0000aa, 0x00aa00, 0x00aaaa, 0xaa0000, 0xaa00aa,
                        0xffaa00, 0xaaaaaa, 0x555555, 0x5555ff, 0x55ff55, 0x55ffff,
                        0xff5555, 0xff55ff, 0xffff55, 0xffffff};
                for (int i = 0; i < rgb.length; i++) {
                    if (style.getColor().getValue() == rgb[i]) out.append('\u00a7').append("0123456789abcdef".charAt(i));
                }
            }
            if (style.isBold()) out.append("\u00a7l");
            if (style.isItalic()) out.append("\u00a7o");
            if (style.isUnderlined()) out.append("\u00a7n");
            if (style.isStrikethrough()) out.append("\u00a7m");
            // Click, hover, insertion and obfuscation actions are deliberately not exported.
            out.append(text, 0, Math.min(text.length(), 8192 - Math.min(8192, out.length())));
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        return out.toString();
    }

    public void tick(boolean start) {
        if (core == null) return;
        if (start) {
            core.onTickStart();
        } else {
            core.onTickEnd();
        }
    }

    public void stopping(ServerStoppingEvent event) {
        if (core != null) {
            PublicChat.stop(server);
            core.close();
            core = null;
        }
    }

    static final class Capture implements PublicChat.PanelSource {
        final List<String> lines = new ArrayList<>();
        int size;
        boolean truncated, callbackReceived, success;
        int result;

        @Override
        public synchronized void sendSystemMessage(Component message) {
            String text = message.getString();
            if (lines.size() >= 256 || size + text.length() > 65536) {
                truncated = true;
                return;
            }
            lines.add(text);
            size += text.length();
        }

        @Override public boolean acceptsSuccess() { return true; }
        @Override public boolean acceptsFailure() { return true; }
        @Override public boolean shouldInformAdmins() { return false; }
    }
}
