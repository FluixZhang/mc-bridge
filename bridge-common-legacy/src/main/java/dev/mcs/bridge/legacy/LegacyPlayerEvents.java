package dev.mcs.bridge.legacy;

import com.google.gson.JsonObject;
import java.lang.reflect.Method;

/** SRG/MCP event extraction without linking Minecraft classes at compile time. */
public final class LegacyPlayerEvents {
    private LegacyPlayerEvents() {}

    public static void forward(LegacyBridgeCore core, String kind, Object event) {
        if (core == null || event == null) return;
        try {
            if (Boolean.TRUE.equals(LegacyReflection.callOrNull(event, 0, "isCanceled"))) return;
            Object player = LegacyReflection.callOrNull(event, 0, "getPlayer", "getEntityPlayer", "getEntityLiving");
            if (player == null) player = LegacyReflection.fieldOrNull(event, "player", "entityLiving");
            if (!isServerPlayer(player)) return;
            Object uuid = LegacyReflection.callOrNull(player, 0, "func_110124_au", "getUniqueID");
            Object name = LegacyReflection.callOrNull(player, 0, "func_70005_c_", "getName", "getCommandSenderName");
            if (uuid == null || name == null) return;
            JsonObject actor = new JsonObject();
            actor.addProperty("uuid", uuid.toString());
            actor.addProperty("name", name.toString());
            Object dimension = LegacyReflection.fieldOrNull(player, "field_71093_bK", "dimension");
            if (dimension != null) actor.addProperty("dimension", dimension.toString());
            String[] axes = {"x", "y", "z"};
            String[] fields = {"field_70165_t", "field_70163_u", "field_70161_v"};
            String[] named = {"posX", "posY", "posZ"};
            for (int i = 0; i < 3; i++) {
                Object value = LegacyReflection.fieldOrNull(player, fields[i], named[i]);
                if (value instanceof Number) actor.addProperty(axes[i], (Number) value);
            }
            JsonObject details = new JsonObject();
            if ("chat".equals(kind)) {
                Object message = LegacyReflection.callOrNull(event, 0, "getMessage");
                if (message == null) message = LegacyReflection.fieldOrNull(event, "message");
                if (!(message instanceof String)) return;
                details.addProperty("message", (String) message);
            } else if ("player_death".equals(kind)) {
                if (!broadcastRule(player, "showDeathMessages")) return;
                Object source = LegacyReflection.callOrNull(event, 0, "getSource");
                if (source == null) source = LegacyReflection.fieldOrNull(event, "source");
                if (source == null) return;
                Method death = LegacyReflection.findMethod(source.getClass(), 1, "func_151519_b", "getDeathMessage");
                if (death == null) return;
                Object message = LegacyReflection.callOrNull(death.invoke(source, player), 0,
                        "func_150260_c", "getUnformattedText");
                if (message == null) return;
                details.addProperty("message", message.toString());
            } else if ("player_advancement".equals(kind)) {
                if (!broadcastRule(player, "announceAdvancements")) return;
                Object advancement = LegacyReflection.callOrNull(event, 0, "getAdvancement");
                Object id = LegacyReflection.callOrNull(advancement, 0, "func_192067_g", "getId");
                Object display = LegacyReflection.callOrNull(advancement, 0, "func_192068_c", "getDisplay");
                if (id == null || display == null) return;
                Object announce = LegacyReflection.callOrNull(display, 0, "func_193220_i", "shouldAnnounceToChat");
                if (!Boolean.TRUE.equals(announce)) return;
                details.addProperty("advancement_id", id.toString());
                Object title = LegacyReflection.callOrNull(display, 0, "func_192297_a", "getTitle");
                Object description = LegacyReflection.callOrNull(display, 0, "func_193222_b", "getDescription");
                Object titleText = LegacyReflection.callOrNull(title, 0, "func_150260_c", "getUnformattedText");
                Object descriptionText = LegacyReflection.callOrNull(description, 0, "func_150260_c", "getUnformattedText");
                if (titleText != null) details.addProperty("title", titleText.toString());
                if (descriptionText != null) details.addProperty("description", descriptionText.toString());
            }
            core.emitEvent(kind, actor, details);
        } catch (ReflectiveOperationException ignored) {
            // Best effort; a mod's custom event/component must not break the game thread.
        } catch (RuntimeException ignored) {
            // Never log player text or abort Minecraft because an optional event failed.
        }
    }

    private static boolean broadcastRule(Object player, String rule) throws ReflectiveOperationException {
        Object world = LegacyReflection.fieldOrNull(player, "field_70170_p", "world", "worldObj");
        Object rules = LegacyReflection.callOrNull(world, 0, "func_82736_K", "getGameRules");
        if (rules == null) return false;
        Method get = LegacyReflection.findMethod(rules.getClass(), 1, "func_82766_b", "getBoolean", "getGameRuleBooleanValue");
        return get != null && Boolean.TRUE.equals(get.invoke(rules, rule));
    }

    private static boolean isServerPlayer(Object player) {
        if (player == null) return false;
        for (Class<?> type = player.getClass(); type != null; type = type.getSuperclass()) {
            if ("net.minecraft.entity.player.EntityPlayerMP".equals(type.getName())) return true;
        }
        return false;
    }
}
