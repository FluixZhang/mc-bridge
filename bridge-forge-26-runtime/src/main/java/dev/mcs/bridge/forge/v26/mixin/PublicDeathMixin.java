package dev.mcs.bridge.forge.v26.mixin;

import dev.mcs.bridge.forge.v26.McsBridge26;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = ServerPlayer.class, remap = false)
abstract class PublicDeathMixin {
    // This exact call is downstream of Forge cancellation, the game rule and
    // team visibility. Team-targeted broadcasts and the victim packet never match.
    @ModifyArg(method = "die(Lnet/minecraft/world/damagesource/DamageSource;)V", index = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"),
            require = 1, allow = 1)
    private Component mcs$publicDeath(Component message) {
        McsBridge26.publicDeath((ServerPlayer)(Object)this, message);
        return message;
    }
}
