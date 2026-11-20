package dev.mcs.bridge.common;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Protocol-1 event whitelist and bounded plain-text payloads; compatible with Gson 2.2.4. */
public final class EventFrames {
    private EventFrames() {}

    public static boolean isCapability(String capability) {
        return "event_server_chat".equals(capability) || isPlayerCapability(capability);
    }

    private static boolean isPlayerCapability(String capability) {
        return "event_chat".equals(capability) || "event_player_join".equals(capability)
                || "event_player_leave".equals(capability) || "event_player_death".equals(capability)
                || "event_player_advancement".equals(capability);
    }

    /** Commands are not delivery receipts. Called only from an observed server /say broadcast. */
    public static JsonObject serverChat(String message) {
        if (message == null || message.isEmpty()) return null;
        JsonObject frame = envelope("chat");
        frame.addProperty("source", "server");
        putBounded(frame, "message", message, 4096, frame);
        return frame;
    }

    private static JsonObject envelope(String event) {
        JsonObject frame = new JsonObject();
        frame.addProperty("type", "event");
        frame.addProperty("event", event);
        frame.addProperty("timestamp", System.currentTimeMillis());
        return frame;
    }

    public static JsonObject create(String event, JsonObject player, JsonObject details) {
        if (!isPlayerCapability("event_" + event) || player == null
                || string(player, "uuid") == null || string(player, "name") == null) return null;
        JsonObject result = envelope(event);
        JsonObject actor = new JsonObject();
        copy(player, actor, "uuid", 128, result);
        copy(player, actor, "name", 128, result);
        copy(player, actor, "dimension", 256, result);
        for (String axis : new String[] {"x", "y", "z"}) {
            JsonElement value = player.get(axis);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                double coordinate = value.getAsDouble();
                if (!Double.isInfinite(coordinate) && !Double.isNaN(coordinate)) actor.addProperty(axis, coordinate);
            }
        }
        result.add("player", actor);
        if ("chat".equals(event) || "player_death".equals(event)) {
            if (string(details, "message") == null) return null;
            copy(details, result, "message", 4096, result);
            copy(details, result, "message_legacy", 4096, result);
        } else if ("player_advancement".equals(event)) {
            if (string(details, "advancement_id") == null) return null;
            copy(details, result, "advancement_id", 256, result);
            copy(details, result, "title", 4096, result);
            copy(details, result, "description", 4096, result);
            copy(details, result, "title_legacy", 4096, result);
            copy(details, result, "description_legacy", 4096, result);
        }
        return result;
    }

    private static String string(JsonObject source, String key) {
        JsonElement value = source == null ? null : source.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static void copy(JsonObject source, JsonObject target, String key, int limit, JsonObject result) {
        String value = string(source, key);
        if (value != null) putBounded(target, key, value, limit, result);
    }

    private static void putBounded(JsonObject target, String key, String value, int limit, JsonObject result) {
        if (value.length() > limit) {
            // UTF-16 clipping must not split a supplementary Unicode character.
            int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
            value = value.substring(0, end);
            result.addProperty("truncated", true);
        }
        target.addProperty(key, value);
    }
}
