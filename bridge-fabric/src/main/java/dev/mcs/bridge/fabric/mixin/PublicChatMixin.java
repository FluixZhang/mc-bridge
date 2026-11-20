package dev.mcs.bridge.fabric.mixin;

import dev.mcs.bridge.fabric.NativeChatSupport;
import dev.mcs.bridge.fabric.NativeServerChatSupport;
import java.util.function.Predicate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Both player chat and public command broadcasts converge here, after their separate moderation
 * hooks. TAIL observes normal completion only, never the packet, per-recipient delivery, or an
 * early cancellation return. Console broadcasts have no player. Whispers bypass this method.
 */
@Pseudo
@Mixin(targets = {NativeChatSupport.NAMED, NativeChatSupport.INTERMEDIARY}, remap = false)
public abstract class PublicChatMixin {
    @Inject(method = { NativeChatSupport.NAMED_METHOD + NativeChatSupport.NAMED_DESC,
                       NativeChatSupport.INTERMEDIARY_METHOD + NativeChatSupport.INTERMEDIARY_DESC },
            at = @At("TAIL"), require = 0, remap = false)
    private void mcs$publicChat(@Coerce Object message, Predicate<?> filter, @Coerce Object player,
                                @Coerce Object chatType, CallbackInfo ci) {
        if (player != null) NativeChatSupport.observe(message, player);
        else NativeServerChatSupport.delivered(message, filter, chatType);
    }
}
