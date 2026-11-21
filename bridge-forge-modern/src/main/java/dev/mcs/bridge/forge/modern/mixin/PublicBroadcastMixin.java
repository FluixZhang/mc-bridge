package dev.mcs.bridge.forge.modern.mixin;

import dev.mcs.bridge.neoforge.chat.PublicChat;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Shadow;
import java.util.function.Predicate;

@Mixin(value = PlayerList.class, remap = false)
abstract class PublicBroadcastMixin {
    // Forge 47's production runtime uses SRG member names; Forge 50.2.15 ships
    // official names. Exactly one pair of targets must match, never both or none.
    private static final String COMMAND = "(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/network/chat/ChatType$Bound;)V";
    private static final String LOOP = "(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V";
    private static final String OWNER = "Lnet/minecraft/server/players/PlayerList;";

    @Shadow(aliases="m_245148_")
    private void broadcastChatMessage(PlayerChatMessage message, Predicate<ServerPlayer> filter,
                                      ServerPlayer actor, ChatType.Bound type) { throw new AssertionError(); }

    @Group(name="tagConsole", min=1, max=1)
    @Redirect(method="broadcastChatMessage" + COMMAND, at=@At(value="INVOKE", target=OWNER + "broadcastChatMessage" + LOOP), require=0)
    private void mcs$tagOfficial(PlayerList self, PlayerChatMessage message, Predicate<ServerPlayer> filter,
                                  ServerPlayer actor, ChatType.Bound type, PlayerChatMessage original,
                                  CommandSourceStack source, ChatType.Bound originalType) {
        broadcastChatMessage(message, PublicChat.tag(filter, source, type), actor, type);
    }

    @Group(name="tagConsole", min=1, max=1)
    @Redirect(method="m_243063_" + COMMAND, at=@At(value="INVOKE", target=OWNER + "m_245148_" + LOOP), require=0)
    private void mcs$tagSrg(PlayerList self, PlayerChatMessage message, Predicate<ServerPlayer> filter,
                                  ServerPlayer actor, ChatType.Bound type, PlayerChatMessage original,
                                  CommandSourceStack source, ChatType.Bound originalType) {
        broadcastChatMessage(message, PublicChat.tag(filter, source, type), actor, type);
    }

    @Inject(method={"broadcastChatMessage" + LOOP, "m_245148_" + LOOP}, at=@At("TAIL"), require=1, allow=1)
    private void mcs$delivered(PlayerChatMessage message, Predicate<ServerPlayer> filter, ServerPlayer actor,
                               ChatType.Bound type, CallbackInfo ci) {
        PublicChat.delivered(((PlayerList)(Object)this).getServer(), message, filter, actor, type);
    }
}
