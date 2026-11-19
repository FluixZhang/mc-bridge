package dev.mcs.bridge.common;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 平台扩展适配抽象：
 * 隔离不同 Loader (NeoForge, Fabric, Forge) 以及不同 MC 版本内部 API 差异
 */
public interface ServerBridgeAdapter {
    void executeOnServerThread(Runnable task);

    void executeCommand(IpcClient.Session session, JsonObject request);

    void completeCommand(IpcClient.Session session, JsonObject request, AtomicInteger completionsInFlight);

    void populateTelemetry(JsonObject telemetry);

    /** Advertise only event hooks actually installed by this adapter. */
    default String[] eventCapabilities() { return new String[0]; }
}
