package dev.mcs.bridge.neoforge.modern;

import com.mojang.authlib.GameProfile;

/** Authlib changed GameProfile to a record on Minecraft 1.21.9. */
final class ProfileName {
    static String read(GameProfile profile) { return profile.getName(); }
}
