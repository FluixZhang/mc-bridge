package dev.mcs.bridge.forge.modern;

import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerPlayer;

final class ForgeWorld {
    static String dimension(Level level) { return level.dimension().location().toString(); }
    static boolean deaths(ServerPlayer player) { return player.level().getGameRules().getBoolean(GameRules.RULE_SHOWDEATHMESSAGES); }
    static boolean advancements(ServerPlayer player) { return player.level().getGameRules().getBoolean(GameRules.RULE_ANNOUNCE_ADVANCEMENTS); }
}
