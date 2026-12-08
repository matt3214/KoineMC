package io.github.matt3214.koinemc.numerals.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import io.github.matt3214.koinemc.numerals.KeyFallback;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keys the Keyman fix is holding count as down when Minecraft asks GLFW directly. */
@Mixin(InputConstants.class)
public abstract class InputConstantsMixin {
    @Inject(method = "isKeyDown", at = @At("RETURN"), cancellable = true)
    private static void koinenumerals$isKeyDown(Window window, int key, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && KeyFallback.isSynthDown(key)) cir.setReturnValue(true);
    }
}
