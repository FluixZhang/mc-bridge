package dev.mcs.bridge.neoforge.v26;

import net.minecraft.advancements.DisplayInfo;
import net.minecraft.network.chat.Component;

final class AdvancementDisplay {
    private AdvancementDisplay() {}
    static boolean announce(DisplayInfo d) { return d.announceToChat(); }
    static Component title(DisplayInfo d) { return d.title(); }
    static Component description(DisplayInfo d) { return d.description(); }
}
