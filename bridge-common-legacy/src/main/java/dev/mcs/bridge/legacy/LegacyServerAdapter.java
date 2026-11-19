package dev.mcs.bridge.legacy;

import com.google.gson.JsonObject;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Platform adapter for the Java 8 legacy Forge bridge.
 *
 * <p>Mirrors {@code dev.mcs.bridge.common.ServerBridgeAdapter} but is declared
 * with the Java 8 IPC session type. It is a separate type so the modern
 * (Java 17) common module never has to be readable from Java 8 bytecode.</p>
 */
public interface LegacyServerAdapter {
    /** Schedule a task on the real server thread. Never called off-thread. */
    void executeOnServerThread(Runnable task);

    void executeCommand(LegacyIpcClient.Session session, JsonObject request);

    void completeCommand(LegacyIpcClient.Session session, JsonObject request, AtomicInteger completionsInFlight);

    /** Append player/dimension facts to the telemetry object; omit what is unknown. */
    void populateTelemetry(JsonObject telemetry);

    /** Advertise only event hooks actually installed by this adapter. */
    default String[] eventCapabilities() { return new String[0]; }
}
