package dev.mcs.bridge.forge;

import dev.mcs.bridge.legacy.LegacyForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Real Forge 1.12.2 mod entry point.
 *
 * <p>Forge discovers this class by the {@code @Mod} annotation. The {@code @Mod}
 * instance's lifecycle handlers are dispatched by Forge directly; the tick
 * handler is registered on {@code MinecraftForge.EVENT_BUS}, which is the bus
 * {@code FMLCommonHandler.onPreServerTick/onPostServerTick} post
 * {@code TickEvent.ServerTickEvent} to.</p>
 */
@Mod(modid = "mcs_bridge", name = "MCS Bridge", version = "0.1.14",
        acceptedMinecraftVersions = "[1.12.2]", serverSideOnly = true, acceptableRemoteVersions = "*")
public class McsBridgeForgeMod {
    private static final String BRIDGE_VERSION = "0.1.14";

    private final McsBridgeForge bridge = new McsBridgeForge();
    private boolean registered;

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (!registered) {
            MinecraftForge.EVENT_BUS.register(this);
            registered = true;
        }
        Object server = currentServer();
        if (server != null) bridge.setServer(server);
        bridge.init(LegacyForgeVersion.resolve("1.12.2"), "1.12.2", BRIDGE_VERSION);
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        bridge.shutdown();
        if (registered) {
            MinecraftForge.EVENT_BUS.unregister(this);
            registered = false;
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        bridge.onServerTick(event.phase == TickEvent.Phase.START);
    }

    @SubscribeEvent(priority = net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST)
    public void chat(net.minecraftforge.event.ServerChatEvent event) {
        bridge.forwardEvent("chat", event);
    }

    @SubscribeEvent
    public void joined(net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedInEvent event) {
        bridge.forwardEvent("player_join", event);
    }

    @SubscribeEvent
    public void left(net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent event) {
        bridge.forwardEvent("player_leave", event);
    }

    @SubscribeEvent(priority = net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST)
    public void died(net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        bridge.forwardEvent("player_death", event);
    }

    @SubscribeEvent
    public void advanced(net.minecraftforge.event.entity.player.AdvancementEvent event) {
        bridge.forwardEvent("player_advancement", event);
    }

    private static Object currentServer() {
        try {
            Object handler = Class.forName("net.minecraftforge.fml.common.FMLCommonHandler")
                    .getMethod("instance").invoke(null);
            return handler.getClass().getMethod("getMinecraftServerInstance").invoke(handler);
        } catch (Throwable t) {
            System.err.println("[MCS] Could not resolve the Forge server instance: " + t);
            return null;
        }
    }
}
