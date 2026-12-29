package dev.sajid.aiplayer.mixin;

import dev.sajid.aiplayer.AiPlayerMod;
import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Stops the dedicated server from pausing itself when no humans are online. */
@Mixin(DedicatedServer.class)
public abstract class DedicatedServerMixin {
    @Inject(method = "pauseWhenEmptySeconds", at = @At("HEAD"), cancellable = true)
    private void aiplayer$neverPause(CallbackInfoReturnable<Integer> cir) {
        if (AiPlayerMod.keepServerAwake()) {
            cir.setReturnValue(0);
        }
    }
}
