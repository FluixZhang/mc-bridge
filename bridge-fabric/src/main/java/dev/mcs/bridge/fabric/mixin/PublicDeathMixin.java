package dev.mcs.bridge.fabric.mixin;

import dev.mcs.bridge.fabric.NativeDeathSupport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

/** Observe only the unrestricted announcement in ServerPlayer.die. Team-only, hidden and
 * gamerule-suppressed deaths never reach this call. Leave both broadcast arguments unchanged. */
@Pseudo
@Mixin(targets = {NativeDeathSupport.NAMED, NativeDeathSupport.INTERMEDIARY}, remap = false)
public abstract class PublicDeathMixin {
    @ModifyArgs(method = NativeDeathSupport.NAMED_DIE, at = @At(value = "INVOKE",
            target = NativeDeathSupport.NAMED_BROADCAST), require = 0, remap = false)
    private void mcs$publicDeathNamed(Args args) {
        NativeDeathSupport.observe(this, args.get(0));
    }

    @ModifyArgs(method = NativeDeathSupport.INTERMEDIARY_DIE, at = @At(value = "INVOKE",
            target = NativeDeathSupport.INTERMEDIARY_BROADCAST), require = 0, remap = false)
    private void mcs$publicDeathIntermediary(Args args) {
        NativeDeathSupport.observe(this, args.get(0));
    }
}
