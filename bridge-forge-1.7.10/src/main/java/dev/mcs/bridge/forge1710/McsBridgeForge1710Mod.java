package dev.mcs.bridge.forge1710;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLServerStartedEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import dev.mcs.bridge.legacy.LegacyForgeVersion;

/**
 * Real Forge 1.7.10 mod entry point.
 *
 * <p>Forge discovers this class by the {@code @Mod} annotation. The tick handler
 * is registered on {@code FMLCommonHandler.instance().bus()}, which is the bus
 * {@code FMLCommonHandler.onPreServerTick/onPostServerTick} post
 * {@code TickEvent.ServerTickEvent} to.</p>
 */
@Mod(modid = "mcs_bridge", name = "MCS Bridge", version = "0.1.14",
        acceptedMinecraftVersions = "[1.7.10]", acceptableRemoteVersions = "*")
public class McsBridgeForge1710Mod {
    private static final String BRIDGE_VERSION = "0.1.14";

    private final McsBridgeForge1710 bridge = new McsBridgeForge1710();
    private boolean registered;

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (!registered) {
            FMLCommonHandler.instance().bus().register(this);
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(this);
            registered = true;
        }
        Object server = currentServer();
        if (server != null) bridge.setServer(server);
        bridge.init(LegacyForgeVersion.resolve("1.7.10"), "1.7.10", BRIDGE_VERSION);
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        bridge.shutdown();
        if (registered) {
            FMLCommonHandler.instance().bus().unregister(this);
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.unregister(this);
            registered = false;
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        bridge.onServerTick(event.phase == TickEvent.Phase.START);
    }

    @SubscribeEvent(priority = cpw.mods.fml.common.eventhandler.EventPriority.LOWEST)
    public void chat(net.minecraftforge.event.ServerChatEvent event) {
        bridge.forwardEvent("chat", event);
    }

    @SubscribeEvent
    public void joined(cpw.mods.fml.common.gameevent.PlayerEvent.PlayerLoggedInEvent event) {
        bridge.forwardEvent("player_join", event);
    }

    @SubscribeEvent
    public void left(cpw.mods.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent event) {
        bridge.forwardEvent("player_leave", event);
    }

    @SubscribeEvent(priority = cpw.mods.fml.common.eventhandler.EventPriority.LOWEST)
    public void died(net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        bridge.forwardEvent("player_death", event);
    }

    private static Object currentServer() {
        try {
            Object handler = Class.forName("cpw.mods.fml.common.FMLCommonHandler")
                    .getMethod("instance").invoke(null);
            return handler.getClass().getMethod("getMinecraftServerInstance").invoke(handler);
        } catch (Throwable t) {
            System.err.println("[MCS] Could not resolve the Forge server instance: " + t);
            return null;
        }
    }
}
