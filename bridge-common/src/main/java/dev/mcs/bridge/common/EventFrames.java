package dev.mcs.bridge.common;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Protocol-1 event whitelist and bounded plain-text payloads; compatible with Gson 2.2.4. */
public final class EventFrames {
    private EventFrames() {}

    public static boolean isCapability(String capability) {
        return "event_chat".equals(capability) || "event_player_join".equals(capability)
                || "event_player_leave".equals(capability) || "event_player_death".equals(capability)
                || "event_player_advancement".equals(capability);
    }

    public static JsonObject create(String event, JsonObject player, JsonObject details) {
        if (!isCapability("event_" + event) || player == null
                || string(player, "uuid") == null || string(player, "name") == null) return null;
        JsonObject result = new JsonObject();
        result.addProperty("type", "event");
        result.addProperty("event", event);
        result.addProperty("timestamp", System.currentTimeMillis());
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
        if (value == null) return;
        if (value.length() > limit) {
            // UTF-16 clipping must not split a supplementary Unicode character.
            int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
            value = value.substring(0, end);
            result.addProperty("truncated", true);
        }
        target.addProperty(key, value);
    }
}
