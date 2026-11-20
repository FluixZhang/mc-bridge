package test.fabric.mixin;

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

/** Test-only downstream veto. Its separate system acknowledgement must not itself become chat. */
@Mixin(value = PlayerList.class, remap = false)
abstract class CancelDeliveryMixin {
    @Inject(method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Ljava/util/function/Predicate;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V", at = @At("HEAD"), cancellable = true)
    private void veto(PlayerChatMessage message, Predicate<ServerPlayer> filter, ServerPlayer actor, ChatType.Bound bound, CallbackInfo ci) {
        String body = message.decoratedContent().getString();
        if (actor == null && (body.equals("veto-stdin") || body.equals("veto-ipc"))) {
            ((PlayerList) (Object) this).broadcastSystemMessage(Component.literal("blocked-" + body), false);
            ci.cancel();
        }
    }
}
