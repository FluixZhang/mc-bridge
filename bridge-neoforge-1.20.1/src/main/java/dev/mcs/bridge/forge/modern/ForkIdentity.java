package dev.mcs.bridge.forge.modern;

import net.minecraftforge.fml.ModList;

/** The 1.20.1 fork retained the mod id "forge", but its mod metadata says NeoForge. */
final class ForkIdentity {
    static String verified(String loaderVersion) {
        var info = ModList.get().getModContainerById("forge").orElseThrow().getModInfo();
        if (!"NeoForge".equals(info.getDisplayName())
                || loaderVersion == null
                || !loaderVersion.startsWith("47.1.")) {
            throw new IllegalStateException(
                    "MCS fork bridge requires NeoForge 47.1.x (got " + info.getDisplayName() + " " + loaderVersion + ")");
        }
        return "neoforge";
    }
}
