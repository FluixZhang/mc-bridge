package dev.mcs.bridge.forge.modern;

import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.listener.Priority;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AdvancementEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

final class ForgeEvents {
    static void register(McsBridgeForgeModern bridge) {
        ServerStartedEvent.BUS.addListener(bridge::started);
        ServerStoppingEvent.BUS.addListener(bridge::stopping);
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(bridge::joined);
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(bridge::left);
        AdvancementEvent.AdvancementEarnEvent.BUS.addListener(bridge::advanced);
        // Non-cancelling listeners only run while dispatch has not been cancelled.
        // A monitoring-only listener is skipped on some 7.x buses with no other listeners.
        LivingDeathEvent.BUS.addListener(Priority.LOWEST, bridge::died);
        TickEvent.ServerTickEvent.Pre.BUS.addListener(tick -> bridge.tick(true));
        TickEvent.ServerTickEvent.Post.BUS.addListener(tick -> bridge.tick(false));
    }
}
