package dev.mcs.bridge.forge.modern;

import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerPlayer;

// On MC 1.21.3–1.21.5 gamerules moved to ServerLevel, but player.level()
// still returns Level (serverLevel() is the typed server accessor).
final class ForgeWorld {
    static String dimension(Level level) { return level.dimension().location().toString(); }
    static boolean deaths(ServerPlayer player) { return player.serverLevel().getGameRules().getBoolean(GameRules.RULE_SHOWDEATHMESSAGES); }
    static boolean advancements(ServerPlayer player) { return player.serverLevel().getGameRules().getBoolean(GameRules.RULE_ANNOUNCE_ADVANCEMENTS); }
}
