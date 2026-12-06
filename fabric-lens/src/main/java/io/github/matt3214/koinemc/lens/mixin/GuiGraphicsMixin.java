package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.LensRenderer;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphics.class)
abstract class GuiGraphicsMixin {
    /** The game allows one blur per frame; the lens redraw must not ask for a second. */
    @Inject(method = "blurBeforeThisStratum", at = @At("HEAD"), cancellable = true)
    private void koinelens$noSecondBlur(CallbackInfo ci) {
        if (LensRenderer.inLensPass) ci.cancel();
    }
}
