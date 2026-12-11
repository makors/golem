package dev.mca.client.mixin;

import dev.mca.client.Skins;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Draws agents with their skins from the shared skins folder. */
@Mixin(PlayerInfo.class)
public class PlayerInfoMixin {
    @Inject(method = "getSkin", at = @At("HEAD"), cancellable = true)
    private void mca$skin(CallbackInfoReturnable<PlayerSkin> cir) {
        PlayerSkin skin = Skins.forName(((PlayerInfo) (Object) this).getProfile().name());
        if (skin != null) cir.setReturnValue(skin);
    }
}
