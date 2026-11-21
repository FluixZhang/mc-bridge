package dev.mcs.bridge.forge.modern;

import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerPlayer;

final class ForgeWorld {
    static String dimension(Level level) { return level.dimension().identifier().toString(); }
    static boolean deaths(ServerPlayer player) { return player.level().getGameRules().get(GameRules.SHOW_DEATH_MESSAGES); }
    static boolean advancements(ServerPlayer player) { return player.level().getGameRules().get(GameRules.SHOW_ADVANCEMENT_MESSAGES); }
}
