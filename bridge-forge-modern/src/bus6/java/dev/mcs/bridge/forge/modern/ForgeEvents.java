package dev.mcs.bridge.forge.modern;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;

final class ForgeEvents {
    static void register(McsBridgeForgeModern bridge) {
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(bridge::started);
        bus.addListener(bridge::stopping);
        bus.addListener(bridge::joined);
        bus.addListener(bridge::left);
        bus.addListener(bridge::advanced);
        bus.addListener(EventPriority.LOWEST, false, bridge::died);
        bus.addListener((TickEvent.ServerTickEvent tick) -> bridge.tick(tick.phase == TickEvent.Phase.START));
    }
}
