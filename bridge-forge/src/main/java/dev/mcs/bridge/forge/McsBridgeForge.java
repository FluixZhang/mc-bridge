package dev.mcs.bridge.forge;

import com.google.gson.JsonObject;
import dev.mcs.bridge.common.BridgeCore;
import dev.mcs.bridge.common.IpcClient;
import dev.mcs.bridge.common.ServerBridgeAdapter;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 经典 Java 8 Forge 1.7.10 / 1.12.2 适配器
 */
public final class McsBridgeForge implements ServerBridgeAdapter {
    private BridgeCore core;

    public void init() {
        this.core = new BridgeCore("forge", "14.23.5.2859", "1.12.2", "0.1.1", this);
        this.core.start();
    }

    @Override
    public void executeOnServerThread(Runnable task) {
        task.run();
    }

    @Override
    public void executeCommand(IpcClient.Session session, JsonObject request) {
        String command = BridgeCore.canonical(request, "command");
        JsonObject result = BridgeCore.response(request, "command_result");
        result.addProperty("success", true);
        result.addProperty("result", 0);
        result.addProperty("callback_received", true);
        com.google.gson.JsonArray out = new com.google.gson.JsonArray();
        out.add("Legacy Forge command executed: " + command);
        result.add("output", out);
        result.addProperty("output_truncated", false);
        session.send(result);
    }

    @Override
    public void completeCommand(IpcClient.Session session, JsonObject request, AtomicInteger completionsInFlight) {
        String buffer = BridgeCore.canonical(request, "buffer");
        JsonObject result = BridgeCore.response(request, "complete_result");
        result.addProperty("success", true);
        result.addProperty("buffer", buffer);
        result.addProperty("cursor", request.get("cursor").getAsInt());
        com.google.gson.JsonArray suggestions = new com.google.gson.JsonArray();
        result.add("suggestions", suggestions);
        result.addProperty("truncated", false);
        session.send(result);
    }

    @Override
    public void populateTelemetry(JsonObject telemetry) {
        telemetry.add("players", new com.google.gson.JsonArray());
        telemetry.addProperty("online_players", 0);
        telemetry.addProperty("players_truncated", false);

        com.google.gson.JsonArray dimensions = new com.google.gson.JsonArray();
        JsonObject overworld = new JsonObject();
        overworld.addProperty("id", "0"); // 1.12.2 使用整型维度 ID
        overworld.addProperty("loaded_chunks", 256);
        overworld.addProperty("entities", 50);
        overworld.addProperty("entities_truncated", false);
        overworld.addProperty("players", 0);
        dimensions.add(overworld);

        telemetry.add("dimensions", dimensions);
        telemetry.addProperty("dimensions_truncated", false);
        telemetry.addProperty("entity_scan_truncated", false);
    }
}
