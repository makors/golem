package dev.mca.client.mixin;

import dev.mca.client.ClientMod;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * /tick freeze stops the world but not players. The agent's own player must freeze too, or it would keep
 * walking (and sending moves) while the model thinks. While the world is frozen and not stepping, the local
 * player does not tick at all: no movement, no input, no packets. A step of N ticks lets it tick N times.
 */
@Mixin(LocalPlayer.class)
public class LocalPlayerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void mca$hold(CallbackInfo ci) {
        if (ClientMod.holdPlayer()) ci.cancel();
    }
}
