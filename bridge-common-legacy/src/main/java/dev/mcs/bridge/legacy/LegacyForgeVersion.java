package dev.mcs.bridge.legacy;

import java.io.File;
import java.util.Map;

/**
 * Resolves the exact running Forge build so the bridge hello reports the same
 * loader version the platform derived for the instance.
 *
 * <p>The loader installer names the launch jar {@code forge-<mc>-<build>[-universal].jar}
 * in the working directory, which is the same authoritative local fact the
 * platform reads. Reading it first keeps the two in agreement even for legacy
 * builds whose {@code forge} mod-container version omits the Minecraft suffix
 * (1.7.10). The container version is only a fallback.</p>
 */
public final class LegacyForgeVersion {
    private LegacyForgeVersion() {
    }

    public static String resolve(String mcVersion) {
        String fromJar = fromJar(new File("."), mcVersion);
        if (fromJar != null) return fromJar;
        String fromContainer = fromContainer();
        if (fromContainer != null) return fromContainer;
        return "unknown";
    }

    private static String fromJar(File dir, String mcVersion) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        String prefix = "forge-" + mcVersion + "-";
        for (File file : files) {
            String name = file.getName();
            if (!name.startsWith(prefix) || !name.endsWith(".jar") || name.contains("installer")) continue;
            String rest = name.substring(prefix.length());
            rest = rest.substring(0, rest.length() - ".jar".length());
            if (rest.endsWith("-universal")) rest = rest.substring(0, rest.length() - "-universal".length());
            if (rest.endsWith("-server")) rest = rest.substring(0, rest.length() - "-server".length());
            if (!rest.isEmpty()) return rest;
        }
        return null;
    }

    private static String fromContainer() {
        try {
            Class<?> loaderClass = Class.forName("net.minecraftforge.fml.common.Loader");
            Object loader = loaderClass.getMethod("instance").invoke(null);
            Object indexed = loaderClass.getMethod("getIndexedModList").invoke(loader);
            if (indexed instanceof Map<?, ?>) {
                Object container = ((Map<?, ?>) indexed).get("forge");
                if (container != null) {
                    Object version = container.getClass().getMethod("getVersion").invoke(container);
                    if (version != null && !version.toString().trim().isEmpty()) {
                        return version.toString();
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall through to "unknown".
        }
        return null;
    }
}
