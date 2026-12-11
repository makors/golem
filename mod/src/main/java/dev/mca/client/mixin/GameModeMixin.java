package dev.mca.client.mixin;

import dev.mca.client.ClientMod;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Holding right click: while the agent eats or draws a bow, vanilla must not release the item because no key is down. */
@Mixin(MultiPlayerGameMode.class)
public class GameModeMixin {
    @Inject(method = "releaseUsingItem", at = @At("HEAD"), cancellable = true)
    private void mca$holdUse(Player player, CallbackInfo ci) {
        if (ClientMod.holdingUse()) ci.cancel();
    }
}
