package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.LensRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.PanoramaRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The menu panorama draws straight to the screen instead of through the GUI, so redrawing
 * it for the lens would wipe the whole frame. The lens uses its own copy instead.
 */
@Mixin(PanoramaRenderer.class)
abstract class PanoramaRendererMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void koinelens$skipInLens(GuiGraphics g, int w, int h, boolean spin, CallbackInfo ci) {
        if (LensRenderer.inLensPass) ci.cancel();
    }
}
