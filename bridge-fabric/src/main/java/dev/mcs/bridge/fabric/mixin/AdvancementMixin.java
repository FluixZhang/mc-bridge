package dev.mcs.bridge.fabric.mixin;

import dev.mcs.bridge.fabric.NativeAdvancementSupport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observe only vanilla's public completion announcement. The game has already checked display,
 * gamerule, and completion-transition conditions. No reward, criterion or generic chat hooks. */
@Pseudo
@Mixin(targets = {NativeAdvancementSupport.NAMED, NativeAdvancementSupport.INTERMEDIARY}, remap = false)
public abstract class AdvancementMixin {
    // Before 1.20.2 the announcement is inline in the award method itself.
    @Inject(method = {NativeAdvancementSupport.NAMED_LEGACY, NativeAdvancementSupport.INTER_LEGACY},
            at = {@At(value = "INVOKE", target = NativeAdvancementSupport.NAMED_BROADCAST, shift = At.Shift.AFTER),
                  @At(value = "INVOKE", target = NativeAdvancementSupport.INTER_BROADCAST, shift = At.Shift.AFTER)},
            require = 0, remap = false)
    private void mcs$legacyAdvancement(@Coerce Object advancement, String criterion, CallbackInfoReturnable<Boolean> ci) {
        NativeAdvancementSupport.observe(this, advancement, null);
    }

    // In holder-based releases award uses Optional<DisplayInfo>.ifPresent(...).
    @Inject(method = {NativeAdvancementSupport.NAMED_HOLDER, NativeAdvancementSupport.NAMED_HOLDER_OLDER,
                      NativeAdvancementSupport.INTER_HOLDER},
            at = {@At(value = "INVOKE", target = NativeAdvancementSupport.NAMED_BROADCAST, shift = At.Shift.AFTER),
                  @At(value = "INVOKE", target = NativeAdvancementSupport.INTER_BROADCAST, shift = At.Shift.AFTER)},
            require = 0, remap = false)
    private void mcs$holderAdvancement(@Coerce Object advancement, @Coerce Object display, CallbackInfo ci) {
        NativeAdvancementSupport.observe(this, advancement, display);
    }
}
