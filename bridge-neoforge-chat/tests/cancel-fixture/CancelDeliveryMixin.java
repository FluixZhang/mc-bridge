package test.neoforge.mixin;

import java.util.function.Predicate;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-only downstream cancellation after command decoration; never packaged in the bridge. */
@Mixin(value = PlayerList.class, remap = false)
abstract class CancelDeliveryMixin {
    @Inject(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V", at = @At("HEAD"), cancellable = true)
    private void cancel(PlayerChatMessage message, Predicate<ServerPlayer> filter, ServerPlayer actor,
                        ChatType.Bound type, CallbackInfo ci) {
        if (actor != null && message.decoratedContent().getString().equals("audit-denied")) {
            actor.sendSystemMessage(Component.literal("audit-denial-ack"));
            ci.cancel();
        }
    }
}
