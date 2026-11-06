package dev.mcs.bridge.fabric.mixin;

import dev.mcs.bridge.fabric.McsBridgeFabric;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * Captures the running {@code MinecraftServer} instance and observes the real server tick so the
 * bridge can measure true TPS/MSPT.
 *
 * <p>Why a string target and {@code remap = false}: this module is compiled against
 * {@code fabric-loader} only (no Minecraft classes, no loom), so it cannot reference the server
 * class or its members at compile time. {@code targets = "..."} defers target resolution to load
 * time and the {@code require = -1} injections make each candidate method name optional.</p>
 *
 * <p>Class name note: the intermediary name of {@code MinecraftServer} is
 * {@code net.minecraft.server.MinecraftServer} (it is one of the few classes Mojang does not
 * obfuscate), so a single literal target is valid both in Mojang-named runtimes (dev / this test
 * harness) and in production Fabric intermediary runtimes. The tick method name is <em>not</em>
 * stable between those namespaces, so both names are injected:</p>
 * <ul>
 *   <li>intermediary {@code method_3748} — read from the Fabric intermediary mappings of
 *       Minecraft 1.20.4 ({@code intermediary-1.20.4-v2.jar}, descriptor
 *       {@code (Ljava/util/function/BooleanSupplier;)V}). Intermediary names are stable for the
 *       same member across Minecraft versions.</li>
 *   <li>Mojang name {@code tickServer} — the deobfuscated runtime name (verified against the
 *       MC 26.3 server jar and the 1.20.4 Mojang server mappings).</li>
 * </ul>
 */
@Mixin(targets = "net.minecraft.server.MinecraftServer", remap = false)
public abstract class MinecraftServerMixin {

    @Inject(method = "<init>", at = @At("RETURN"), remap = false, require = -1)
    private void mcs$captureServer(CallbackInfo ci) {
        McsBridgeFabric.onServerConstructed(this);
    }

    // Intermediary name of MinecraftServer.tickServer(BooleanSupplier): method_3748 (Fabric
    // intermediary mappings, MC 1.20.4).
    @Inject(method = "method_3748", at = @At("HEAD"), remap = false, require = -1)
    private void mcs$tickStartIntermediary(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        McsBridgeFabric.onServerTickStart();
    }

    @Inject(method = "method_3748", at = @At("RETURN"), remap = false, require = -1)
    private void mcs$tickEndIntermediary(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        McsBridgeFabric.onServerTickEnd();
    }

    // Mojang-named runtime name of the same method (deobfuscated server jars).
    @Inject(method = "tickServer", at = @At("HEAD"), remap = false, require = -1)
    private void mcs$tickStartNamed(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        McsBridgeFabric.onServerTickStart();
    }

    @Inject(method = "tickServer", at = @At("RETURN"), remap = false, require = -1)
    private void mcs$tickEndNamed(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        McsBridgeFabric.onServerTickEnd();
    }
}
