package dev.mca.client.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * MCA_MAX_FPS caps rendering below the game's own minimum of 10. Software rendering is most of a body's CPU,
 * and the world ticks 20 times a second at any frame rate, so many bodies can share one machine.
 */
@Mixin(FramerateLimitTracker.class)
public class FramerateMixin {
    private static final int MCA_CAP = parse(System.getenv("MCA_MAX_FPS"));

    private static int parse(String s) {
        try { return s == null || s.isBlank() ? 0 : Math.max(1, Integer.parseInt(s.trim())); } catch (NumberFormatException e) { return 0; }
    }

    @Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
    private void mca$cap(CallbackInfoReturnable<Integer> cir) {
        if (MCA_CAP > 0 && cir.getReturnValue() > MCA_CAP) cir.setReturnValue(MCA_CAP);
    }
}
