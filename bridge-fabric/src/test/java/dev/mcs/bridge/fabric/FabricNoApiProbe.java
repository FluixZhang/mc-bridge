package dev.mcs.bridge.fabric;

import java.util.Arrays;

/** Separate JVM whose classpath deliberately omits Fabric API (Fabric Loader remains present). */
public final class FabricNoApiProbe {
    public static void main(String[] args) throws Exception {
        try {
            Class.forName("net.fabricmc.fabric.api.message.v1.ServerMessageEvents");
            throw new AssertionError("test classpath unexpectedly contains Fabric Message API");
        } catch (ClassNotFoundException expected) {
            // The absence must be real, not only simulated by a selective class loader.
        }
        McsBridgeFabric adapter = new McsBridgeFabric();
        adapter.registerMessageEvents();
        adapter.registerMessageEvents();
        if (!Arrays.equals(adapter.eventCapabilities(), new String[] {"event_player_join", "event_player_leave"})) {
            throw new AssertionError("no-API adapter must remain presence-only");
        }
        System.out.println("FabricNoApiProbe PASS: adapter loads/registers without Fabric API; presence only");
    }
}
