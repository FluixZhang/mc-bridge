package dev.mcs.bridge.neoforge.chat.mixin;

import dev.mcs.bridge.neoforge.chat.PublicChat;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.function.Predicate;

@Mixin(value = PlayerList.class, remap = false)
abstract class PublicChatMixin {
    private static final String DELIVERY = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V";
    @Shadow public abstract MinecraftServer getServer();

    // The private delivery loop no longer has the command source. Carry a marker
    // for physical/panel say only, preserving vanilla's recipient filtering.
    @ModifyArgs(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/network/chat/ChatType$Bound;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;" + DELIVERY))
    private void mcs$tag(Args args, PlayerChatMessage message, CommandSourceStack source, ChatType.Bound type) {
        args.set(1, PublicChat.tag(args.get(1), source, args.get(3)));
    }

    // One frame per completed public broadcast, not per recipient. TAIL excludes
    // early/cancelled returns; nonpublic output never enters this delivery loop.
    @Inject(method = DELIVERY, at = @At("TAIL"))
    private void mcs$delivered(PlayerChatMessage message, Predicate<ServerPlayer> filter, ServerPlayer actor,
                               ChatType.Bound type, CallbackInfo ci) {
        PublicChat.delivered(getServer(), message, filter, actor, type);
    }
}
