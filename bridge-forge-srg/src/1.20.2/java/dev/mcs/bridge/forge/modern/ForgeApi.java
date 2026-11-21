package dev.mcs.bridge.forge.modern;

import net.minecraft.advancements.DisplayInfo;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.AdvancementEvent.AdvancementEarnEvent;
import dev.mcs.bridge.forge.modern.McsBridgeForgeModern.Capture;

final class ForgeApi {
    static DisplayInfo display(AdvancementEarnEvent event) { return event.getAdvancement().value().display().orElse(null); }
    static String id(AdvancementEarnEvent event) { return event.getAdvancement().id().toString(); }
    static int latency(ServerPlayer player) { return player.connection.latency(); }

    static CommandSourceStack source(MinecraftServer server, Capture capture) {
        return server.createCommandSourceStack().withSource(capture).withCallback((context, success, result) -> {
            capture.callbackReceived = true;
            capture.success |= success;
            capture.result = result;
        });
    }

}
